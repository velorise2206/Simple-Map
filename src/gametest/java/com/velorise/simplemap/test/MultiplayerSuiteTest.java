package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapPageLayout;
import com.velorise.simplemap.client.MapWorkScheduler.MapWorkGraph.RevisionStamp;
import com.velorise.simplemap.client.SurfaceRegionSourceDatabase;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.gui.MapScreen;
import com.velorise.simplemap.client.session.MapSessionManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Simulates remote multiplayer server conditions (no .mca files and no
 * integrated-server backfill) to guard against fullscreen Surface stalls,
 * outer-ring cutoffs, Cave-to-Surface switch holes, and client-only fallbacks.
 */
final class MultiplayerSuiteTest {
	private MultiplayerSuiteTest() {}

	static void run(TestHarness h, TestSingleplayerContext sp) {
		String[] worldIdHolder = { "" };
		String[] prevSeedHolder = { "" };
		boolean[] prevSim = { MapManager.isRemoteMultiplayerSimulation() };

		h.ctx().runOnClient(mc -> {
			String worldId = MapManager.getInstance().getCurrentWorldId();
			worldIdHolder[0] = worldId;
			prevSeedHolder[0] = MapConfig.getWorldSlimeSeedRaw(worldId);
		});

		try {
			// Phase A: Enable remote multiplayer simulation and verify isolation
			h.ctx().runOnClient(mc -> {
				MapManager.setRemoteMultiplayerSimulation(true);
				CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
				MapConfig.localCaveMapMode = 0;
				MapManager.getInstance().setViewDimensionOverride(null);
			});

			boolean[] isolated = h.ctx().computeOnClient(mc -> new boolean[] {
					MapManager.hasLocalServerAccess(mc),
					MapManager.getIntegratedServerOverworldSeed(mc) == null,
					CaveMapManager.getInstance().hasMcaFile(0, 0)
			});
			TestHarness.check(!isolated[0], "hasLocalServerAccess must be false during remote multiplayer simulation");
			TestHarness.check(isolated[1], "Integrated server seed must be null during remote multiplayer simulation");
			TestHarness.check(!isolated[2], "CaveMapManager must report no .mca file during remote multiplayer simulation");

			// Phase B: Cold teleport + Fullscreen Surface coverage (reproduces video 8s-11s)
			h.runCommand(sp, "tp @p 3200 140 3200");
			h.ctx().waitFor(mc -> mc.player != null
					&& Math.abs(mc.player.getX() - 3200.0) < 32.0
					&& Math.abs(mc.player.getZ() - 3200.0) < 32.0, 200);
			TestHarness.waitForChunks(h, sp, 500);

			h.ctx().setScreen(MapScreen::new);
			waitForSurfaceConvergence(h, 140);
			assertSurfaceCoverage(h, "after_cold_teleport");
			h.snap("07_multiplayer", "01_mp_surface_after_teleport");

			// Phase C: Multiplayer Cave Mode live scan without .mca
			h.ctx().runOnClient(mc -> {
				MapConfig.localCaveMapMode = 2;
				CaveMode.setCaveType(mc, CaveMode.CaveType.LAYERED);
				CaveMode.setManualLayer(mc, 16);
			});
			boolean hasMcaAtPlayer = Boolean.TRUE.equals(h.ctx().computeOnClient(mc -> {
				if (mc.player == null) return false;
				int rx = mc.player.getBlockX() >> 9;
				int rz = mc.player.getBlockZ() >> 9;
				return CaveMapManager.getInstance().hasMcaFile(rx, rz);
			}));
			TestHarness.check(!hasMcaAtPlayer, "CaveMapManager.hasMcaFile must be false in remote multiplayer simulation");

			for (int tick = 0; tick < 140; tick++) {
				if (countPopulatedCavePages(h, 16) >= 4) break;
				h.ctx().waitTick();
			}
			int populatedPages = countPopulatedCavePages(h, 16);
			TestHarness.check(populatedPages >= 4,
					"Multiplayer CaveMode populated too few 64x64 pages at Y=16 without .mca (got "
							+ populatedPages + ", expected >= 4)");
			h.snap("07_multiplayer", "02_mp_cave_no_mca");

			// Phase D: Cave -> Surface return + second cold teleport while MapScreen stays open
			h.ctx().runOnClient(mc -> {
				CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
				MapConfig.localCaveMapMode = 0;
			});
			h.runCommand(sp, "tp @p 3800 140 3200");
			h.ctx().waitFor(mc -> mc.player != null
					&& Math.abs(mc.player.getX() - 3800.0) < 32.0
					&& Math.abs(mc.player.getZ() - 3200.0) < 32.0, 200);
			TestHarness.waitForChunks(h, sp, 500);
			waitForSurfaceConvergence(h, 140);
			assertSurfaceCoverage(h, "after_cave_return_and_second_tp");
			h.ctx().setScreen(MapScreen::new);
			h.ctx().waitTicks(12);
			h.snap("07_multiplayer", "03_mp_surface_cave_return_and_tp");

			// Phase E: Multiplayer Slime Seed fallback & Teleport permission check
			h.ctx().runOnClient(mc -> {
				if (!worldIdHolder[0].isBlank()) {
					MapConfig.setWorldSlimeSeedRaw(worldIdHolder[0], "123456789");
					Long resolved = MapManager.getInstance().resolveActiveSlimeSeed(mc);
					TestHarness.check(Long.valueOf(123456789L).equals(resolved),
							"Multiplayer slime seed fallback mismatch: expected 123456789, got " + resolved);
				}
				MapManager.MapTeleportController.canTeleport(mc);
			});
		} finally {
			h.ctx().runOnClient(mc -> {
				MapManager.setRemoteMultiplayerSimulation(prevSim[0]);
				CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
				MapConfig.localCaveMapMode = 0;
				if (!worldIdHolder[0].isBlank()) {
					MapConfig.setWorldSlimeSeedRaw(worldIdHolder[0], prevSeedHolder[0]);
				}
			});
			h.closeScreen();
		}
	}

	private static void waitForSurfaceConvergence(TestHarness h, int maxTicks) {
		for (int tick = 0; tick < maxTicks; tick++) {
			boolean converged = Boolean.TRUE.equals(h.ctx().computeOnClient(mc -> {
				int[] m = measureSurfaceCoverage(mc);
				if (m == null || m[0] < 64) return false;
				boolean totalOk = (m[1] / (double) m[0]) >= 0.95D;
				boolean outerOk = m[2] == 0 || (m[3] / (double) m[2]) >= 0.85D;
				return totalOk && outerOk && playerRetainedPageMask(mc) != 0;
			}));
			if (converged) break;
			h.ctx().waitTick();
		}
	}

	private static void assertSurfaceCoverage(TestHarness h, String phase) {
		int[] metrics = h.ctx().computeOnClient(mc -> {
			int[] cov = measureSurfaceCoverage(mc);
			int retainedMask = playerRetainedPageMask(mc);
			if (cov == null) return new int[] { 0, 0, 0, 0, retainedMask };
			return new int[] { cov[0], cov[1], cov[2], cov[3], retainedMask };
		});
		int loadedTotal = metrics[0];
		int surfaceComplete = metrics[1];
		int outerLoaded = metrics[2];
		int outerComplete = metrics[3];
		int retainedMask = metrics[4];
		double totalRatio = loadedTotal == 0 ? 0.0D : (surfaceComplete / (double) loadedTotal);
		double outerRatio = outerLoaded == 0 ? 1.0D : (outerComplete / (double) outerLoaded);

		TestHarness.check(loadedTotal >= 64,
				"Too few loaded FULL chunks in multiplayer surface [" + phase + "]: " + loadedTotal);
		TestHarness.check(totalRatio >= 0.95D,
				String.format("Multiplayer surface coverage below 95%% [%s]: %d/%d (%.1f%%), outer=%d/%d (%.1f%%)",
						phase, surfaceComplete, loadedTotal, totalRatio * 100.0D,
						outerComplete, outerLoaded, outerRatio * 100.0D));
		TestHarness.check(outerLoaded == 0 || outerRatio >= 0.85D,
				String.format("Multiplayer outer-ring surface coverage below 85%% [%s]: outer=%d/%d (%.1f%%), total=%d/%d",
						phase, outerComplete, outerLoaded, outerRatio * 100.0D,
						surfaceComplete, loadedTotal));
		TestHarness.check(retainedMask != 0,
				"Retained SurfaceRegionSourceDatabase page mask is 0 at player page [" + phase + "]");
	}

	private static int[] measureSurfaceCoverage(Minecraft mc) {
		if (mc == null || mc.level == null || mc.player == null) return null;
		int playerCx = mc.player.getBlockX() >> 4;
		int playerCz = mc.player.getBlockZ() >> 4;
		int rd = Math.max(2, mc.options.getEffectiveRenderDistance());
		int radius = Math.max(4, rd + 2);
		int outerMinDist = Math.max(2, rd - 1);
		MapManager manager = MapManager.getInstance();
		int loadedTotal = 0;
		int surfaceComplete = 0;
		int outerLoaded = 0;
		int outerComplete = 0;
		for (int dz = -radius; dz <= radius; dz++) {
			for (int dx = -radius; dx <= radius; dx++) {
				int cx = playerCx + dx;
				int cz = playerCz + dz;
				var chunk = mc.level.getChunk(cx, cz, ChunkStatus.FULL, false);
				if (!(chunk instanceof LevelChunk loaded) || loaded instanceof EmptyLevelChunk) {
					continue;
				}
				loadedTotal++;
				boolean complete = manager.isChunkSurfaceComplete(cx, cz);
				if (complete) surfaceComplete++;
				int dist = Math.max(Math.abs(dx), Math.abs(dz));
				if (dist >= outerMinDist) {
					outerLoaded++;
					if (complete) outerComplete++;
				}
			}
		}
		return new int[] { loadedTotal, surfaceComplete, outerLoaded, outerComplete };
	}

	private static int playerRetainedPageMask(Minecraft mc) {
		if (mc == null || mc.player == null) return 0;
		RevisionStamp stamp = MapSessionManager.getInstance().activeStamp();
		if (stamp == null || !stamp.isCurrent()) return 0;
		int globalPageX = MapPageLayout.globalPageFromBlock(mc.player.getBlockX());
		int globalPageZ = MapPageLayout.globalPageFromBlock(mc.player.getBlockZ());
		int rx = MapPageLayout.regionFromGlobalPage(globalPageX);
		int rz = MapPageLayout.regionFromGlobalPage(globalPageZ);
		int localPageX = MapPageLayout.localPage(globalPageX);
		int localPageZ = MapPageLayout.localPage(globalPageZ);
		return SurfaceRegionSourceDatabase.getInstance()
				.leafPresentSubtileMask(stamp, rx, rz, localPageX, localPageZ);
	}

	private static int countPopulatedCavePages(TestHarness h, int layerY) {
		Integer count = h.ctx().computeOnClient(mc -> {
			if (mc.player == null) return 0;
			int prx = ((int) Math.floor(mc.player.getX())) >> 9;
			int prz = ((int) Math.floor(mc.player.getZ())) >> 9;
			int total = 0;
			CaveMapManager cm = CaveMapManager.getInstance();
			for (int dz = -1; dz <= 1; dz++) {
				for (int dx = -1; dx <= 1; dx++) {
					CaveMapManager.CaveRegion reg = cm.getRegion(layerY, prx + dx, prz + dz, false);
					if (reg != null) total += reg.getPopulatedPageCount();
				}
			}
			return total;
		});
		return count == null ? 0 : count;
	}
}

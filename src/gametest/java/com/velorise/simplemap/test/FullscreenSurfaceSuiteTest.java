package com.velorise.simplemap.test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.mojang.blaze3d.platform.InputConstants;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.MapPngExporter;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.gui.MapScreen;
import com.velorise.simplemap.client.waypoint.PinNavigation;

/** Tests fullscreen Surface map rendering, zoom, pan drag, chunk grid, and pin route. */
final class FullscreenSurfaceSuiteTest {
	private FullscreenSurfaceSuiteTest() {}

	static void run(TestHarness h) {
		h.ctx().runOnClient(mc -> {
			MapConfig.localCaveMapMode = 0;
			CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
			MapConfig.chunkGridMode = 0;
			MapManager.getInstance().setViewDimensionOverride(null);
			PinNavigation.clear();
		});

		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);

		Boolean open = h.ctx().computeOnClient(mc -> TestHarness.currentScreen(mc) instanceof MapScreen);
		TestHarness.check(Boolean.TRUE.equals(open), "MapScreen failed to open");
		h.snap("02_surface", "01_fullscreen_initial");

		// Zoom out & zoom in via mouse wheel
		h.centerCursor();
		h.ctx().getInput().scroll(-4.0);
		h.ctx().waitTicks(18);
		h.snap("02_surface", "02_zoom_out");

		h.ctx().getInput().scroll(6.0);
		h.ctx().waitTicks(18);
		h.snap("02_surface", "03_zoom_in");

		// Pan via mouse drag and verify center coordinates actually changed
		double beforeX = h.ctx().computeOnClient(mc ->
				TestHarness.currentScreen(mc) instanceof MapScreen ms ? ms.getCenterX() : Double.NaN);
		h.centerCursor();
		h.ctx().getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		h.ctx().waitTicks(2);
		h.ctx().getInput().moveCursor(-160, -90);
		h.ctx().waitTicks(3);
		h.ctx().getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		h.ctx().waitTicks(15);
		double afterX = h.ctx().computeOnClient(mc ->
				TestHarness.currentScreen(mc) instanceof MapScreen ms ? ms.getCenterX() : Double.NaN);
		TestHarness.check(Double.isFinite(beforeX) && Double.isFinite(afterX) && Math.abs(afterX - beforeX) > 1.0,
				"Map drag did not pan centerX: before=" + beforeX + " after=" + afterX);
		h.snap("02_surface", "04_panned");

		// Chunk grid overlay & Slime Chunk grid overlay
		h.ctx().runOnClient(mc -> MapConfig.chunkGridMode = 1);
		h.ctx().waitTicks(10);
		h.snap("02_surface", "05_chunk_grid");

		h.ctx().runOnClient(mc -> MapConfig.chunkGridMode = 2);
		h.ctx().waitTicks(12);
		boolean[] slimeFlags = h.ctx().computeOnClient(mc -> {
			boolean sawTrue = false;
			boolean sawFalse = false;
			for (int cz = -8; cz < 8; cz++) {
				for (int cx = -8; cx < 8; cx++) {
					if (MapConfig.isSlimeChunk(123456789L, cx, cz)) sawTrue = true;
					else sawFalse = true;
				}
			}
			return new boolean[] { sawTrue, sawFalse };
		});
		TestHarness.check(slimeFlags[0] && slimeFlags[1],
				"Slime chunk RNG did not produce mixed true/false over 16x16 chunks");
		h.snap("02_surface", "07_slime_chunk_grid");

		// Pin navigation route
		h.ctx().runOnClient(mc -> {
			MapConfig.chunkGridMode = 0;
			if (mc.player != null) {
				PinNavigation.activate(mc.player.getX() + 80.0, mc.player.getZ() + 48.0);
			}
		});
		h.ctx().waitTicks(15);
		h.snap("02_surface", "06_pin_route");

		// PNG Map Export (VIEW scope around player)
		CompletableFuture<MapPngExporter.ExportResult> exportFuture = h.ctx().computeOnClient(mc -> {
			int px = mc.player != null ? (int) Math.floor(mc.player.getX()) : 0;
			int pz = mc.player != null ? (int) Math.floor(mc.player.getZ()) : 0;
			MapPngExporter.ExportPlan plan = MapPngExporter.buildPlan(
					mc, MapPngExporter.ExportScope.VIEW,
					false, 0, 0, 0, 0,
					px - 128, px + 128, pz - 128, pz + 128);
			TestHarness.check(plan != null && plan.outputWidth() > 0 && plan.outputHeight() > 0,
					"Invalid PNG export plan: " + plan);
			return MapPngExporter.exportAsync(mc, plan, null);
		});
		try {
			h.ctx().waitFor(mc -> exportFuture.isDone(), 200);
			MapPngExporter.ExportResult res = exportFuture.get(5, TimeUnit.SECONDS);
			TestHarness.check(res != null && res.success() && !res.empty() && res.outputFile() != null,
					"PNG export failed: " + (res != null ? res.errorMessage() : "null"));
			Path out = res.outputFile();
			TestHarness.check(Files.exists(out) && Files.size(out) > 1000L,
					"Exported PNG missing or too small: " + out);
			byte[] hdr = Files.readAllBytes(out);
			byte[] pngMagic = { (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };
			boolean magicOk = hdr.length >= 8;
			for (int i = 0; i < 8 && magicOk; i++) {
				if (hdr[i] != pngMagic[i]) magicOk = false;
			}
			TestHarness.check(magicOk, "Exported file is missing valid PNG signature: " + out);
			Files.deleteIfExists(out);
		} catch (Exception ex) {
			TestHarness.check(false, "PNG export threw exception: " + ex.getMessage());
		}

		h.ctx().runOnClient(mc -> {
			// Verify Anvil CompoundTag palette entries never decode to SNBT strings on <1.21.11
			net.minecraft.nbt.ListTag pal = new net.minecraft.nbt.ListTag();
			net.minecraft.nbt.CompoundTag airTag = new net.minecraft.nbt.CompoundTag();
			airTag.putString("Name", "minecraft:air");
			net.minecraft.nbt.CompoundTag grassTag = new net.minecraft.nbt.CompoundTag();
			grassTag.putString("Name", "minecraft:grass_block");
			pal.add(airTag);
			pal.add(grassTag);
			String decoded0 = MapManager.readPaletteBlockName(pal, 0, "fallback");
			String decoded1 = MapManager.readPaletteBlockName(pal, 1, "fallback");
			TestHarness.check("minecraft:air".equals(decoded0),
					"Anvil air palette entry decoded incorrectly: " + decoded0);
			TestHarness.check("minecraft:grass_block".equals(decoded1),
					"Anvil grass palette entry decoded incorrectly: " + decoded1);

			if (mc.player != null) {
				int prx = mc.player.getBlockX() >> 9;
				int prz = mc.player.getBlockZ() >> 9;
				MapManager.Region reg = MapManager.getInstance().getRegion(prx, prz, false);
				if (reg != null) {
					for (String entry : reg.snapshotBlockPalette()) {
						TestHarness.check(entry != null && !entry.startsWith("{") && entry.indexOf('"') < 0,
								"Loaded surface region contains malformed SNBT block palette entry: " + entry);
					}
				}
			}

			MapConfig.chunkGridMode = 0;
			PinNavigation.clear();
		});
		h.closeScreen();
	}
}

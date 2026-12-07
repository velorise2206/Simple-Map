package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.cave.CaveTextureManager.CaveMapManager;
import com.velorise.simplemap.client.gui.MapScreen;

/** Tests Cave Mode layered Y slicing, full cave view, auto Top Y, and high-Y empty cutoff. */
final class CaveModeSuiteTest {
	private CaveModeSuiteTest() {}

	static void run(TestHarness h) {
		h.ctx().runOnClient(mc -> {
			MapConfig.localCaveMapMode = 2;
			CaveMode.setCaveType(mc, CaveMode.CaveType.LAYERED);
			CaveMode.setManualLayer(mc, 48);
		});

		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(40);
		boolean active = h.ctx().computeOnClient(CaveMode::isActive);
		TestHarness.check(active, "CaveMode did not become active in LAYERED mode");
		int populatedPages = h.ctx().computeOnClient(mc -> {
			if (mc.player == null) return 0;
			int prx = ((int) Math.floor(mc.player.getX())) >> 9;
			int prz = ((int) Math.floor(mc.player.getZ())) >> 9;
			int total = 0;
			CaveMapManager cm = CaveMapManager.getInstance();
			for (int dz = -1; dz <= 1; dz++) {
				for (int dx = -1; dx <= 1; dx++) {
					CaveMapManager.CaveRegion reg = cm.getRegion(48, prx + dx, prz + dz, false);
					if (reg != null) total += reg.getPopulatedPageCount();
				}
			}
			return total;
		});
		TestHarness.check(populatedPages >= 4,
				"CaveMode populated too few 64x64 pages at Y=48 (got " + populatedPages + ", expected >= 4)");
		h.snap("03_cave", "01_layered_y48");

		h.ctx().runOnClient(mc -> CaveMode.setManualLayer(mc, 16));
		h.ctx().waitTicks(25);
		int y16 = h.ctx().computeOnClient(CaveMode::getLayerY);
		TestHarness.check(y16 == 16, "Expected CaveMode layerY=16, got " + y16);
		h.snap("03_cave", "02_layered_y16");

		h.ctx().runOnClient(mc -> CaveMode.setManualLayer(mc, -24));
		h.ctx().waitTicks(25);
		h.snap("03_cave", "03_layered_y_minus24");

		// High-Y empty-sky fallback check
		h.ctx().runOnClient(mc -> CaveMode.setManualLayer(mc, 220));
		h.ctx().waitTicks(3);
		h.ctx().waitFor(mc -> !CaveMode.isTransitionActive(), 60);
		h.ctx().waitTicks(5);
		h.snap("03_cave", "04_high_y220_empty_cutoff");

		// Full cave mode
		h.ctx().runOnClient(mc -> CaveMode.setCaveType(mc, CaveMode.CaveType.FULL));
		h.ctx().waitTicks(35);
		h.snap("03_cave", "05_cave_full");

		// Auto Top Y
		h.ctx().runOnClient(mc -> {
			CaveMode.setCaveType(mc, CaveMode.CaveType.LAYERED);
			CaveMode.setAutoTopY(mc);
		});
		h.ctx().waitTicks(25);
		h.snap("03_cave", "06_cave_auto_top_y");

		// Restore Surface
		h.ctx().runOnClient(mc -> {
			CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
			MapConfig.localCaveMapMode = 0;
		});
		h.closeScreen();
	}
}

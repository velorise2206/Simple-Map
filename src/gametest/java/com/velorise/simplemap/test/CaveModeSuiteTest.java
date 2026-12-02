package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.cave.CaveMode;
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
		h.ctx().waitTicks(25);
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

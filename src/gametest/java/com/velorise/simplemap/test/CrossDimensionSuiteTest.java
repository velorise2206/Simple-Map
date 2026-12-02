package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.gui.MapScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/**
 * Tests dimension switching (Overworld -> Nether -> The End -> Overworld),
 * Nether roof cave guard, End island rendering, and cross-dimension map preview.
 */
final class CrossDimensionSuiteTest {
	private CrossDimensionSuiteTest() {}

	static void run(TestHarness h, TestSingleplayerContext sp) {
		h.closeScreen();

		// 1. Visit Nether
		h.runCommand(sp, "execute in minecraft:the_nether run tp @s 0 70 0");
		sp.getClientWorld().waitForChunksDownload(400);
		h.ctx().waitTicks(30);

		h.ctx().runOnClient(mc -> {
			MapConfig.localCaveMapMode = 0;
			CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
			MapManager.getInstance().setViewDimensionOverride(null);
		});
		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);
		h.snap("05_dimensions", "01_nether_surface");

		// Nether Cave Y=64 & Nether Roof Y=126
		h.ctx().runOnClient(mc -> {
			MapConfig.localCaveMapMode = 2;
			CaveMode.setCaveType(mc, CaveMode.CaveType.LAYERED);
			CaveMode.setManualLayer(mc, 64);
		});
		h.ctx().waitTicks(30);
		h.snap("05_dimensions", "02_nether_cave_y64");

		h.ctx().runOnClient(mc -> CaveMode.setManualLayer(mc, 126));
		h.ctx().waitTicks(25);
		h.snap("05_dimensions", "03_nether_roof_y126");

		h.ctx().runOnClient(mc -> {
			CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
			MapConfig.localCaveMapMode = 0;
		});
		h.closeScreen();

		// 2. Visit The End
		h.runCommand(sp, "execute in minecraft:the_end run tp @s 0 70 0");
		sp.getClientWorld().waitForChunksDownload(400);
		h.ctx().waitTicks(30);

		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);
		h.snap("05_dimensions", "04_the_end_surface");
		h.closeScreen();

		// 3. Return to Overworld and test cross-dimension preview override
		h.runCommand(sp, "execute in minecraft:overworld run tp @s 0 80 0");
		sp.getClientWorld().waitForChunksDownload(400);
		h.ctx().waitTicks(25);

		h.ctx().setScreen(MapScreen::new);
		h.ctx().runOnClient(mc -> MapManager.getInstance().setViewDimensionOverride("minecraft:the_nether"));
		h.ctx().waitTicks(30);
		h.snap("05_dimensions", "05_cross_dim_preview_nether");

		h.ctx().runOnClient(mc -> MapManager.getInstance().setViewDimensionOverride("minecraft:the_end"));
		h.ctx().waitTicks(30);
		h.snap("05_dimensions", "06_cross_dim_preview_end");

		h.ctx().runOnClient(mc -> MapManager.getInstance().setViewDimensionOverride(null));
		h.closeScreen();
	}
}

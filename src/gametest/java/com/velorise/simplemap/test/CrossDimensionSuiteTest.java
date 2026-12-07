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
		h.runCommand(sp, "execute in minecraft:the_nether run tp @p 0 70 0");
		h.ctx().waitFor(mc -> mc.level != null && "minecraft:the_nether".equals(mc.level.dimension().identifier().toString()), 200);
		String netherDim = h.ctx().computeOnClient(mc -> mc.level != null ? mc.level.dimension().identifier().toString() : "null");
		TestHarness.check("minecraft:the_nether".equals(netherDim), "Failed to teleport to Nether, still in " + netherDim);
		TestHarness.waitForChunks(h, sp, 400);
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
		h.runCommand(sp, "execute in minecraft:the_end run tp @p 0 70 0");
		h.ctx().waitFor(mc -> mc.level != null && "minecraft:the_end".equals(mc.level.dimension().identifier().toString()), 200);
		String endDim = h.ctx().computeOnClient(mc -> mc.level != null ? mc.level.dimension().identifier().toString() : "null");
		TestHarness.check("minecraft:the_end".equals(endDim), "Failed to teleport to The End, still in " + endDim);
		TestHarness.waitForChunks(h, sp, 400);
		h.ctx().waitTicks(30);

		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);
		h.snap("05_dimensions", "04_the_end_surface");
		h.closeScreen();

		// 3. Return to Overworld and test cross-dimension preview override
		h.runCommand(sp, "execute in minecraft:overworld run tp @p 0 80 0");
		h.ctx().waitFor(mc -> mc.level != null && "minecraft:overworld".equals(mc.level.dimension().identifier().toString()), 200);
		String owDim = h.ctx().computeOnClient(mc -> mc.level != null ? mc.level.dimension().identifier().toString() : "null");
		TestHarness.check("minecraft:overworld".equals(owDim), "Failed to return to Overworld, still in " + owDim);
		TestHarness.waitForChunks(h, sp, 400);
		h.ctx().waitTicks(25);

		h.ctx().runOnClient(mc -> MapManager.getInstance().switchToDimension("minecraft:the_nether"));
		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);
		String previewNether = h.ctx().computeOnClient(mc -> MapManager.getInstance().getCurrentDimensionResourceId());
		TestHarness.check("minecraft:the_nether".equals(previewNether),
				"Cross-dimension Nether preview failed, active dim=" + previewNether);
		h.snap("05_dimensions", "05_cross_dim_preview_nether");
		h.closeScreen();

		h.ctx().runOnClient(mc -> MapManager.getInstance().switchToDimension("minecraft:the_end"));
		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(35);
		String previewEnd = h.ctx().computeOnClient(mc -> MapManager.getInstance().getCurrentDimensionResourceId());
		TestHarness.check("minecraft:the_end".equals(previewEnd),
				"Cross-dimension End preview failed, active dim=" + previewEnd);
		h.snap("05_dimensions", "06_cross_dim_preview_end");
		h.closeScreen();

		h.ctx().runOnClient(mc -> MapManager.getInstance().returnToLiveDimension(mc));
	}
}

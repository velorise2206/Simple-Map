package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Tests minimap shapes, rotation, zoom, night mode, and HUD waypoint modes. */
final class MinimapSuiteTest {
	private MinimapSuiteTest() {}

	static void run(TestHarness h, TestSingleplayerContext sp) {
		h.closeScreen();
		h.ctx().runOnClient(mc -> {
			MapConfig.minimapEnabled = true;
			MapConfig.minimapCircle = false;
			MapConfig.minimapRotate = false;
			MapConfig.minimapNightMode = 0;
			MapConfig.minimapZoom = 1.0f;
			MapConfig.waypointsVisible = true;
			MapConfig.minimapWaypointsVisible = true;
		});
		h.ctx().waitTicks(20);
		h.snap("01_minimap", "01_square_default");

		h.ctx().runOnClient(mc -> MapConfig.minimapCircle = true);
		h.ctx().waitTicks(12);
		h.snap("01_minimap", "02_circle");

		h.ctx().runOnClient(mc -> MapConfig.minimapRotate = true);
		h.ctx().waitTicks(12);
		h.snap("01_minimap", "03_circle_rotate");

		h.ctx().runOnClient(mc -> {
			MapConfig.minimapCircle = false;
			MapConfig.minimapRotate = false;
			MapConfig.minimapZoom = 2.0f;
		});
		h.ctx().waitTicks(12);
		h.snap("01_minimap", "04_zoom_2x");

		h.runCommand(sp, "time set midnight");
		h.ctx().runOnClient(mc -> {
			MapConfig.minimapZoom = 1.0f;
			MapConfig.minimapNightMode = 2;
		});
		h.ctx().waitTicks(15);
		h.snap("01_minimap", "05_night_mode");

		h.runCommand(sp, "time set noon");
		h.ctx().runOnClient(mc -> MapConfig.minimapNightMode = 0);
		h.ctx().waitTicks(10);
	}
}

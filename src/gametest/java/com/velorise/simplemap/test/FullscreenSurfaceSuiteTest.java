package com.velorise.simplemap.test;

import com.mojang.blaze3d.platform.InputConstants;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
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
		h.ctx().getInput().setCursorPos(800, 450);
		h.ctx().getInput().scroll(-4.0);
		h.ctx().waitTicks(18);
		h.snap("02_surface", "02_zoom_out");

		h.ctx().getInput().scroll(6.0);
		h.ctx().waitTicks(18);
		h.snap("02_surface", "03_zoom_in");

		// Pan via mouse drag and verify center coordinates actually changed
		double beforeX = h.ctx().computeOnClient(mc ->
				TestHarness.currentScreen(mc) instanceof MapScreen ms ? ms.getCenterX() : Double.NaN);
		h.ctx().getInput().setCursorPos(800, 450);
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

		// Chunk grid overlay
		h.ctx().runOnClient(mc -> MapConfig.chunkGridMode = 1);
		h.ctx().waitTicks(10);
		h.snap("02_surface", "05_chunk_grid");

		// Pin navigation route
		h.ctx().runOnClient(mc -> {
			MapConfig.chunkGridMode = 0;
			if (mc.player != null) {
				PinNavigation.activate(mc.player.getX() + 80.0, mc.player.getZ() + 48.0);
			}
		});
		h.ctx().waitTicks(15);
		h.snap("02_surface", "06_pin_route");

		h.ctx().runOnClient(mc -> PinNavigation.clear());
		h.closeScreen();
	}
}

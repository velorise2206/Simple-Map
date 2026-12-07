package com.velorise.simplemap.test;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MinimapRenderer;
import com.velorise.simplemap.client.waypoint.PinNavigation;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;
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
		long hudBefore = h.ctx().computeOnClient(mc -> MinimapRenderer.getInstance().getRenderedHudFrames());
		h.ctx().waitTicks(20);
		long hudAfter = h.ctx().computeOnClient(mc -> MinimapRenderer.getInstance().getRenderedHudFrames());
		TestHarness.check(hudAfter > hudBefore,
				"Minimap HUD did not render any frames (before=" + hudBefore + ", after=" + hudAfter + ")");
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

		// 2.3.0 HUD additions: Biome + Game Time + HUD Waypoints (Locator Bar & In-World)
		Waypoint tempBeacon = h.ctx().computeOnClient(mc -> {
			double px = mc.player != null ? mc.player.getX() : 0.0;
			double py = mc.player != null ? mc.player.getY() : 80.0;
			double pz = mc.player != null ? mc.player.getZ() : 0.0;
			Waypoint wp = new Waypoint("Locator Beacon", px + 24.0, py, pz + 12.0,
					-1, "minecraft:beacon", 1.0f, "minecraft:overworld", false, "Default");
			WaypointManager.getInstance().addWaypoint(wp);
			PinNavigation.activate(px - 20.0, pz + 28.0);
			MapConfig.minimapShowBiome = true;
			MapConfig.minimapTimeMode = 3;
			MapConfig.hudWaypointMode = 1;
			return wp;
		});
		long locatorBefore = h.ctx().computeOnClient(mc -> MinimapRenderer.getInstance().getRenderedHudFrames());
		h.ctx().waitTicks(15);
		long locatorAfter = h.ctx().computeOnClient(mc -> MinimapRenderer.getInstance().getRenderedHudFrames());
		TestHarness.check(locatorAfter > locatorBefore,
				"Minimap HUD did not render in Biome/Time/LocatorBar mode (before="
						+ locatorBefore + ", after=" + locatorAfter + ")");
		h.snap("01_minimap", "06_biome_time_locator_bar");

		h.ctx().runOnClient(mc -> MapConfig.hudWaypointMode = 2);
		h.ctx().waitTicks(12);
		h.snap("01_minimap", "07_in_world_waypoints");

		h.ctx().runOnClient(mc -> {
			WaypointManager.getInstance().removeWaypoint(tempBeacon);
			PinNavigation.clear();
			MapConfig.minimapShowBiome = false;
			MapConfig.minimapTimeMode = 0;
			MapConfig.hudWaypointMode = 0;
		});
		h.ctx().waitTicks(5);
	}
}

package com.velorise.simplemap.test;

import java.util.ArrayList;
import java.util.List;

import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.gui.MapScreen;
import com.velorise.simplemap.client.gui.WaypointListScreen;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager;
import com.velorise.simplemap.client.waypoint.PinNavigation.WaypointManager.Waypoint;

/**
 * Tests Waypoint rendering on the fullscreen map (including the 26.3 visibility fix),
 * Waypoint Manager framed map panel, large-coordinate row layout, cross-dimension focus,
 * and Add Waypoint screen layout.
 */
final class WaypointUiSuiteTest {
	private WaypointUiSuiteTest() {}

	static void run(TestHarness h) {
		List<Waypoint> created = new ArrayList<>();
		h.ctx().runOnClient(mc -> {
			MapConfig.waypointsVisible = true;
			MapConfig.minimapWaypointsVisible = true;
			MapConfig.waypointScale = 5.0f;
			MapManager.getInstance().setViewDimensionOverride(null);

			double px = mc.player != null ? mc.player.getX() : 0.0;
			double py = mc.player != null ? mc.player.getY() : 80.0;
			double pz = mc.player != null ? mc.player.getZ() : 0.0;

			WaypointManager mgr = WaypointManager.getInstance();
			Waypoint w1 = new Waypoint("Base Chest", px + 18.0, py, pz + 12.0, -1, "minecraft:chest", 1.0f, "minecraft:overworld", false, "Default");
			Waypoint w2 = new Waypoint("Spawn Compass", px - 22.0, py, pz - 16.0, -1, "minecraft:compass", 1.0f, "minecraft:overworld", false, "Default");
			Waypoint w3 = new Waypoint("Far Lands Coords", 999973.0, 80.0, 999712.0, -1, "minecraft:ender_pearl", 1.0f, "minecraft:overworld", false, "Far");
			Waypoint w4 = new Waypoint("Nether Hub", -83.0, 65.0, -184.0, -1, "minecraft:netherrack", 1.0f, "minecraft:the_nether", false, "Default");
			Waypoint w5 = new Waypoint("End City", -232.0, 68.0, -1527.0, -1, "minecraft:end_stone", 1.0f, "minecraft:the_end", false, "Default");

			for (Waypoint w : List.of(w1, w2, w3, w4, w5)) {
				mgr.addWaypoint(w);
				created.add(w);
			}
		});

		int owCount = h.ctx().computeOnClient(mc ->
				WaypointManager.getInstance().getWaypointsForDimension("minecraft:overworld").size());
		TestHarness.check(owCount >= 3, "Expected >=3 Overworld waypoints, got " + owCount);

		// Verify Waypoint Groups / Sets listing and visibility toggling
		List<String> groups = h.ctx().computeOnClient(mc -> WaypointManager.getInstance().getAvailableGroups());
		TestHarness.check(groups.contains("Default") && groups.contains("Far"),
				"Expected groups [Default, Far], got " + groups);

		// 1. Fullscreen map — verify waypoint icons render visibly on map
		h.ctx().setScreen(MapScreen::new);
		h.ctx().waitTicks(25);
		h.snap("04_waypoints", "01_fullscreen_map_waypoints");

		h.ctx().runOnClient(mc -> {
			MapConfig.toggleWaypointGroupHidden("Far");
			WaypointManager.getInstance().refreshVisibilitySnapshots();
		});
		int hiddenOwCount = h.ctx().computeOnClient(mc -> {
			TestHarness.check(MapConfig.isWaypointGroupHidden("Far"), "Expected group 'Far' to be hidden");
			return WaypointManager.getInstance().getWaypointsForDimension("minecraft:overworld").size();
		});
		TestHarness.check(hiddenOwCount == owCount - 1,
				"Expected Overworld waypoints to decrease by 1 when 'Far' hidden: before=" + owCount + " after=" + hiddenOwCount);
		h.ctx().waitTicks(12);
		h.snap("04_waypoints", "04_group_hidden");

		h.ctx().runOnClient(mc -> {
			if (MapConfig.isWaypointGroupHidden("Far")) {
				MapConfig.toggleWaypointGroupHidden("Far");
			}
			WaypointManager.getInstance().refreshVisibilitySnapshots();
		});
		int restoredOwCount = h.ctx().computeOnClient(mc -> {
			TestHarness.check(!MapConfig.isWaypointGroupHidden("Far"), "Expected group 'Far' to be visible again");
			return WaypointManager.getInstance().getWaypointsForDimension("minecraft:overworld").size();
		});
		TestHarness.check(restoredOwCount == owCount,
				"Expected Overworld waypoints restored to " + owCount + ", got " + restoredOwCount);

		// Verify Teleport permission and customTeleportCommand resolution
		h.ctx().runOnClient(mc -> {
			MapConfig.customTeleportCommand = "";
			TestHarness.check(MapManager.MapTeleportController.canTeleport(mc),
					"Expected canTeleport=true in Creative/OP Singleplayer");
			MapConfig.customTeleportCommand = "/teleport {player} {x} {y} {z}";
			TestHarness.check(MapManager.MapTeleportController.canTeleport(mc),
					"Expected canTeleport=true with valid custom /teleport command");
			MapConfig.customTeleportCommand = "";
		});

		// Verify chat coordinate dimension inference & clickable link enhancement
		h.ctx().runOnClient(mc -> {
			String owSample = "<Velorise> Location at [119, 99, -1065] in Overworld";
			TestHarness.check("minecraft:overworld".equals(
					com.velorise.simplemap.SimpleMapCommon.inferDimensionFromChatMessage(owSample)),
					"Expected Overworld dimension from share message");
			TestHarness.check("minecraft:the_nether".equals(
					com.velorise.simplemap.SimpleMapCommon.inferDimensionFromChatMessage("Waypoint at [10, 64, -20] in The Nether")),
					"Expected Nether dimension from share message");
			TestHarness.check("minecraft:the_end".equals(
					com.velorise.simplemap.SimpleMapCommon.inferDimensionFromChatMessage("Vị trí tại [10, 64, -20] ở Kết Thúc")),
					"Expected End dimension from Vietnamese share message");
			TestHarness.check("".equals(
					com.velorise.simplemap.SimpleMapCommon.inferDimensionFromChatMessage("Location at [10, 64, -20] in ending")),
					"Expected empty dimension for partial word 'ending'");

			//? if fabric {
			net.minecraft.network.chat.Component rawMsg = net.minecraft.network.chat.Component.literal(owSample);
			net.minecraft.network.chat.Component enhanced = com.velorise.simplemap.SimpleMap.ClientGameEvents.enhanceIncomingChatMessage(rawMsg);
			TestHarness.check(enhanced != null, "Expected enhanced chat message");
			String[] foundCmd = { "" };
			//? if >=26.4 {
			/*enhanced.visitUnbounded((style, segment) -> {
			*///?} else {
			enhanced.visit((style, segment) -> {
			//?}
				net.minecraft.network.chat.ClickEvent click = style.getClickEvent();
				if (click != null) {
					//? if >=1.21.11 {
					if (click instanceof net.minecraft.network.chat.ClickEvent.RunCommand rc) {
						foundCmd[0] = rc.command();
					}
					//?} else {
					/*if (click.getAction() == net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND) {
						foundCmd[0] = click.getValue();
					}
					*///?}
				}
				return java.util.Optional.empty();
			}, net.minecraft.network.chat.Style.EMPTY);
			TestHarness.check("/simplemap_view 119 99 -1065 minecraft:overworld".equals(foundCmd[0]),
					"Expected RUN_COMMAND '/simplemap_view 119 99 -1065 minecraft:overworld', got '" + foundCmd[0] + "'");
			// Smoke-test ChatComponent mixin execution path
			//? if >=26.2 {
			mc.gui.hud.getChat().addClientSystemMessage(rawMsg);
			//?} elif >=26.1 {
			/*mc.gui.getChat().addClientSystemMessage(rawMsg);
			*///?} else {
			/*mc.gui.getChat().addMessage(rawMsg);
			*///?}
			//?}
		});

		// 2. Waypoint Manager screen (framed map panel + large coords row)
		h.ctx().setScreen(() -> new WaypointListScreen(null));
		h.ctx().waitTicks(25);
		h.snap("04_waypoints", "02_waypoint_manager_list");

		// 3. Add Waypoint screen (framed map panel + Group hint fit)
		h.ctx().setScreen(() -> new WaypointListScreen.AddWaypointScreen(
				null, 999973.5, 80.0, 999712.5, "minecraft:overworld"));
		h.ctx().waitTicks(20);
		h.snap("04_waypoints", "03_add_waypoint_screen");

		// Clean up test waypoints & config state
		h.closeScreen();
		h.ctx().runOnClient(mc -> {
			if (MapConfig.isWaypointGroupHidden("Far")) {
				MapConfig.toggleWaypointGroupHidden("Far");
			}
			MapConfig.customTeleportCommand = "";
			WaypointManager mgr = WaypointManager.getInstance();
			for (Waypoint w : created) {
				mgr.removeWaypoint(w);
			}
		});
		h.ctx().waitTicks(5);
	}
}

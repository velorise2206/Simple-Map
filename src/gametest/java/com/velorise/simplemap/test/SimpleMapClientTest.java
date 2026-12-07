package com.velorise.simplemap.test;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import com.velorise.simplemap.client.MapDebugRecorder;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;

/**
 * Master Client GameTest entrypoint for Velorise Simple Map.
 *
 * <p>Run all suites with {@code ./gradlew :26.3-neoforge:runClientGameTest} (or any other version),
 * or select specific suites via {@code SIMPLEMAP_TESTS=minimap,surface,cave,waypoints,dimensions,stability,multiplayer}.</p>
 */
public class SimpleMapClientTest implements FabricClientGameTest {

	@Override
	public void runTest(ClientGameTestContext context) {
		//? if <26.4 {
		context.getInput().resizeWindow(1600, 900);
		//?}
		context.runOnClient(mc -> {
			mc.options.renderDistance().set(10);
			if (MapDebugRecorder.getInstance().isOverlayVisible()) {
				MapDebugRecorder.getInstance().toggleOverlay();
			}
		});

		TestHarness harness = new TestHarness(context);
		Set<String> selected = selectedSuites();

		try (TestSingleplayerContext sp = context.worldBuilder()
				.setUseConsistentSettings(false)
				.adjustSettings(s -> s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE))
				.create()) {
			TestHarness.waitForChunks(harness, sp, 400);
			context.waitTicks(30);

			if (shouldRun(selected, "minimap")) {
				harness.runSuite("minimap", () -> MinimapSuiteTest.run(harness, sp));
			}
			if (shouldRun(selected, "surface")) {
				harness.runSuite("surface", () -> FullscreenSurfaceSuiteTest.run(harness));
			}
			if (shouldRun(selected, "cave")) {
				harness.runSuite("cave", () -> CaveModeSuiteTest.run(harness));
			}
			if (shouldRun(selected, "waypoints")) {
				harness.runSuite("waypoints", () -> WaypointUiSuiteTest.run(harness));
			}
			if (shouldRun(selected, "dimensions")) {
				harness.runSuite("dimensions", () -> CrossDimensionSuiteTest.run(harness, sp));
			}
			if (shouldRun(selected, "stability")) {
				harness.runSuite("stability", () -> ConfigAndStabilitySuiteTest.run(harness));
			}
			if (shouldRun(selected, "multiplayer")) {
				harness.runSuite("multiplayer", () -> MultiplayerSuiteTest.run(harness, sp));
			}
		}

		// Clean exit after world leave — verifies no shutdown hang/deadlock
		context.waitTicks(10);
		harness.writeSummaryAndThrowIfFailed();
	}

	private static Set<String> selectedSuites() {
		String raw = System.getProperty("simplemap.tests",
				System.getenv().getOrDefault("SIMPLEMAP_TESTS", "all"));
		Set<String> set = new LinkedHashSet<>();
		if (raw == null || raw.isBlank()) {
			set.add("all");
			return set;
		}
		for (String token : raw.split(",")) {
			String clean = token.trim().toLowerCase(Locale.ROOT);
			if (!clean.isEmpty()) set.add(clean);
		}
		return set;
	}

	private static boolean shouldRun(Set<String> selected, String suite) {
		return selected.contains("all") || selected.contains(suite);
	}
}

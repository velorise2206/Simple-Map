package com.velorise.simplemap.test;

import com.velorise.simplemap.ModItems;
import com.velorise.simplemap.client.MapConfig;
import com.velorise.simplemap.client.MapManager;
import com.velorise.simplemap.client.cave.CaveMode;
import com.velorise.simplemap.client.gui.MapConfigScreen;
import com.velorise.simplemap.client.gui.MapScreen;

/**
 * Tests 4-tab MapConfigScreen layout, resource-pack color reload, Map Book registration,
 * and rapid open/close + Surface/Cave toggle stability.
 */
final class ConfigAndStabilitySuiteTest {
	private ConfigAndStabilitySuiteTest() {}

	static void run(TestHarness h) {
		// 1. Config screen: Map tab -> HUD tab -> Style tab -> System tab
		h.ctx().setScreen(() -> new MapConfigScreen(new MapScreen()));
		h.ctx().waitTicks(15);
		h.snap("06_config_stability", "01_config_screen_top");

		h.ctx().runOnClient(mc -> {
			if (TestHarness.currentScreen(mc) instanceof MapConfigScreen cfg) {
				cfg.selectTab(1);
			}
		});
		h.ctx().waitTicks(10);
		h.snap("06_config_stability", "02_config_tab_hud");

		h.ctx().runOnClient(mc -> {
			if (TestHarness.currentScreen(mc) instanceof MapConfigScreen cfg) {
				cfg.selectTab(2);
			}
		});
		h.ctx().waitTicks(6);
		h.ctx().runOnClient(mc -> {
			if (TestHarness.currentScreen(mc) instanceof MapConfigScreen cfg) {
				cfg.selectTab(3);
			}
		});
		h.ctx().waitTicks(10);
		h.snap("06_config_stability", "03_config_tab_system");
		h.closeScreen();

		// 2. Resource pack color cache reload (F3+T path) & Map Book items check
		h.ctx().runOnClient(mc -> {
			MapManager.getInstance().onVisualStyleChanged(false, true);
			TestHarness.check(ModItems.EMPTY_MAP_BOOK.get() != null && ModItems.MAP_BOOK.get() != null,
					"Map Book items failed to register");
		});
		h.ctx().waitTicks(10);

		// 3. Rapid open/close + Surface/Cave stress loop (no crash / no runaway heap)
		String memBefore = TestHarness.memorySnapshot();
		for (int i = 0; i < 5; i++) {
			final boolean cave = (i % 2 == 1);
			h.ctx().runOnClient(mc -> {
				MapConfig.localCaveMapMode = cave ? 2 : 0;
				CaveMode.setCaveType(mc, cave ? CaveMode.CaveType.LAYERED : CaveMode.CaveType.OFF);
			});
			h.ctx().setScreen(MapScreen::new);
			h.ctx().waitTicks(10);
			h.closeScreen();
		}
		h.ctx().runOnClient(mc -> {
			CaveMode.setCaveType(mc, CaveMode.CaveType.OFF);
			MapConfig.localCaveMapMode = 0;
		});
		h.ctx().waitTicks(10);
		String memAfter = TestHarness.memorySnapshot();
		TestHarness.LOGGER.info("Stability loop memory: before=[{}] after=[{}]", memBefore, memAfter);
		h.snap("06_config_stability", "04_after_stress_loop");
	}
}

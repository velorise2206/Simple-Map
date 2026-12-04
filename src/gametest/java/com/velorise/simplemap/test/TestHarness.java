package com.velorise.simplemap.test;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;

/**
 * Shared test utilities for Velorise Simple Map's automated Client GameTest suite:
 * categorized screenshot capture, structured PASS/FAIL tracking, memory snapshots,
 * and summary report generation.
 */
final class TestHarness {
	static final Logger LOGGER = LoggerFactory.getLogger("simplemap-test");

	record CaseResult(String name, boolean passed, long durationMs, String detail, List<String> screenshots) {}

	private final ClientGameTestContext ctx;
	private final Path gameDir;
	private final Path screenshotRoot;
	private final List<CaseResult> results = new ArrayList<>();
	private final List<String> currentScreenshots = new ArrayList<>();
	private int shotCounter = 0;

	TestHarness(ClientGameTestContext ctx) {
		this.ctx = ctx;
		this.gameDir = ctx.computeOnClient(mc -> mc.gameDirectory.toPath());
		this.screenshotRoot = gameDir.resolve("screenshots").resolve("simplemap-tests");
		try {
			Files.createDirectories(screenshotRoot);
		} catch (IOException e) {
			throw new RuntimeException("Failed to create screenshot directory " + screenshotRoot, e);
		}
	}

	ClientGameTestContext ctx() {
		return ctx;
	}

	Path gameDir() {
		return gameDir;
	}

	/** Captures a screenshot and moves it into screenshots/simplemap-tests/<category>/<name>.png. */
	Path snap(String category, String name) {
		ctx.waitTicks(4);
		String rawName = String.format(Locale.ROOT, "sm_%03d_%s_%s", ++shotCounter, category, name);
		Path raw = ctx.takeScreenshot(rawName);
		Path catDir = screenshotRoot.resolve(category);
		Path dst = catDir.resolve(name + ".png");
		try {
			Files.createDirectories(catDir);
			if (raw != null && Files.exists(raw)) {
				Files.move(raw, dst, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			LOGGER.warn("Could not organize screenshot {} -> {}: {}", raw, dst, e.getMessage());
		}
		String rel = category + "/" + name + ".png";
		currentScreenshots.add(rel);
		LOGGER.info("[SHOT] {}", rel);
		return dst;
	}

	/** Runs one named test suite, catching assertion errors so remaining suites still run and report. */
	void runSuite(String name, Runnable body) {
		LOGGER.info("=== START SUITE: {} ===", name);
		currentScreenshots.clear();
		long start = System.currentTimeMillis();
		try {
			body.run();
			long elapsed = System.currentTimeMillis() - start;
			results.add(new CaseResult(name, true, elapsed, "OK", List.copyOf(currentScreenshots)));
			LOGGER.info("=== PASS SUITE: {} ({} ms, {} shots) ===", name, elapsed, currentScreenshots.size());
		} catch (Throwable t) {
			long elapsed = System.currentTimeMillis() - start;
			String msg = t.getClass().getSimpleName() + ": " + (t.getMessage() == null ? "" : t.getMessage());
			results.add(new CaseResult(name, false, elapsed, msg, List.copyOf(currentScreenshots)));
			LOGGER.error("=== FAIL SUITE: {} ({} ms): {} ===", name, elapsed, msg, t);
			try {
				snap("99_failures", name + "_failure");
			} catch (Throwable ignored) {
			}
		}
	}

	/** Runs a server command cleanly and waits a few ticks for state sync. */
	void runCommand(TestSingleplayerContext sp, String command) {
		sp.getServer().runCommand(command);
		ctx.waitTicks(10);
	}

	/** Closes any open screen cleanly. */
	void closeScreen() {
		ctx.setScreen(() -> null);
		ctx.waitTicks(4);
	}

	/** Moves the mouse cursor to the center of the current game window (in screen pixels). */
	void centerCursor() {
		double[] center = ctx.computeOnClient(mc -> new double[] {
				mc.getWindow().getScreenWidth() / 2.0,
				mc.getWindow().getScreenHeight() / 2.0
		});
		ctx.getInput().setCursorPos(center[0], center[1]);
	}

	/** Checks that a condition holds, throwing AssertionError with clear context otherwise. */
	static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	/** Returns a compact JVM heap + GC snapshot string for summary reporting. */
	static String memorySnapshot() {
		Runtime rt = Runtime.getRuntime();
		double usedMiB = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);
		double maxMiB = rt.maxMemory() / (1024.0 * 1024.0);
		long gcCount = 0;
		long gcTimeMs = 0;
		for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
			long c = gc.getCollectionCount();
			long t = gc.getCollectionTime();
			if (c > 0) gcCount += c;
			if (t > 0) gcTimeMs += t;
		}
		return String.format(Locale.ROOT, "heap=%.1f/%.1f MiB, gc=%dx (%d ms)", usedMiB, maxMiB, gcCount, gcTimeMs);
	}

	/** Writes simplemap-test-summary.txt in the game directory and throws if any suite failed. */
	void writeSummaryAndThrowIfFailed() {
		int passed = 0;
		int failed = 0;
		StringBuilder sb = new StringBuilder();
		sb.append("Velorise Simple Map — Automated Client GameTest Summary\n");
		sb.append("=======================================================\n");
		sb.append("Final Memory: ").append(memorySnapshot()).append("\n\n");
		for (CaseResult r : results) {
			if (r.passed()) passed++; else failed++;
			sb.append(String.format(Locale.ROOT, "[%s] %-28s (%5d ms, %2d shots) %s%n",
					r.passed() ? "PASS" : "FAIL", r.name(), r.durationMs(), r.screenshots().size(), r.detail()));
			for (String s : r.screenshots()) {
				sb.append("    - screenshots/simplemap-tests/").append(s).append("\n");
			}
		}
		sb.append("\nTotal: ").append(passed).append(" passed, ").append(failed).append(" failed.\n");

		Path summaryPath = gameDir.resolve("simplemap-test-summary.txt");
		try {
			Files.writeString(summaryPath, sb.toString(), StandardCharsets.UTF_8);
			LOGGER.info("Wrote test summary to {}", summaryPath);
		} catch (IOException e) {
			LOGGER.error("Failed to write summary: {}", e.getMessage());
		}

		if (failed > 0) {
			throw new AssertionError(failed + " Simple Map test suite(s) failed — see " + summaryPath);
		}
	}

	/** Convenience: waits for chunks around the player across all loader/version APIs. */
	static void waitForChunks(TestHarness h, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp, int timeoutTicks) {
		//? if fabric {
		h.ctx().waitFor(mc -> {
			if (mc.level == null || mc.player == null) return false;
			int distance = Math.max(2, mc.options.getEffectiveRenderDistance() - 1);
			int radiusSq = distance * distance;
			net.minecraft.world.level.ChunkPos center = mc.player.chunkPosition();
			//? if >=26.1 {
			int cx = center.x();
			int cz = center.z();
			//?} else {
			/*int cx = center.x;
			int cz = center.z;
			*///?}
			for (int dz = -distance; dz <= distance; dz++) {
				for (int dx = -distance; dx <= distance; dx++) {
					if (dx * dx + dz * dz > radiusSq) continue;
					if (!mc.level.getChunkSource().hasChunk(cx + dx, cz + dz)) return false;
				}
			}
			return true;
		}, Math.max(timeoutTicks, 800));
		//?} else {
		/*sp.getClientWorld().waitForChunksDownload(timeoutTicks);
		*///?}
	}

	/** Convenience: gets current screen on client thread across all MC versions. */
	static net.minecraft.client.gui.screens.Screen currentScreen(Minecraft mc) {
		return mc.gui.screen();
	}
}

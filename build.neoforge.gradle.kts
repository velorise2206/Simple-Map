plugins {
	id("net.neoforged.moddev")
}

version = "${property("mod_version")}+neoforge-${findProperty("minecraft_label") ?: sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val main = sourceSets.main.get()
val gameshim = sourceSets.create("gameshim")
val gametest = sourceSets.create("gametest") {
	compileClasspath += main.output + gameshim.output
	runtimeClasspath += main.output + gameshim.output
}

neoForge {
	version = property("neoforge_version") as String
	addModdingDependenciesTo(gameshim)
	addModdingDependenciesTo(gametest)

	mods {
		register("simplemap") { sourceSet(main) }
		register("simplemap_gameshim") { sourceSet(gameshim) }
		register("simplemap_test") { sourceSet(gametest) }
	}

	runs {
		register("client") {
			client()
			gameDirectory = project.file("run")
			if ("true".equals(System.getProperty("simplemap.debug"), ignoreCase = true) ||
				"true".equals(System.getenv("SIMPLEMAP_DEBUG"), ignoreCase = true) ||
				project.hasProperty("simplemap.debug")
			) {
				systemProperty("simplemap.debug", "true")
			}
			loadedMods = listOf(mods["simplemap"])
		}
		register("clientGameTest") {
			client()
			sourceSet = gametest
			loadedMods = listOf(mods["simplemap"], mods["simplemap_gameshim"], mods["simplemap_test"])
			gameDirectory = project.file("build/run/clientGameTest")
			systemProperty("simplemap.gameshim", "true")
			systemProperty("simplemap.debug", "true")
		}
	}
}

dependencies {
	compileOnly("org.jspecify:jspecify:1.0.0")
	"gameshimCompileOnly"("org.jspecify:jspecify:1.0.0")
	"gametestCompileOnly"("org.jspecify:jspecify:1.0.0")
}

apply(from = rootProject.file("gradle/common.gradle.kts"))

sourceSets.configureEach {
	java.exclude(
		"com/velorise/simplemap/mixin/SimpleMapChatComponentMixin.java",
		"com/velorise/simplemap/mixin/SimpleMapGuiMixin.java",
		"com/velorise/simplemap/mixin/SimpleMapResultSlotAccessor.java",
		"com/velorise/simplemap/mixin/SimpleMapResultSlotMixin.java",
		"com/velorise/simplemap/client/SimpleMapModMenuIntegration.java",
		"com/velorise/simplemap/**/fabric/**",
		"com/velorise/simplemap/**/forge/**",
	)
}

tasks.withType<ProcessResources>().configureEach {
	exclude("fabric.mod.json", "simplemap.fabric.mixins.json", "META-INF/mods.toml")
}

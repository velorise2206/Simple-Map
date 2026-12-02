plugins {
	id("net.neoforged.moddev.legacyforge")
}

version = "${property("mod_version")}+forge-${findProperty("minecraft_label") ?: sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val main = sourceSets.main.get()
val gameshim = sourceSets.create("gameshim")
val gametest = sourceSets.create("gametest") {
	compileClasspath += main.output + gameshim.output
	runtimeClasspath += main.output + gameshim.output
}

legacyForge {
	version = "${property("minecraft_version")}-${property("forge_version")}"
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
			programArguments.addAll("--mixin.config", "simplemap-gameshim.mixins.json")
		}
	}
}

mixin {
	add(main, "simplemap.refmap.json")
	add(gameshim, "simplemap-gameshim.refmap.json")
	config("simplemap.mixins.json")
}

tasks.named<Jar>("jar") {
	manifest.attributes("MixinConfigs" to "simplemap.mixins.json")
}

tasks.matching { it.name == "reobfJar" }.configureEach {
	dependsOn(gameshim.compileJavaTaskName)
}

dependencies {
	annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
	"gameshimAnnotationProcessor"("org.spongepowered:mixin:0.8.5:processor")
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
		"com/velorise/simplemap/**/neoforge/**",
	)
}

tasks.withType<ProcessResources>().configureEach {
	exclude("fabric.mod.json", "simplemap.fabric.mixins.json", "META-INF/neoforge.mods.toml")
	val refmaps = mapOf("simplemap.mixins.json" to "simplemap.refmap.json", "simplemap-gameshim.mixins.json" to "simplemap-gameshim.refmap.json")
	filesMatching(refmaps.keys) {
		filter { line ->
			if (line.trim() == "\"required\": true,") line + "\n  \"refmap\": \"${refmaps.getValue(name)}\","
			else line
		}
	}
}

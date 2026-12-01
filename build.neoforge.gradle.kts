plugins {
	id("net.neoforged.moddev")
}

version = "${property("mod_version")}+neoforge-${findProperty("minecraft_label") ?: sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val main = sourceSets.main.get()

neoForge {
	version = property("neoforge_version") as String

	mods {
		register("simplemap") { sourceSet(main) }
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
	}
}

apply(from = rootProject.file("gradle/common.gradle.kts"))

sourceSets.configureEach {
	java.exclude(
		"com/velorise/simplemap/mixin/SimpleMapChatComponentMixin.java",
		"com/velorise/simplemap/mixin/SimpleMapGuiMixin.java",
		"com/velorise/simplemap/mixin/SimpleMapResultSlotAccessor.java",
		"com/velorise/simplemap/mixin/SimpleMapResultSlotMixin.java",
		"com/velorise/simplemap/client/SimpleMapModMenuIntegration.java",
	)
}

tasks.withType<ProcessResources>().configureEach {
	exclude("fabric.mod.json", "simplemap.fabric.mixins.json", "META-INF/mods.toml")
}

plugins {
	id("net.neoforged.moddev.legacyforge")
}

version = "${property("mod_version")}+forge-${findProperty("minecraft_label") ?: sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val main = sourceSets.main.get()

legacyForge {
	version = "${property("minecraft_version")}-${property("forge_version")}"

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

mixin {
	add(main, "simplemap.refmap.json")
	config("simplemap.mixins.json")
}

tasks.named<Jar>("jar") {
	manifest.attributes("MixinConfigs" to "simplemap.mixins.json")
}

dependencies {
	annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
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
	exclude("fabric.mod.json", "simplemap.fabric.mixins.json", "META-INF/neoforge.mods.toml")
	filesMatching("simplemap.mixins.json") {
		filter { line ->
			if (line.trim() == "\"required\": true,") line + "\n  \"refmap\": \"simplemap.refmap.json\","
			else line
		}
	}
}

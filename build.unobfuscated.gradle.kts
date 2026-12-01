plugins {
	id("net.fabricmc.fabric-loom")
}

version = "${property("mod_version")}+fabric-${sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val debugClientEnabled =
	"true".equals(System.getProperty("simplemap.debug"), ignoreCase = true) ||
		"true".equals(System.getenv("SIMPLEMAP_DEBUG"), ignoreCase = true) ||
		project.hasProperty("simplemap.debug")

loom {
	mods {
		register("simplemap") {
			sourceSet(sourceSets.main.get())
		}
	}
	runs {
		named("client") {
			ideConfigGenerated(true)
			runDir("run")
			if (debugClientEnabled) {
				property("simplemap.debug", "true")
			}
		}
	}
}

dependencies {
	minecraft("com.mojang:minecraft:${property("minecraft_version")}")
	implementation("net.fabricmc:fabric-loader:${property("loader_version")}")
	implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")
}

apply(from = rootProject.file("gradle/common.gradle.kts"))

tasks.withType<ProcessResources>().configureEach {
	exclude("META-INF/neoforge.mods.toml", "META-INF/mods.toml")
}

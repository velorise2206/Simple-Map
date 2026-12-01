plugins {
	id("net.fabricmc.fabric-loom-remap")
}

version = "${property("mod_version")}+fabric-${sc.current.version}"
group = property("mod_group") as String
base.archivesName = "simplemap"

val debugClientEnabled =
	"true".equals(System.getProperty("simplemap.debug"), ignoreCase = true) ||
		"true".equals(System.getenv("SIMPLEMAP_DEBUG"), ignoreCase = true) ||
		project.hasProperty("simplemap.debug")

repositories {
	maven("https://maven.terraformersmc.com/releases/") { name = "TerraformersMC" }
}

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
	mappings(loom.officialMojangMappings())
	modImplementation("net.fabricmc:fabric-loader:${property("loader_version")}")
	modImplementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")
	modCompileOnly("com.terraformersmc:modmenu:${property("modmenu_version")}")
}

apply(from = rootProject.file("gradle/common.gradle.kts"))

tasks.named<ProcessResources>("processResources") {
	exclude("META-INF/neoforge.mods.toml", "META-INF/mods.toml")
	if (sc.current.parsed >= "1.21.1") {
		filesMatching("simplemap.fabric.mixins.json") {
			filter { line ->
				if (line.trim() == "\"SimpleMapChatComponentMixin\"") "    \"SimpleMapChatComponentMixin\",\n    \"SimpleMapGuiMixin\""
				else line
			}
		}
	}
	doLast {
		val fabricModJson = destinationDir.resolve("fabric.mod.json")
		if (fabricModJson.isFile) {
			var text = fabricModJson.readText(Charsets.UTF_8)
			if (!text.contains("\"modmenu\"")) {
				text = text.replace(
					"\"com.velorise.simplemap.client.SimpleMapClientMod\"\n    ]",
					"\"com.velorise.simplemap.client.SimpleMapClientMod\"\n    ],\n    \"modmenu\": [\n      \"com.velorise.simplemap.client.SimpleMapModMenuIntegration\"\n    ]"
				).replace(
					"\"com.velorise.simplemap.client.SimpleMapClientMod\"\r\n    ]",
					"\"com.velorise.simplemap.client.SimpleMapClientMod\"\r\n    ],\r\n    \"modmenu\": [\r\n      \"com.velorise.simplemap.client.SimpleMapModMenuIntegration\"\r\n    ]"
				)
				text = text.replaceFirst(
					Regex("\"fabric-api\":\\s*\"\\*\"\\s*\\}\\s*\\}\\s*$"),
					"\"fabric-api\": \"*\"\n  },\n  \"suggests\": {\n    \"modmenu\": \"*\"\n  }\n}"
				)
				fabricModJson.writeText(text, Charsets.UTF_8)
			}
		}
	}
}

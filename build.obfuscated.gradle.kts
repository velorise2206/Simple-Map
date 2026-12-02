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

val hasGameTestApi = sc.current.parsed >= "1.21.4"

if (hasGameTestApi) {
	fabricApi {
		configureTests {
			createSourceSet = true
			modId = "simplemap-test"
			enableGameTests = false
			enableClientGameTests = true
			eula = true
		}
	}
}

dependencies {
	minecraft("com.mojang:minecraft:${property("minecraft_version")}")
	mappings(loom.officialMojangMappings())
	modImplementation("net.fabricmc:fabric-loader:${property("loader_version")}")
	modImplementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")
	modCompileOnly("com.terraformersmc:modmenu:${property("modmenu_version")}")
	if (sc.current.parsed < "1.21.11") {
		compileOnly("org.jspecify:jspecify:1.0.0")
		if (hasGameTestApi) {
			"gametestCompileOnly"("org.jspecify:jspecify:1.0.0")
		}
	}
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

sourceSets.configureEach {
	java.exclude("com/velorise/simplemap/**/neoforge/**", "com/velorise/simplemap/**/forge/**")
}

tasks.withType<ProcessResources>().configureEach {
	exclude("META-INF/neoforge.mods.toml", "META-INF/mods.toml")
}

loom.runs.matching { it.name == "clientGameTest" }.configureEach {
	property("simplemap.debug", "true")
	vmArgs("-Dfabric.client.gametest.disableNetworkSynchronizer=true")
}

if (!hasGameTestApi) {
	val main = sourceSets.main.get()
	val gameshim = sourceSets.create("gameshim") {
		compileClasspath += main.compileClasspath
		runtimeClasspath += main.runtimeClasspath
	}
	val gametest = sourceSets.create("gametest") {
		compileClasspath += main.compileClasspath + main.output + gameshim.output
		runtimeClasspath += main.runtimeClasspath + main.output + gameshim.output
	}
	dependencies {
		"gameshimCompileOnly"("org.jspecify:jspecify:1.0.0")
		"gametestCompileOnly"("org.jspecify:jspecify:1.0.0")
	}
	loom {
		mods {
			register("simplemap-gameshim") { sourceSet(gameshim) }
			register("simplemap-test") { sourceSet(gametest) }
		}
		runs {
			register("clientGameTest") {
				client()
				source(gametest)
				property("simplemap.gameshim", "true")
				property("simplemap.debug", "true")
				runDir("build/run/clientGameTest")
				ideConfigGenerated(false)
			}
		}
	}
}

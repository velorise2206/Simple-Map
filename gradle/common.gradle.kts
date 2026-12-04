val targetJavaVer = (project.property("java_version") as String).toInt()
val mcVer = project.property("minecraft_version").toString()
val minLoaderVersion = project.findProperty("min_loader_version")?.toString() ?: project.property("loader_version").toString()
val packFormat = if (mcVer == "1.20.1") "15" else "34"
val neoforgeIconKey = if (mcVer in setOf("26.2", "26.3", "26.4") || mcVer.startsWith("26.4-")) "iconFile" else "logoFile"

val resourceProps = mapOf(
	"mod_id" to project.property("mod_id").toString(),
	"mod_name" to project.property("mod_name").toString(),
	"mod_version" to project.property("mod_version").toString(),
	"mod_license" to project.property("mod_license").toString(),
	"mod_authors" to project.property("mod_authors").toString(),
	"mod_description" to project.property("mod_description").toString(),
	"minecraft_version" to mcVer,
	"minecraft_version_range" to (project.findProperty("minecraft_version_range")?.toString() ?: project.property("minecraft_dep").toString()),
	"minecraft_dep" to (project.findProperty("minecraft_dep")?.toString() ?: mcVer),
	"loader_version" to project.property("loader_version").toString(),
	"min_loader_version" to minLoaderVersion,
	"loader_version_range" to (project.findProperty("loader_version_range")?.toString() ?: "[4,)"),
	"java_version" to targetJavaVer.toString(),
	"java_compatibility_level" to "JAVA_$targetJavaVer",
	"pack_format" to packFormat,
	"neoforge_icon_key" to neoforgeIconKey,
) + listOfNotNull(
	project.findProperty("neo_version_range")?.let { "neo_version_range" to it.toString() },
	project.findProperty("forge_version_range")?.let { "forge_version_range" to it.toString() },
)

tasks.named<ProcessResources>("processResources") {
	val props = resourceProps
	inputs.properties(props)
	inputs.property("mcVer", mcVer)
	if (mcVer == "1.20.1") {
		exclude("data/simplemap/recipe/**", "assets/simplemap/items/**")
	} else {
		exclude("data/simplemap/recipes/**")
		if (mcVer == "1.21.1") {
			exclude("assets/simplemap/items/**")
		}
	}
	filesMatching(listOf(
		"fabric.mod.json",
		"pack.mcmeta",
		"META-INF/neoforge.mods.toml",
		"META-INF/mods.toml",
		"simplemap.mixins.json",
		"simplemap.fabric.mixins.json",
	)) {
		expand(props)
	}
	if (mcVer == "1.21.1") {
		doLast {
			val emptyRecipe = destinationDir.resolve("data/simplemap/recipe/empty_book_map.json")
			emptyRecipe.parentFile?.mkdirs()
			emptyRecipe.writeText(
				"""
				{
				  "type": "minecraft:crafting_shapeless",
				  "ingredients": [
				    {
				      "item": "minecraft:book"
				    },
				    {
				      "item": "minecraft:compass"
				    },
				    {
				      "item": "minecraft:map"
				    }
				  ],
				  "result": {
				    "count": 1,
				    "id": "simplemap:empty_book_map"
				  }
				}
				""".trimIndent() + "\n",
				Charsets.UTF_8
			)
		}
	}
}

tasks.withType<JavaCompile>().configureEach {
	options.release.set(targetJavaVer)
	options.encoding = "UTF-8"
	options.compilerArgs.addAll(listOf("-Xmaxerrs", "5000"))
}

val javaToolchains = project.extensions.getByType(JavaToolchainService::class.java)
tasks.withType<JavaExec>().configureEach {
	javaLauncher.set(javaToolchains.launcherFor {
		languageVersion.set(JavaLanguageVersion.of(targetJavaVer))
	})
}

configure<JavaPluginExtension> {
	withSourcesJar()
	sourceCompatibility = JavaVersion.toVersion(targetJavaVer)
	targetCompatibility = JavaVersion.toVersion(targetJavaVer)
}

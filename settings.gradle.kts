pluginManagement {
	repositories {
		maven("https://maven.fabricmc.net/") { name = "Fabric" }
		maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
		mavenCentral()
		gradlePluginPortal()
	}
}

plugins {
	id("dev.kikugie.stonecutter") version "0.9.8"
	id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
	create(rootProject) {
		// Fabric (obfuscated <= 1.21.11, unobfuscated >= 26.1)
		versions("1.20.1", "1.21.1", "1.21.11").buildscript("build.obfuscated.gradle.kts")
		versions("26.1", "26.2", "26.3", "26.4").buildscript("build.unobfuscated.gradle.kts")

		// NeoForge
		version("1.21.1-neoforge", "1.21.1").buildscript("build.neoforge.gradle.kts")
		version("1.21.11-neoforge", "1.21.11").buildscript("build.neoforge.gradle.kts")
		version("26.1-neoforge", "26.1.2").buildscript("build.neoforge.gradle.kts")
		version("26.2-neoforge", "26.2").buildscript("build.neoforge.gradle.kts")
		version("26.3-neoforge", "26.3").buildscript("build.neoforge.gradle.kts")
		version("26.4-neoforge", "26.4").buildscript("build.neoforge.gradle.kts")

		// Legacy Forge (1.20.1)
		version("1.20.1-forge", "1.20.1").buildscript("build.forge.gradle.kts")

		vcsVersion = "26.3"
	}
}

rootProject.name = "simplemap"

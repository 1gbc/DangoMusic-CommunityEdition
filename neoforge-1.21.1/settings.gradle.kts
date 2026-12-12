pluginManagement {
    resolutionStrategy.eachPlugin {
        if (requested.id.id == "dev.architectury.loom") {
            useModule("dev.architectury:architectury-loom:" + requested.version)
        }
    }
    repositories {
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        maven("https://maven.architectury.dev/") { name = "Architectury" }
        maven("https://maven.minecraftforge.net/") { name = "Forge" }
        maven("https://maven.neoforged.net/releases/") { name = "NeoForge" }
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "DangoMusic-NeoForge-1.21.1"
include(":core", ":common")
project(":core").projectDir = file("../core")
project(":common").projectDir = file("../common")

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import net.fabricmc.loom.task.RemapJarTask
import net.fabricmc.loom.task.AbstractRunTask

plugins {
    id("dev.architectury.loom") version "1.13.469"
    kotlin("jvm") version "2.2.21"
    id("com.gradleup.shadow") version "9.2.2"
}

group = "dangomusicce"
base.archivesName.set("dangomusicce")
apply(from = "../gradle/modern.gradle")
kotlin.sourceSets.named("main") { kotlin.srcDir("../modern/src/mc120/kotlin") }
apply(from = "../gradle/helpers.gradle")
apply(from = "../gradle/shading.gradle")
val mcVersion = property("minecraft_version").toString()
val modVersion = version.toString()

repositories {
    mavenCentral()
    maven("https://maven.neoforged.net/releases/") { name = "NeoForge" }
}

// The 1.21.1 launcher brings its own JOrbis module. Use the same relocated
// packages as the release artifact to avoid a split com.jcraft package on JPMS.
val devMod = layout.buildDirectory.dir("dev-mod")
loom {
    runs {
        configureEach {
            environmentVariable("MOD_CLASSES", "dangomusicce%%" + devMod.get().asFile.absolutePath)
        }
        create("data") {
            data()
            runDir("run/data")
            programArgs("--mod", "dangomusicce", "--output", project.layout.buildDirectory.dir("generated/data").get().asFile.absolutePath)
        }
    }
}

kotlin.jvmToolchain(21)
tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
}

val shade = configurations.create("shade") {
    isCanBeResolved = true
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}
configurations.implementation.get().extendsFrom(shade)

dependencies {
    minecraft("com.mojang:minecraft:$mcVersion")
    mappings(loom.officialMojangMappings())
    "neoForge"("net.neoforged:neoforge:" + property("neoforge_version"))
    "shade"(project(":common"))
    "shade"(kotlin("stdlib"))
}

tasks.processResources {
    val props = mapOf(
        "version" to modVersion,
        "minecraft_range" to project.property("minecraft_range").toString(),
        "mod_id" to "dangomusicce",
        "mod_name" to "DangoMusic Community Edition",
    )
    inputs.properties(props)
    filteringCharset = "UTF-8"
    filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
}

val shaded = tasks.named<ShadowJar>("shadowJar") {
    configurations.set(listOf(shade))
    archiveClassifier.set("dev-shadow")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    addMultiReleaseAttribute.set(false)
}

tasks.named<RemapJarTask>("remapJar") {
    inputFile.set(shaded.flatMap { it.archiveFile })
    archiveVersion.set("$modVersion+$mcVersion")
    archiveClassifier.set("neoforge")
}

val prepareDevMod = tasks.register<Sync>("prepareDevMod") {
    from(shaded.flatMap { it.archiveFile }.map { zipTree(it) })
    into(devMod)
}
tasks.withType<AbstractRunTask>().configureEach {
    dependsOn(prepareDevMod)
    // Prevent a second, unrelocated copy of the mod from being discovered.
    val launchFiles = files((classpath as ConfigurableFileCollection).from.toList())
    classpath = launchFiles - sourceSets.main.get().output
}

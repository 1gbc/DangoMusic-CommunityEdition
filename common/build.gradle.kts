plugins {
    `java-library`
    kotlin("jvm")
}

// Keep this module compilable without a Minecraft, loader or graphics classpath.
layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("common"))
kotlin.jvmToolchain(providers.gradleProperty("targetJvm").orElse("8").get().toInt())
repositories { mavenCentral() }

val gson = "com.google.code.gson:gson:" + providers.gradleProperty("gsonVersion").getOrElse("2.2.4")
val log4j = "org.apache.logging.log4j:log4j-api:" + providers.gradleProperty("log4jVersion").getOrElse("2.0-beta9")

dependencies {
    api(project(":core"))
    compileOnly(gson)
    compileOnly(log4j)

    testImplementation(gson)
    testRuntimeOnly(log4j)
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.11.4")
    // Independent reference for transformations. Never part of the common runtime.
    testImplementation("org.joml:joml:1.10.5")
}

tasks.test {
    useJUnitPlatform()
    val home = layout.buildDirectory.dir("test-home").get().asFile
    systemProperty("user.home", home.absolutePath)
    environment("APPDATA", home.absolutePath)
    environment("LOCALAPPDATA", home.absolutePath)
    systemProperty("file.encoding", "UTF-8")
}

// GTNH injects its own Tags class. Common code must also run outside that loader.
val generated = layout.buildDirectory.dir("generated/sources/version")
val generateVersion = tasks.register("generateVersion") {
    val modVersion = rootProject.version.toString()
    inputs.property("version", modVersion)
    outputs.dir(generated)
    doLast {
        val file = generated.get().file("dangomusicce/BuildInfo.kt").asFile
        file.parentFile.mkdirs()
        file.writeText("package dangomusicce\n\nobject BuildInfo { const val VERSION = \"$modVersion\" }\n")
    }
}
kotlin.sourceSets.main { kotlin.srcDir(generateVersion) }

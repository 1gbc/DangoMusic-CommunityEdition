plugins {
    kotlin("jvm")
    id("com.gtnewhorizons.gtnhconvention")
}

version = "0.6.11-dev.2"
// Keep the generated Forge version tag in sync with the JAR version.
extra["modVersion"] = version.toString()

dependencies {
    "shadowCompile"(project(":common"))
}

configurations.named("shadowCompile") {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

apply(from = "gradle/opengl.gradle")
apply(from = "gradle/helpers.gradle")
apply(from = "gradle/regressions.gradle")
apply(from = "gradle/shading.gradle")

tasks.named<Jar>("sourcesJar") {
    dependsOn(":common:generateVersion")
    from("core/src/main/java", "core/src/main/kotlin", "core/src/main/resources")
    from("common/src/main/kotlin", "common/src/main/resources")
    from("opengl/src/main/shaders") { into("shaders") }
    from(layout.buildDirectory.dir("common/generated/sources/version"))
}

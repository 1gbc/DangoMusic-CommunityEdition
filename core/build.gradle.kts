plugins {
    `java-library`
    kotlin("jvm")
}

repositories {
    mavenCentral()
    maven("https://libraries.minecraft.net")
}

val targetJvm = providers.gradleProperty("targetJvm").orElse("8").get().toInt()
if (rootProject.projectDir != projectDir.parentFile) {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("core"))
}
if (providers.gradleProperty("jsonKeyNames").getOrElse("false").toBoolean()) {
    tasks.processResources { exclude("assets/dangomusicce/lang/*.lang") }
}

tasks.processResources {
    from(rootProject.file("tools/qishui-helper")) {
        include("qishui-helper.js")
        into("assets/dangomusicce/qishui-helper")
    }
}

kotlin.jvmToolchain(targetJvm)
tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }

dependencies {
    compileOnly("com.google.code.gson:gson:" + providers.gradleProperty("gsonVersion").getOrElse("2.2.4"))
    compileOnly("org.apache.logging.log4j:log4j-api:" + providers.gradleProperty("log4jVersion").getOrElse("2.0-beta9"))
    implementation("org.jcraft:jorbis:0.0.17")
    implementation("javazoom:jlayer:1.0.1")
    implementation("com.google.zxing:core:3.3.3")
}

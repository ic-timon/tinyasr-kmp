plugins {
    kotlin("jvm") version "2.5.0"
    application
}
repositories {
    maven { url = uri(providers.gradleProperty("fixtureRepo").get()); content { includeGroup("org.tinyasr.g2check") } }
    mavenCentral()
}
dependencies {
    implementation("org.tinyasr.g2check:tinyasr-kmp-jvm:0.0.1-g2-07")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
}
kotlin {
    jvmToolchain(21)
    sourceSets.main { kotlin.srcDir("app/src") }
}
application { mainClass.set("MainKt") }

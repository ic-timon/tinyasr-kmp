plugins {
    kotlin("jvm") version "2.5.0"
    application
}
repositories {
    mavenLocal()
    mavenCentral()
}
dependencies {
    implementation("org.tinyasr.g0spike:g0-bridge:0.0.1")
    runtimeOnly("org.tinyasr.g0spike:g0-desktop-runtime:0.0.1")
}
kotlin {
    jvmToolchain(21)
}
application {
    mainClass.set("MainKt")
}

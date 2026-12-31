buildscript {
    repositories { mavenCentral(); google(); gradlePluginPortal() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
apply(plugin = "org.jetbrains.kotlin.multiplatform")
repositories {
    maven { url = uri(providers.gradleProperty("fixtureRepo").get()); content { includeGroup("top.aporia.tinyasr") } }
    maven { url = uri(providers.gradleProperty("dependencyOverlay").get()); content { includeModule("org.jetbrains.kotlin","kotlin-stdlib-common") } }
    maven { url = uri(providers.gradleProperty("dependencyRepo").get()) }
    mavenCentral()
}
extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension> {
    jvm()
    macosArm64 { binaries { executable { entryPoint="main" } } }
    jvmToolchain(21)
    sourceSets.commonMain.dependencies { implementation("top.aporia.tinyasr:tinyasr-kmp:0.1.0-alpha.1") }
}
tasks.register<JavaExec>("runJvmProbe") {
    dependsOn("jvmMainClasses")
    val target=project.extensions.getByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>().targets.getByName("jvm")
    val main=target.compilations.getByName("main")
    classpath(main.output.allOutputs, configurations.getByName("jvmRuntimeClasspath"))
    mainClass.set("MainKt")
}

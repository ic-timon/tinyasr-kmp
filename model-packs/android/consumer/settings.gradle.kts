pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri(providers.gradleProperty("fixtureRepo").get())
            content { includeGroup("org.tinyasr.localpacks") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "android-model-pack-consumer"

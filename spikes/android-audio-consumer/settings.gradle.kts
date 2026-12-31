pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri(providers.gradleProperty("fixtureRepo").get())
            content { includeGroup("org.tinyasr.g8check") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "android-audio-consumer"

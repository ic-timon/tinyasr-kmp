pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        maven {
            url = uri(providers.gradleProperty("fixtureRepo").get())
            content { includeGroup("org.tinyasr.g2check") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "android-public-consumer"

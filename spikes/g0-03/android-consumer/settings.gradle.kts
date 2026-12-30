pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("fixtureRepo").get()) }
        google()
        mavenCentral()
    }
}
rootProject.name = "g0-android-consumer"

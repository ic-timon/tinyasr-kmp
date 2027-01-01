// AGP built-in Kotlin uses this explicit pinned compiler on its classpath.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.models"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.models"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    packaging { jniLibs { useLegacyPackaging = false; keepDebugSymbols += "**/libtinyasr-jni.so" } }
}
dependencies {
    implementation("org.tinyasr.localpacks:tinyasr-model-latin-android:0.0.2-local")
    if (providers.gradleProperty("latinOnly").orNull != "true")
        implementation("org.tinyasr.localpacks:tinyasr-model-mandarin-android:0.0.2-local")
    if (providers.gradleProperty("withParagraph").orNull == "true")
        implementation("org.tinyasr.localpacks:tinyasr-model-paragraph-android:0.0.2-local")
}

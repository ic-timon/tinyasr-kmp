// AGP built-in Kotlin uses this explicit pinned compiler on its classpath.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.audio"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.audio"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    packaging { jniLibs { useLegacyPackaging = false; keepDebugSymbols += "**/libtinyasr-jni.so" } }
}
dependencies {
    implementation("org.tinyasr.g8check:tinyasr-audio-android-local:0.0.1-g8-android")
    // The optional audio leaf exports public core and Flow dependencies.
}

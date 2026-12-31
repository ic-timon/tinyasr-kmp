// AGP built-in Kotlin uses this explicit pinned compiler on its classpath.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.publicsdk"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.publicsdk"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    packaging { jniLibs { useLegacyPackaging = false; keepDebugSymbols += "**/libtinyasr-jni.so" } }
}
dependencies {
    implementation("org.tinyasr.g2check:tinyasr-kmp:0.0.1-g2-05")
    // Flow API coroutines dependency is exported by the SDK itself.
}

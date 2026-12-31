plugins {
    id("com.android.application") version "9.2.1"
    // AGP built-in Kotlin, with existing pinned KGP on its plugin classpath.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
}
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
dependencies { implementation("org.tinyasr.g2check:tinyasr-kmp:0.0.1-g2-05") }

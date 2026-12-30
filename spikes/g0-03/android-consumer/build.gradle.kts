plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.consumer"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.consumer"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    packaging { jniLibs { useLegacyPackaging = false } }
}
dependencies { implementation("org.tinyasr.g0spike:g0-bridge:0.0.1") }

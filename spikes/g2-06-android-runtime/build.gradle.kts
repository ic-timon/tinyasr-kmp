plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.runtime"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.runtime"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    // Rust/Clang already stripped the production JNI payloads and fixed
    // ELF segment alignment. Keep their actual bytes for APK verification.
    packaging { jniLibs { useLegacyPackaging = false; keepDebugSymbols += "**/libtinyasr-jni.so" } }
}
dependencies { implementation("org.tinyasr.g2check:tinyasr-kmp:0.0.1-g2-05"); implementation(files(providers.gradleProperty("harnessJar").get())) }

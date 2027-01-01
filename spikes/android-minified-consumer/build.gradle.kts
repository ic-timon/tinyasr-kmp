// The ordinary consumer uses the same established pinned Android toolchain.
buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins { id("com.android.application") version "9.2.1" }
android {
    namespace = "spike.minifiedsdk"
    compileSdk = 36
    defaultConfig {
        applicationId = "spike.minifiedsdk"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            // Use the optimized default rules and the actual SDK AAR's
            // consumer rules, no app-wide keep or blanket warning suppressions.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    packaging { jniLibs { useLegacyPackaging = false; keepDebugSymbols += "**/libtinyasr-jni.so" } }
}
dependencies {
    implementation("org.tinyasr.localpacks:tinyasr-model-latin-android:0.0.2-local")
}

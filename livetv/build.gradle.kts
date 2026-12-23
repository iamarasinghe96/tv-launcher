plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.indika.livetv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.indika.livetv"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.3"
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    // Same fixed key as the launcher, so updates install over the previous version.
    signingConfigs {
        create("shared") {
            storeFile = file("../app/signing.keystore")
            storePassword = "tvlauncher"
            keyAlias = "tvlauncher"
            keyPassword = "tvlauncher"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    // Surfshark's manual connection uses WireGuard; this is WireGuard's own library.
    implementation("com.wireguard.android:tunnel:1.0.20260102")
}

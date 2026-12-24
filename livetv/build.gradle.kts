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
        versionCode = 16
        versionName = "1.15"
    }

    // Same fixed key as the launcher, so updates install over the previous version.
    signingConfigs {
        create("shared") {
            storeFile = file("../app/signing.keystore")
            storePassword = "tvlauncher"
            keyAlias = "tvlauncher"
            keyPassword = "tvlauncher"
            // Amazon asks for both kinds of signature on a Fire TV.
            enableV1Signing = true
            enableV2Signing = true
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


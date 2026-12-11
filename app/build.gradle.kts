plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "bg.callguard"
    compileSdk = 35

    defaultConfig {
        applicationId = "bg.callguard"
        minSdk = 29
        targetSdk = 35
        versionCode = 7
        versionName = "1.6"
    }

    signingConfigs {
        getByName("debug") {
            // The release workflow points this at the key that signed 1.0 and later (the owner's
            // debug key), so its APKs install as updates. Locally ~/.android/debug.keystore is used.
            System.getenv("CALLGUARD_KEYSTORE")?.let { storeFile = file(it) }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

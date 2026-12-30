// Writes invented data into Health Connect on the emulator. Never released.
plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.meldgrove.health.samples"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.meldgrove.health.samples"
        minSdk = 36
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

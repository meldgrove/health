plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release workflow passes the version of the new tag, e.g. 1.2.3 or 1.2.3-rc.1.
// Other builds use a fixed one.
val appVersion = providers.gradleProperty("appVersion").getOrElse("0.1.0")

/** Grows with every release; a release candidate comes before its final version. */
fun versionCodeOf(version: String): Int {
    val match = requireNotNull(Regex("""(\d+)\.(\d+)\.(\d+)(?:-rc\.(\d+))?""").matchEntire(version)) {
        "Not a version: $version"
    }
    val (major, minor, patch, candidate) = match.destructured
    val parts = listOf(minor, patch, candidate.ifEmpty { "99" }).map(String::toInt)
    require(parts.all { it < 100 } && candidate != "99") { "Version part above its limit: $version" }
    return parts.fold(major.toInt()) { code, part -> code * 100 + part }
}

android {
    namespace = "io.github.meldgrove.health"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.meldgrove.health"
        minSdk = 36
        targetSdk = 37
        versionCode = versionCodeOf(appVersion)
        versionName = appVersion
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Unsigned: the release workflow signs it, so the key never reaches Gradle.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Leaves out the encrypted dependency list for Google Play, which nobody
    // else can read.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions.unitTests.isIncludeAndroidResources = true

    lint {
        warningsAsErrors = true
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

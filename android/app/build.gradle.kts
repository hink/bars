plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "xyz.hink.bars"
    compileSdk = 37

    defaultConfig {
        applicationId = "xyz.hink.bars"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.9.0"
        // Phones are 64-bit ARM. The Rust core (crates/bars-android) is
        // built into src/main/jniLibs by scripts/build-android.sh.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        // AGP's default location follows XDG_CONFIG_HOME; keep one key so
        // a new build can update the installed app.
        getByName("debug") {
            storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}

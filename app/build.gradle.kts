// Copyright (c) 2026 Evilenor. All rights reserved. See LICENSE.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing: reads env vars (set by GitHub Actions) and falls back to the debug key locally.
val ksPath: String? = System.getenv("QR_KEYSTORE_PATH")
val hasReleaseKey = !ksPath.isNullOrBlank() && file(ksPath).exists()

android {
    namespace = "com.evilenor.qr"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.evilenor.qr"
        minSdk = 21
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("qr") {
                storeFile = file(ksPath!!)
                storePassword = System.getenv("QR_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("QR_KEY_ALIAS")
                keyPassword = System.getenv("QR_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("qr")
            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-Xno-param-assertions",
            "-Xno-call-assertions",
            "-Xno-receiver-assertions"
        )
    }

    lint {
        checkReleaseBuilds = true
        abortOnError = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/**", "kotlin/**", "DebugProbesKt.bin")
        }
    }
}

// One small, single-purpose dependency only: ZXing core (QR decode/encode).
// No ML Kit, no CameraX, no Play Services, no Compose, no other libraries.
// ZXing core is pure Java, no native code, and R8 shrinks it to the QR classes used.
dependencies {
    implementation("com.google.zxing:core:3.5.3")
    // JVM unit tests only (payload parsing). Not packaged into the APK.
    testImplementation("junit:junit:4.13.2")
}

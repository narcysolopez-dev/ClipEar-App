plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.clipear.plus"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.clipear.plus"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
    }

    // Firma fija: GitHub Secrets (CI) -> variables de entorno; si no existen,
    // se usa keystore/clipear-fallback.jks (firma estable, ver README).
    signingConfigs {
        create("release") {
            val envPath = System.getenv("KEYSTORE_PATH")
            if (!envPath.isNullOrBlank() && file(envPath).exists()) {
                storeFile = file(envPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            } else {
                storeFile = rootProject.file("keystore/clipear-fallback.jks")
                storePassword = "clipear-fallback"
                keyAlias = "clipear"
                keyPassword = "clipear-fallback"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/**",
                "/kotlin/**",
                "/DebugProbesKt.bin",
                "**.kotlin_builtins",
                "**.kotlin_module",
                "**.version"
            )
        }
    }

    lint {
        abortOnError = false
    }
}

// Sin dependencias externas (solo la stdlib de Kotlin, que R8 reduce al mínimo).

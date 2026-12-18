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
        versionCode = 21
        versionName = "3.0"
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

    testOptions.unitTests.all { it.testLogging.showStandardStreams = true }

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mojtaba.mojigifcolorizer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mojtaba.mojigifcolorizer"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.5.2"
        ndk { abiFilters += setOf("arm64-v8a") }
    }

    // Keep both legacy JAR/v1 and modern APK/v2 signatures.
    // This maximizes compatibility with Android package installers.
    signingConfigs {
        getByName("debug") {
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.github.bumptech.glide:gifdecoder:4.16.0")
    implementation("com.squareup:gifencoder:0.10.1")
    implementation("com.github.penfeizhou.android.animation:awebp:3.0.5")
    testImplementation("junit:junit:4.13.2")
}

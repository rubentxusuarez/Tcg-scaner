plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.tcgscanner.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tcgscanner.app"
        minSdk = 26
        targetSdk = 35
        // En GitHub Actions el número de versión es el número de compilación
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "3.2 (build $build)"
        buildConfigField("String", "UPDATE_REPO", "\"rubentxusuarez/Tcg-scaner\"")
        // Solo procesadores de móvil (64 y 32 bits): sin x86, que solo usan emuladores. El APK pesa menos.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Firma fija: la clave va cifrada en el repo y la contraseña es un secreto de GitHub.
    // Sin contraseña (en local) se firma con la clave de depuración.
    val signingPassword = System.getenv("SIGNING_PASSWORD")
    signingConfigs {
        create("fixed") {
            storeFile = file("release.jks")
            storePassword = signingPassword
            keyAlias = "tcgscanner"
            keyPassword = signingPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (!signingPassword.isNullOrBlank()) signingConfigs.getByName("fixed")
            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // OCR en el dispositivo (modelo incluido en el APK, funciona sin Google Play)
    implementation("com.google.mlkit:text-recognition:16.0.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.google.zxing:core:3.5.3")   // código QR para compartir la app
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

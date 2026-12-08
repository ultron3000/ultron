plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "store.cloudtv.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "store.cloudtv.android"
        minSdk = 23
        targetSdk = 36
        // Native collection navigation uses page-backed lists from cloudtv-app-catalogue.json.
        versionCode = 84
        versionName = "3.2.14"
        buildConfigField("boolean", "PLAY_STORE", "false")
        // Keep the Android app player isolated from the website catalogue/player UI.
        // Build 64 uses a version-specific download URL to prevent stale APK caching.
    }

    buildTypes {
        debug { /* Match the registered Firebase Android application ID. */ }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Separate Google Play distribution build. The existing debug/APK build remains unchanged.
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "PLAY_STORE", "true")
        }
    }

    // Keep the direct APK at version 84 while the Play Store AAB advances to 85.
    androidComponents {
        onVariants(selector().withBuildType("play")) { variant ->
            variant.outputs.forEach { output ->
                output.versionCode.set(85)
                output.versionName.set("3.2.15")
            }
        }
    }

    val stableKeystore = rootProject.file("cloudtv-signing.keystore")
    if (stableKeystore.exists()) {
        signingConfigs {
            create("cloudtvStable") {
                storeFile = stableKeystore
                storePassword = System.getenv("CLOUDTV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CLOUDTV_KEY_ALIAS")
                keyPassword = System.getenv("CLOUDTV_KEY_PASSWORD")
            }
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("cloudtvStable")
        buildTypes.getByName("play").signingConfig = signingConfigs.getByName("cloudtvStable")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:34.19.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-analytics")
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// Firebase config is added after the dedicated Cloud TV Firebase project is registered.
// Keeping this conditional lets the existing APK workflow continue to build before setup.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

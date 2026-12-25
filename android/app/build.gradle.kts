plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
    id("com.google.firebase.firebase-perf")
}

// Apply the higher Android requirement only when Gradle is building the Play Store variant.
// The existing direct APK workflow continues to build with minSdk 23.
val isPlayStoreBuild = gradle.startParameter.taskNames.any {
    it.contains("bundlePlay", ignoreCase = true) || it.contains("compilePlay", ignoreCase = true)
}

android {
    namespace = "store.cloudtv.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "store.cloudtv.android"
        minSdk = if (isPlayStoreBuild) 24 else 23
        targetSdk = 36
        // Native collection navigation uses page-backed lists from cloudtv-app-catalogue.json.
        versionCode = 101
        versionName = "3.2.31"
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
            applicationIdSuffix = ".play"
            buildConfigField("boolean", "PLAY_STORE", "true")
        }
    }

    // Keep the direct APK at version 84 while the Play Store AAB advances independently.
    androidComponents {
        onVariants(selector().withBuildType("play")) { variant ->
            variant.outputs.forEach { output ->
                output.versionCode.set(101)
                output.versionName.set("3.2.31")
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
        // The permanent upload key belongs ONLY to the Play Store build.
        // Never change the existing direct-APK/debug signing identity.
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
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.google.firebase:firebase-perf")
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

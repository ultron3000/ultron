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
        versionCode = 12
        versionName = "2.6.2"
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

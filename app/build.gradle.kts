import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.danielthemaniel.tapdroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.danielthemaniel.tapdroid"
        minSdk = 30
        targetSdk = 35
        versionCode = 23
        versionName = "0.10.1"
        ndk { abiFilters += listOf("arm64-v8a") }
        // GitHub "owner/repo" whose releases the in-app updater checks
        buildConfigField("String", "UPDATE_REPO", "\"Dan1elTheMan1el/TapDroid\"")
    }

    // Release signing: env vars (CI) or keystore.properties (local). Without a key, release builds use the debug key.
    val keyProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    fun signingValue(env: String, prop: String): String? = System.getenv(env) ?: keyProps.getProperty(prop)
    val keystorePath = signingValue("TAPDROID_KEYSTORE", "storeFile")
    val hasReleaseKey = keystorePath != null && rootProject.file(keystorePath).exists()

    signingConfigs {
        if (hasReleaseKey) create("release") {
            storeFile = rootProject.file(keystorePath!!)
            storePassword = signingValue("TAPDROID_KEYSTORE_PASSWORD", "storePassword")
            keyAlias = signingValue("TAPDROID_KEY_ALIAS", "keyAlias") ?: "tapdroid"
            keyPassword = signingValue("TAPDROID_KEY_PASSWORD", "keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")

    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    implementation("org.opencv:opencv:4.10.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}

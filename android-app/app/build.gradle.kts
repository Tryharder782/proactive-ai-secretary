plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val deviceProperties = java.util.Properties().apply {
    val source = rootProject.file("local.properties")
    if (source.exists()) source.inputStream().use { load(it) }
}
val deviceApiToken = deviceProperties.getProperty("DEVICE_API_TOKEN", "")
require(deviceApiToken.matches(Regex("[A-Za-z0-9_-]*"))) { "DEVICE_API_TOKEN must be URL-safe" }

android {
    namespace = "ai.lifemanager.escalator"
    compileSdk = 37

    defaultConfig {
        applicationId = "ai.lifemanager.escalator"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "2026.11.1"
        buildConfigField("String", "DEVICE_API_TOKEN", "\"$deviceApiToken\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.appfunctions:appfunctions:1.0.0-alpha01")
}

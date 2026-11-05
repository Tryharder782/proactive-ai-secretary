import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val deviceProperties = Properties().apply {
    val source = rootProject.file("local.properties")
    if (source.exists()) source.inputStream().use { load(it) }
}
val deviceApiToken = deviceProperties.getProperty("DEVICE_API_TOKEN", "")
require(deviceApiToken.matches(Regex("[A-Za-z0-9_-]*"))) { "DEVICE_API_TOKEN must be URL-safe" }

android {
    namespace = "ai.lifemanager.escalator"
    compileSdk = 37
    buildToolsVersion = libs.versions.android.build.tools.get()

    defaultConfig {
        applicationId = "ai.lifemanager.escalator"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "2026.11.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.appfunctions)
    implementation(libs.appfunctions.service)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
}

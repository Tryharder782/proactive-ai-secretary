import java.net.URI
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val devicePropertiesOverride = providers.gradleProperty("devicePropertiesFile").orNull?.trim().orEmpty()
val deviceProperties = Properties().apply {
    val source = if (devicePropertiesOverride.isNotEmpty()) {
        rootProject.file(devicePropertiesOverride).also {
            require(it.exists()) { "devicePropertiesFile not found: ${it.absolutePath}" }
        }
    } else {
        rootProject.file("local.properties")
    }
    if (source.exists()) source.inputStream().use { load(it) }
}
val universalOta = providers.gradleProperty("universalOta").orNull?.equals("true", ignoreCase = true) == true
val deviceApiToken = if (universalOta) "" else deviceProperties.getProperty("DEVICE_API_TOKEN", "")
require(deviceApiToken.matches(Regex("[A-Za-z0-9_-]*"))) { "DEVICE_API_TOKEN must be URL-safe" }

val sourceRevision = providers.exec {
    workingDir(rootProject.projectDir.parentFile)
    commandLine("git", "rev-parse", "HEAD")
}.standardOutput.asText.get().trim()
require(sourceRevision.matches(Regex("[0-9a-f]{40}"))) { "Build from a Git checkout with a known revision" }
val sourceDirty = providers.exec {
    workingDir(rootProject.projectDir.parentFile)
    commandLine("git", "status", "--porcelain", "--untracked-files=normal")
}.standardOutput.asText.get().isNotBlank()

fun endpoint(key: String, value: String, schemes: Set<String>): String {
    val normalized = value.trim().trimEnd('/')
    val uri = runCatching { URI(normalized) }.getOrNull()
    require(uri != null && uri.scheme?.lowercase() in schemes && !uri.host.isNullOrBlank() &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.port == -1 || uri.port in 1..65535)) {
        "$key must be an absolute ${schemes.sorted().joinToString("/")} base URL without credentials, query or fragment"
    }
    return normalized
}

fun websocketBase(httpBase: String): String =
    (if (URI(httpBase).scheme.equals("https", ignoreCase = true)) "wss:" else "ws:") + httpBase.substringAfter(':')

fun javaString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val debugBaseUrl = endpoint(
    "DEBUG_BACKEND_BASE_URL", deviceProperties.getProperty("DEBUG_BACKEND_BASE_URL", "http://10.0.2.2:8000"),
    setOf("http", "https")
)
val debugWsUrl = endpoint(
    "DEBUG_BACKEND_WS_URL", deviceProperties.getProperty("DEBUG_BACKEND_WS_URL", websocketBase(debugBaseUrl)),
    setOf("ws", "wss")
)
val releaseBaseUrl = deviceProperties.getProperty("RELEASE_BACKEND_BASE_URL", "").trim().let {
    if (it.isEmpty()) "" else endpoint("RELEASE_BACKEND_BASE_URL", it, setOf("https"))
}
val releaseWsUrl = deviceProperties.getProperty(
    "RELEASE_BACKEND_WS_URL", if (releaseBaseUrl.isEmpty()) "" else websocketBase(releaseBaseUrl)
).trim().let { if (it.isEmpty()) "" else endpoint("RELEASE_BACKEND_WS_URL", it, setOf("wss")) }
val pcBaseUrl = deviceProperties.getProperty("PC_BACKEND_BASE_URL", "").trim().let {
    if (it.isEmpty()) "" else endpoint("PC_BACKEND_BASE_URL", it, setOf("http", "https"))
}

abstract class GenerateDebugNetworkConfig : DefaultTask() {
    @get:Input abstract val cleartextHosts: ListProperty<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val domains = cleartextHosts.get().joinToString("\n") { host ->
            val escaped = host.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            "        <domain includeSubdomains=\"false\">$escaped</domain>"
        }
        val domainConfig = if (domains.isEmpty()) "" else
            "    <domain-config cleartextTrafficPermitted=\"true\">\n$domains\n    </domain-config>\n"
        val xml = outputDirectory.file("xml/network_security_config.xml").get().asFile
        xml.parentFile.mkdirs()
        xml.writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<network-security-config>\n" +
                "    <base-config cleartextTrafficPermitted=\"false\" />\n$domainConfig</network-security-config>\n"
        )
    }
}

val debugNetworkConfig = tasks.register<GenerateDebugNetworkConfig>("generateDebugNetworkSecurityConfig") {
    cleartextHosts.set(listOfNotNull(debugBaseUrl, debugWsUrl, pcBaseUrl.takeIf { it.isNotEmpty() }).map(::URI)
        .filter { it.scheme.lowercase() in setOf("http", "ws") }
        .map { it.host.removeSurrounding("[", "]").lowercase() }.distinct().sorted())
    outputDirectory.set(layout.buildDirectory.dir("generated/debugNetworkSecurity/res"))
}
androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    variant.sources.res?.addGeneratedSourceDirectory(debugNetworkConfig, GenerateDebugNetworkConfig::outputDirectory)
}

val validateReleaseBackendConfig = tasks.register("validateReleaseBackendConfig") {
    doLast {
        require(releaseBaseUrl.isNotEmpty() && releaseWsUrl.isNotEmpty()) {
            "Configure RELEASE_BACKEND_BASE_URL (HTTPS) in local.properties before building release"
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(validateReleaseBackendConfig) }

android {
    namespace = "ai.lifemanager.escalator"
    compileSdk = 37
    buildToolsVersion = libs.versions.android.build.tools.get()

    defaultConfig {
        applicationId = "ai.lifemanager.escalator"
        minSdk = 34
        targetSdk = 37
        versionCode = 7
        versionName = "2026.11.7"
        testInstrumentationRunner = "ai.lifemanager.escalator.IsolatedAndroidTestRunner"
        buildConfigField("String", "DEVICE_API_TOKEN", "\"$deviceApiToken\"")
        buildConfigField("String", "PC_BACKEND_BASE_URL", javaString(pcBaseUrl))
        buildConfigField("String", "SOURCE_REVISION", javaString(sourceRevision))
        buildConfigField("boolean", "SOURCE_DIRTY", sourceDirty.toString())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        debug {
            buildConfigField("String", "BACKEND_BASE_URL", javaString(debugBaseUrl))
            buildConfigField("String", "BACKEND_WS_URL", javaString(debugWsUrl))
        }
        release {
            buildConfigField("String", "BACKEND_BASE_URL", javaString(releaseBaseUrl))
            buildConfigField("String", "BACKEND_WS_URL", javaString(releaseWsUrl))
        }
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
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.savedstate)
    implementation(libs.datastore)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.appfunctions)
    ksp(libs.appfunctions.compiler)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
}

package ai.lifemanager.escalator.config

import ai.lifemanager.escalator.BuildConfig

/** Variant-specific connection settings; device credentials are never put into URLs. */
object AppConfig {
    val backendBaseUrl: String = BuildConfig.BACKEND_BASE_URL
    val backendWsUrl: String = BuildConfig.BACKEND_WS_URL
    val deviceApiToken: String = BuildConfig.DEVICE_API_TOKEN
}

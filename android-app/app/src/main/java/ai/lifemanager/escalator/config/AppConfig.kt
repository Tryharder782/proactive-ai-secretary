package ai.lifemanager.escalator.config

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.net.AdaptiveBackendRouter
import android.content.Context

/** Variant-specific connection settings; device credentials are persisted per-install to survive tokenless OTA updates. */
object AppConfig {
    private const val PREFS_NAME = "device_auth_v1"
    private const val KEY_DEVICE_API_TOKEN = "device_api_token"

    val backendBaseUrl: String = BuildConfig.BACKEND_BASE_URL
    val backendWsUrl: String = BuildConfig.BACKEND_WS_URL
    val pcBackendBaseUrl: String = BuildConfig.PC_BACKEND_BASE_URL

    @Volatile
    private var cachedToken: String? = null

    fun init(context: Context): Boolean {
        AdaptiveBackendRouter.init(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_DEVICE_API_TOKEN, null)
        val resolved = DeviceTokenPolicy.resolveToken(savedToken = saved, bakedToken = BuildConfig.DEVICE_API_TOKEN)
        val changed = DeviceTokenPolicy.didTokenChange(savedToken = saved, resolvedToken = resolved)
        if (resolved.isNotEmpty() && resolved != saved) {
            prefs.edit().putString(KEY_DEVICE_API_TOKEN, resolved).apply()
        }
        cachedToken = resolved
        return changed
    }

    val deviceApiToken: String
        get() = cachedToken ?: BuildConfig.DEVICE_API_TOKEN
}

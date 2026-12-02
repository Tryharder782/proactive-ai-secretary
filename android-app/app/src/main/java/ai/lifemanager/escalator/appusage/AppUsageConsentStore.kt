package ai.lifemanager.escalator.appusage

import android.content.Context

class AppUsageConsentStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isConsentEnabled(): Boolean = prefs.getBoolean(KEY_CONSENT_ENABLED, false)

    fun hasExplicitPreference(): Boolean = prefs.contains(KEY_CONSENT_ENABLED)

    fun collectionFloorMs(): Long = prefs.getLong(KEY_COLLECTION_FLOOR_MS, 0L)

    fun lastSyncedAtMs(): Long = prefs.getLong(KEY_LAST_SYNCED_AT_MS, 0L)

    fun setConsentEnabled(enabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putBoolean(KEY_CONSENT_ENABLED, enabled).apply()
    }

    fun ensureConsentIfOsGranted(osPermissionGranted: Boolean): Boolean {
        if (!AppUsageSyncPolicy.shouldAutoEnableConsent(osPermissionGranted, hasExplicitPreference())) {
            return false
        }
        setConsentEnabled(true)
        return true
    }

    fun markSynced(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT_MS, nowMs).apply()
    }

    fun markErasedAndDisable(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putBoolean(KEY_CONSENT_ENABLED, false)
            .putLong(KEY_COLLECTION_FLOOR_MS, nowMs)
            .putLong(KEY_LAST_SYNCED_AT_MS, 0L)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "app_usage_privacy"
        const val KEY_CONSENT_ENABLED = "consent_enabled"
        const val KEY_COLLECTION_FLOOR_MS = "collection_floor_ms"
        const val KEY_LAST_SYNCED_AT_MS = "last_synced_at_ms"
    }
}

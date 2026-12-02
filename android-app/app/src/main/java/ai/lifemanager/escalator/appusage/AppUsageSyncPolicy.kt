package ai.lifemanager.escalator.appusage

object AppUsageSyncPolicy {
    const val INITIAL_BACKFILL_WINDOW_MS = 7L * 24L * 3_600_000L
    const val RESYNC_OVERLAP_MS = 2L * 3_600_000L

    fun shouldAutoEnableConsent(
        osPermissionGranted: Boolean,
        hasExplicitPreference: Boolean
    ): Boolean = osPermissionGranted && !hasExplicitPreference

    fun computeSyncWindowStartMs(
        nowMs: Long,
        collectionFloorMs: Long,
        lastSyncedAtMs: Long
    ): Long = when {
        lastSyncedAtMs > 0L -> maxOf(collectionFloorMs, (lastSyncedAtMs - RESYNC_OVERLAP_MS).coerceAtLeast(0L))
        collectionFloorMs > 0L -> collectionFloorMs
        else -> (nowMs - INITIAL_BACKFILL_WINDOW_MS).coerceAtLeast(0L)
    }

    fun shouldAdvanceLastSynced(
        bucketsCollected: Int,
        previousLastSyncedAtMs: Long
    ): Boolean = bucketsCollected > 0 || previousLastSyncedAtMs > 0L
}

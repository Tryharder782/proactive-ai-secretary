package ai.lifemanager.escalator.appusage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUsageSyncPolicyTest {
    @Test
    fun autoEnablesConsentOnlyWhenOsGrantedAndNoExplicitPreferenceExists() {
        assertTrue(AppUsageSyncPolicy.shouldAutoEnableConsent(osPermissionGranted = true, hasExplicitPreference = false))
        assertFalse(AppUsageSyncPolicy.shouldAutoEnableConsent(osPermissionGranted = true, hasExplicitPreference = true))
        assertFalse(AppUsageSyncPolicy.shouldAutoEnableConsent(osPermissionGranted = false, hasExplicitPreference = false))
        assertFalse(AppUsageSyncPolicy.shouldAutoEnableConsent(osPermissionGranted = false, hasExplicitPreference = true))
    }

    @Test
    fun computeSyncWindowBackfillsSevenDaysUnlessFloorOrLastSyncExists() {
        val nowMs = 1_700_000_000_000L
        assertEquals(
            nowMs - AppUsageSyncPolicy.INITIAL_BACKFILL_WINDOW_MS,
            AppUsageSyncPolicy.computeSyncWindowStartMs(nowMs = nowMs, collectionFloorMs = 0L, lastSyncedAtMs = 0L)
        )

        val floorMs = nowMs - 30 * 60_000L
        assertEquals(
            floorMs,
            AppUsageSyncPolicy.computeSyncWindowStartMs(nowMs = nowMs, collectionFloorMs = floorMs, lastSyncedAtMs = 0L)
        )

        val recentSyncMs = nowMs - 15 * 60_000L
        assertEquals(
            floorMs,
            AppUsageSyncPolicy.computeSyncWindowStartMs(nowMs = nowMs, collectionFloorMs = floorMs, lastSyncedAtMs = recentSyncMs)
        )

        val olderFloorMs = nowMs - 48 * 3_600_000L
        assertEquals(
            recentSyncMs - AppUsageSyncPolicy.RESYNC_OVERLAP_MS,
            AppUsageSyncPolicy.computeSyncWindowStartMs(nowMs = nowMs, collectionFloorMs = olderFloorMs, lastSyncedAtMs = recentSyncMs)
        )
    }

    @Test
    fun lastSyncedAdvancesOnlyWhenBucketsCollectedOrIncrementalSync() {
        assertFalse(AppUsageSyncPolicy.shouldAdvanceLastSynced(bucketsCollected = 0, previousLastSyncedAtMs = 0L))
        assertTrue(AppUsageSyncPolicy.shouldAdvanceLastSynced(bucketsCollected = 3, previousLastSyncedAtMs = 0L))
        assertTrue(AppUsageSyncPolicy.shouldAdvanceLastSynced(bucketsCollected = 0, previousLastSyncedAtMs = 1_700_000_000_000L))
    }
}

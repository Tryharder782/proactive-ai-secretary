package ai.lifemanager.escalator.appusage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AppUsageAggregatorTest {
    @Test
    fun aggregateSplitsAcrossHoursCapsStaleAndSkipsLaunchers() {
        val hourStart = Instant.parse("2026-11-29T05:00:00Z").toEpochMilli()
        val events = listOf(
            // System launcher should be ignored cleanly
            RawAppSessionEvent("com.miui.home", hourStart + 10_000L, AppUsageEventKind.MOVE_TO_FOREGROUND),
            // YouTube: 05:50:00 -> 06:10:00 (splits 10m into 05:00 bucket + 10m into 06:00 bucket)
            RawAppSessionEvent(
                "com.google.android.youtube",
                hourStart + 50 * 60_000L,
                AppUsageEventKind.MOVE_TO_FOREGROUND
            ),
            RawAppSessionEvent(
                "com.google.android.youtube",
                hourStart + 70 * 60_000L,
                AppUsageEventKind.SCREEN_NON_INTERACTIVE
            ),
            // Telegram: brief 500ms glitch should be dropped from foreground duration
            RawAppSessionEvent(
                "org.telegram.messenger",
                hourStart + 71 * 60_000L,
                AppUsageEventKind.MOVE_TO_FOREGROUND
            ),
            RawAppSessionEvent(
                "org.telegram.messenger",
                hourStart + 71 * 60_000L + 500L,
                AppUsageEventKind.MOVE_TO_BACKGROUND
            )
        )

        val buckets = AppUsageAggregator.aggregateHourlyBuckets(
            events = events,
            sinceMs = hourStart,
            untilMs = hourStart + 80 * 60_000L,
            metadataProvider = { pkg ->
                AppMetadata(label = pkg, category = AppUsageAggregator.resolveCategory(pkg))
            }
        )

        assertEquals(3, buckets.size)
        val ytHour5 = buckets[0]
        assertEquals("2026-11-29T05:00:00Z", ytHour5.bucketStartUtc)
        assertEquals(600_000, ytHour5.foregroundMs)
        assertEquals(1, ytHour5.launchCount)
        assertEquals("video", ytHour5.category)

        val ytHour6 = buckets[1]
        assertEquals("2026-11-29T06:00:00Z", ytHour6.bucketStartUtc)
        assertEquals(600_000, ytHour6.foregroundMs)
        assertEquals(0, ytHour6.launchCount)

        val tg = buckets[2]
        assertEquals(0, tg.foregroundMs)
        assertEquals(1, tg.launchCount)
        assertEquals("social", tg.category)
    }

    @Test
    fun aggregateSkipsMiuiAndPocoLaunchersAndRespectsClampStartMs() {
        val hourStart = Instant.parse("2026-11-30T02:00:00Z").toEpochMilli()
        val clampStart = hourStart + 10 * 60_000L
        val events = listOf(
            // Global Xiaomi/POCO launchers must be excluded cleanly
            RawAppSessionEvent("com.mi.android.globallauncher", hourStart + 1 * 60_000L, AppUsageEventKind.MOVE_TO_FOREGROUND),
            RawAppSessionEvent("com.mi.android.globallauncher", hourStart + 2 * 60_000L, AppUsageEventKind.MOVE_TO_BACKGROUND),
            RawAppSessionEvent("com.poco.launcher", hourStart + 2 * 60_000L, AppUsageEventKind.MOVE_TO_FOREGROUND),
            RawAppSessionEvent("com.poco.launcher", hourStart + 3 * 60_000L, AppUsageEventKind.MOVE_TO_BACKGROUND),
            // YouTube opened 5m before clampStart, stays open until 20m after hourStart -> 10m within clamp window, 0 launches counted in window
            RawAppSessionEvent("com.google.android.youtube", hourStart + 5 * 60_000L, AppUsageEventKind.MOVE_TO_FOREGROUND),
            RawAppSessionEvent("com.google.android.youtube", hourStart + 20 * 60_000L, AppUsageEventKind.MOVE_TO_BACKGROUND)
        )

        val buckets = AppUsageAggregator.aggregateHourlyBuckets(
            events = events,
            sinceMs = hourStart,
            untilMs = hourStart + 30 * 60_000L,
            clampStartMs = clampStart,
            metadataProvider = { pkg ->
                AppMetadata(label = pkg, category = AppUsageAggregator.resolveCategory(pkg))
            }
        )

        assertEquals(1, buckets.size)
        val yt = buckets.single()
        assertEquals("com.google.android.youtube", yt.packageName)
        assertEquals(600_000, yt.foregroundMs)
        assertEquals(0, yt.launchCount)
    }

    @Test
    fun durationFormatterAndCategoryHeuristicsProduceExpectedRussianStrings() {
        assertEquals("0 мин", AppUsageFormatter.formatDurationRu(0L))
        assertEquals("< 1 мин", AppUsageFormatter.formatDurationRu(25_000L))
        assertEquals("42 мин", AppUsageFormatter.formatDurationRu(42 * 60_000L))
        assertEquals("2 ч 15 мин", AppUsageFormatter.formatDurationRu(135 * 60_000L))
        assertTrue(AppUsageFormatter.formatPeakHour(2).startsWith("02:00"))
        assertEquals("browser", AppUsageAggregator.resolveCategory("com.android.chrome"))
    }
}

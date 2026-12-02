package ai.lifemanager.escalator.analytics

import ai.lifemanager.escalator.net.dto.UsageTimeBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class UsageAnalyticsFormatterTest {
    @Test
    fun formatsUsdAndUnknownCompletenessWithoutInventingZero() {
        assertEquals("н/д", UsageAnalyticsFormatter.formatUsd(null, "unknown"))
        assertEquals("$0.0042", UsageAnalyticsFormatter.formatUsd(0.0042, "complete"))
        assertEquals("~$1.235", UsageAnalyticsFormatter.formatUsd(1.2349, "partial"))
        assertEquals("$12.35", UsageAnalyticsFormatter.formatUsd(12.346, "complete"))
        assertEquals("Частично (без тарифа: 3)", UsageAnalyticsFormatter.formatCompletenessBadge("partial", 3))
        assertEquals("Стоимость не определена (2)", UsageAnalyticsFormatter.formatCompletenessBadge("unknown", 2))
    }

    @Test
    fun formatsTokensLatencyPercentAndChartSeries() {
        assertEquals("н/д", UsageAnalyticsFormatter.formatCompactInt(null))
        assertEquals("950", UsageAnalyticsFormatter.formatCompactInt(950L))
        assertEquals("12.5K", UsageAnalyticsFormatter.formatCompactInt(12500L))
        assertEquals("1.50M", UsageAnalyticsFormatter.formatCompactInt(1_500_000L))
        assertEquals("840 мс", UsageAnalyticsFormatter.formatLatencyMs(840))
        assertEquals("1.45 с", UsageAnalyticsFormatter.formatLatencyMs(1450))
        assertEquals("50.0%", UsageAnalyticsFormatter.formatPercent(50.0))

        val buckets = listOf(
            UsageTimeBucket(
                bucketStartIso = "2026-11-28T10:00+09:00",
                label = "10:00",
                requests = 4,
                errors = 1,
                latencyP95Ms = 2100,
                inputTokens = 1000L,
                cachedTokens = 500L,
                outputTokens = 100L,
                cacheHitRatioPct = 50.0,
                estimatedCostUsd = 0.0021,
                costCompleteness = "complete"
            ),
            UsageTimeBucket(
                bucketStartIso = "2026-11-28T11:00+09:00",
                label = "11:00",
                requests = 0,
                errors = 0
            )
        )
        assertEquals(listOf(4.0, 0.0), UsageAnalyticsFormatter.extractChartSeries(buckets, UsageChartMetric.REQUESTS))
        assertEquals(listOf(25.0, 0.0), UsageAnalyticsFormatter.extractChartSeries(buckets, UsageChartMetric.ERROR_RATE))
        val costSeries = UsageAnalyticsFormatter.extractChartSeries(buckets, UsageChartMetric.COST_USD)
        assertEquals(0.0021, costSeries[0]!!, 1e-6)
        assertNull(costSeries[1])
    }

    @Test
    fun customRangeOrdersDatesAndFormatsInOwnerTimezone() {
        val tz = ZoneId.of("Asia/Tokyo")
        val day1 = 1795824000000L // 2026-11-28T09:00 JST / 00:00Z
        val day2 = 1796083200000L // 2026-12-01T09:00 JST / 00:00Z
        val (s, e) = UsageAnalyticsFormatter.buildCustomRangeIso(day2, day1, tz)
        assertEquals("2026-11-28", s)
        assertEquals("2026-12-01", e)
    }
}

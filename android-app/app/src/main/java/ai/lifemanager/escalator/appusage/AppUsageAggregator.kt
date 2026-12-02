package ai.lifemanager.escalator.appusage

import ai.lifemanager.escalator.net.dto.AppUsageBucketInput
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class AppUsageRangeOption(val apiValue: String, val labelRu: String) {
    TODAY("today", "Сегодня"),
    H24("24h", "24ч"),
    D7("7d", "7д"),
    D30("30d", "30д"),
    CUSTOM("custom", "Период")
}

enum class AppUsageEventKind {
    MOVE_TO_FOREGROUND,
    MOVE_TO_BACKGROUND,
    SCREEN_NON_INTERACTIVE
}

data class RawAppSessionEvent(
    val packageName: String,
    val timestampMs: Long,
    val kind: AppUsageEventKind
)

data class AppMetadata(
    val label: String,
    val category: String
)

object AppUsageAggregator {
    private const val HOUR_MS = 3_600_000L
    private const val MIN_MEANINGFUL_SEGMENT_MS = 1_000L
    private const val MAX_OPEN_SESSION_MS = 2 * HOUR_MS

    val EXCLUDED_SYSTEM_PACKAGES: Set<String> = setOf(
        "com.android.systemui",
        "com.miui.home",
        "com.mi.android.globallauncher",
        "com.mi.android.globallauncher.dev",
        "com.poco.launcher",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher",
        "com.android.launcher3",
        "com.sec.android.app.launcher"
    )

    private data class MutableBucket(
        val hourStartMs: Long,
        val packageName: String,
        val appLabel: String,
        val category: String,
        var foregroundMs: Long = 0L,
        var launchCount: Int = 0
    )

    fun aggregateHourlyBuckets(
        events: List<RawAppSessionEvent>,
        sinceMs: Long,
        untilMs: Long,
        metadataProvider: (String) -> AppMetadata,
        clampStartMs: Long = sinceMs
    ): List<AppUsageBucketInput> {
        if (untilMs <= sinceMs || events.isEmpty()) return emptyList()
        val effectiveClampStart = maxOf(sinceMs, clampStartMs)

        val sorted = events
            .filter { it.timestampMs in sinceMs..untilMs }
            .sortedWith(compareBy<RawAppSessionEvent> { it.timestampMs }.thenBy { it.kind.ordinal })

        var activePackage: String? = null
        var activeStartMs = 0L
        val buckets = LinkedHashMap<Pair<Long, String>, MutableBucket>()

        fun getOrCreateBucket(hourStartMs: Long, pkg: String): MutableBucket {
            val key = hourStartMs to pkg
            return buckets.getOrPut(key) {
                val meta = metadataProvider(pkg)
                MutableBucket(
                    hourStartMs = hourStartMs,
                    packageName = pkg,
                    appLabel = meta.label.ifBlank { pkg }.take(160),
                    category = meta.category
                )
            }
        }

        fun recordInterval(pkg: String, rawStartMs: Long, rawEndMs: Long) {
            if (pkg in EXCLUDED_SYSTEM_PACKAGES) return
            val clampedStart = maxOf(effectiveClampStart, rawStartMs)
            val clampedEnd = minOf(untilMs, rawEndMs, rawStartMs + MAX_OPEN_SESSION_MS)
            if (clampedEnd - clampedStart < MIN_MEANINGFUL_SEGMENT_MS) return

            var cursor = clampedStart
            while (cursor < clampedEnd) {
                val hourStart = (cursor / HOUR_MS) * HOUR_MS
                val nextHour = hourStart + HOUR_MS
                val segEnd = minOf(clampedEnd, nextHour)
                val delta = segEnd - cursor
                if (delta > 0) {
                    val b = getOrCreateBucket(hourStart, pkg)
                    b.foregroundMs = minOf(HOUR_MS, b.foregroundMs + delta)
                }
                cursor = segEnd
            }
        }

        for (event in sorted) {
            val pkg = event.packageName.trim()
            when (event.kind) {
                AppUsageEventKind.MOVE_TO_FOREGROUND -> {
                    if (pkg.isEmpty() || pkg in EXCLUDED_SYSTEM_PACKAGES) {
                        activePackage?.let { recordInterval(it, activeStartMs, event.timestampMs) }
                        activePackage = null
                        continue
                    }
                    if (activePackage != null && activePackage != pkg) {
                        recordInterval(activePackage!!, activeStartMs, event.timestampMs)
                        activePackage = pkg
                        activeStartMs = event.timestampMs
                    } else if (activePackage == null) {
                        activePackage = pkg
                        activeStartMs = event.timestampMs
                    }
                    if (event.timestampMs >= effectiveClampStart) {
                        val hourStart = (event.timestampMs / HOUR_MS) * HOUR_MS
                        val b = getOrCreateBucket(hourStart, pkg)
                        b.launchCount = (b.launchCount + 1).coerceAtMost(5_000)
                    }
                }
                AppUsageEventKind.MOVE_TO_BACKGROUND -> {
                    if (activePackage == pkg) {
                        recordInterval(pkg, activeStartMs, event.timestampMs)
                        activePackage = null
                    }
                }
                AppUsageEventKind.SCREEN_NON_INTERACTIVE -> {
                    activePackage?.let { recordInterval(it, activeStartMs, event.timestampMs) }
                    activePackage = null
                }
            }
        }

        activePackage?.let { recordInterval(it, activeStartMs, untilMs) }

        return buckets.values
            .filter { it.foregroundMs > 0L || it.launchCount > 0 }
            .sortedWith(compareBy<MutableBucket> { it.hourStartMs }.thenBy { it.packageName })
            .map { bucket ->
                val iso = Instant.ofEpochMilli(bucket.hourStartMs)
                    .atOffset(ZoneOffset.UTC)
                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                AppUsageBucketInput(
                    bucketStartUtc = iso,
                    packageName = bucket.packageName,
                    appLabel = bucket.appLabel,
                    category = bucket.category,
                    foregroundMs = bucket.foregroundMs.toInt().coerceIn(0, 3_600_000),
                    launchCount = bucket.launchCount.coerceIn(0, 5_000)
                )
            }
    }

    /** Map Android ApplicationInfo.category constants (-1..7) plus well-known package heuristics. */
    fun resolveCategory(packageName: String, androidCategory: Int = -1): String {
        when (androidCategory) {
            0 -> return "games"        // CATEGORY_GAME
            1 -> return "audio"        // CATEGORY_AUDIO
            2 -> return "video"        // CATEGORY_VIDEO
            4 -> return "social"       // CATEGORY_SOCIAL
            5 -> return "news"         // CATEGORY_NEWS
            6 -> return "maps"         // CATEGORY_MAPS
            7 -> return "productivity" // CATEGORY_PRODUCTIVITY
        }
        val lower = packageName.lowercase(Locale.ROOT)
        return when {
            lower.contains("youtube") || lower.contains("twitch") || lower.contains("netflix") ||
                lower.contains("tiktok") || lower.contains("musically") -> "video"
            lower.contains("telegram") || lower.contains("whatsapp") || lower.contains("instagram") ||
                lower.contains("discord") || lower.contains("viber") || lower.contains("twitter") ||
                lower.contains("facebook") || lower.contains("line.android") -> "social"
            lower.contains("chrome") || lower.contains("firefox") || lower.contains("opera") ||
                lower.contains("browser") -> "browser"
            lower.contains("spotify") || lower.contains("music") || lower.contains("podcast") -> "audio"
            lower.contains("maps") || lower.contains("transit") || lower.contains("uber") ||
                lower.contains("navitime") -> "maps"
            lower.contains("lifemanager") || lower.contains("docs") || lower.contains("sheets") ||
                lower.contains("notion") || lower.contains("obsidian") || lower.contains("slack") ||
                lower.contains("calendar") || lower.contains("gmail") -> "productivity"
            lower.contains("reddit") || lower.contains("kindle") || lower.contains("news") -> "news"
            else -> "other"
        }
    }
}

object AppUsageFormatter {
    fun formatDurationRu(ms: Long): String {
        if (ms <= 0L) return "0 мин"
        val totalMinutes = ms / 60_000L
        if (totalMinutes == 0L) return "< 1 мин"
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours == 0L -> "$minutes мин"
            minutes == 0L -> "$hours ч"
            else -> "$hours ч $minutes мин"
        }
    }

    fun formatCompactDurationRu(ms: Long): String {
        if (ms <= 0L) return "0м"
        val totalMinutes = ms / 60_000L
        if (totalMinutes == 0L) return "<1м"
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours == 0L -> "${minutes}м"
            minutes == 0L -> "${hours}ч"
            else -> "${hours}ч ${minutes}м"
        }
    }

    fun formatPeakHour(hour: Int?): String =
        if (hour == null || hour !in 0..23) "н/д" else String.format(Locale.US, "%02d:00–%02d:59", hour, hour)
}

package ai.lifemanager.escalator.analytics

import ai.lifemanager.escalator.net.dto.UsageTimeBucket
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class UsageRangeOption(val apiValue: String, val labelRu: String) {
    H1("1h", "1ч"),
    H24("24h", "24ч"),
    D7("7d", "7д"),
    D30("30d", "30д"),
    CUSTOM("custom", "Период");

    companion object {
        fun fromApiValue(raw: String?): UsageRangeOption =
            entries.firstOrNull { it.apiValue == raw } ?: H24
    }
}

enum class UsageChartMetric(val labelRu: String) {
    REQUESTS("Запросы"),
    COST_USD("Затраты \$"),
    TOKENS("Токены"),
    LATENCY_P95("p95 латентность"),
    ERROR_RATE("Ошибки %"),
    CACHE_HIT("Кэш %")
}

object UsageAnalyticsFormatter {
    private val isoDateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun formatUsd(usd: Double?, completeness: String = "complete"): String {
        if (usd == null) return "н/д"
        val prefix = if (completeness == "partial") "~$" else "$"
        return when {
            usd == 0.0 -> "${prefix}0.00"
            usd < 0.01 -> prefix + String.format(Locale.US, "%.4f", usd)
            usd < 10.0 -> prefix + String.format(Locale.US, "%.3f", usd)
            else -> prefix + String.format(Locale.US, "%.2f", usd)
        }
    }

    fun formatCompactInt(value: Long?): String {
        if (value == null) return "н/д"
        return when {
            value >= 1_000_000L -> String.format(Locale.US, "%.2fM", value / 1_000_000.0)
            value >= 1_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
            else -> value.toString()
        }
    }

    fun formatLatencyMs(ms: Int?): String {
        if (ms == null) return "н/д"
        return if (ms < 1000) {
            "$ms мс"
        } else {
            String.format(Locale.US, "%.2f с", ms / 1000.0)
        }
    }

    fun formatPercent(pct: Double?): String {
        if (pct == null) return "н/д"
        return String.format(Locale.US, "%.1f%%", pct)
    }

    fun formatCompletenessBadge(completeness: String, unpricedRequests: Int): String = when (completeness) {
        "complete" -> "Все запросы посчитаны"
        "partial" -> "Частично (без тарифа: $unpricedRequests)"
        "unknown" -> "Стоимость не определена ($unpricedRequests)"
        "empty" -> "Нет запросов за период"
        else -> completeness
    }

    fun formatPricingStatus(status: String): String = when (status) {
        "priced" -> "Посчитано"
        "missing_usage_counters" -> "Нет счётчиков токенов"
        "unknown_model_price" -> "Нет тарифа модели"
        "unknown_cached_price" -> "Нет тарифа кэша"
        else -> status
    }

    fun formatOutcome(outcome: String): String = when (outcome) {
        "completed" -> "Успешно"
        "timeout" -> "Таймаут"
        "cancelled" -> "Отменено"
        "error" -> "Ошибка"
        else -> outcome
    }

    fun formatModality(modality: String): String = when (modality) {
        "text" -> "Текст"
        "multimodal" -> "Текст + фото"
        "audio_tts" -> "Озвучка (WAV)"
        "live_audio" -> "Живой голос"
        "embedding" -> "Эмбеддинг"
        else -> modality
    }

    fun formatShortTimestamp(isoString: String): String {
        val tIndex = isoString.indexOf('T')
        if (tIndex < 0 || isoString.length < 16) return isoString
        val datePart = isoString.substring(0, 10)
        val mmDd = if (datePart.length == 10) "${datePart.substring(8, 10)}.${datePart.substring(5, 7)}" else datePart
        val hhMm = isoString.substring(tIndex + 1, minOf(isoString.length, tIndex + 6))
        return "$mmDd $hhMm"
    }

    fun extractChartSeries(buckets: List<UsageTimeBucket>, metric: UsageChartMetric): List<Double?> =
        buckets.map { b ->
            when (metric) {
                UsageChartMetric.REQUESTS -> b.requests.toDouble()
                UsageChartMetric.COST_USD -> b.estimatedCostUsd
                UsageChartMetric.TOKENS -> {
                    if (b.inputTokens == null && b.outputTokens == null) {
                        null
                    } else {
                        ((b.inputTokens ?: 0L) + (b.outputTokens ?: 0L)).toDouble()
                    }
                }
                UsageChartMetric.LATENCY_P95 -> b.latencyP95Ms?.toDouble()
                UsageChartMetric.ERROR_RATE -> {
                    if (b.requests <= 0) 0.0 else (b.errors.toDouble() / b.requests.toDouble()) * 100.0
                }
                UsageChartMetric.CACHE_HIT -> b.cacheHitRatioPct
            }
        }

    fun buildCustomRangeIso(
        startEpochMillis: Long,
        endEpochMillis: Long,
        zoneId: ZoneId = ZoneId.of("Asia/Tokyo")
    ): Pair<String, String> {
        val lo = minOf(startEpochMillis, endEpochMillis)
        val hi = maxOf(startEpochMillis, endEpochMillis)
        val startDate = Instant.ofEpochMilli(lo).atZone(zoneId).toLocalDate()
        val endDate = Instant.ofEpochMilli(hi).atZone(zoneId).toLocalDate()
        return startDate.format(isoDateFormatter) to endDate.format(isoDateFormatter)
    }
}

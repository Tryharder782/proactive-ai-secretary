package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppUsageBucketInput(
    @SerialName("bucket_start_utc") val bucketStartUtc: String,
    @SerialName("package_name") val packageName: String,
    @SerialName("app_label") val appLabel: String,
    val category: String = "other",
    @SerialName("foreground_ms") val foregroundMs: Int,
    @SerialName("launch_count") val launchCount: Int = 0
)

@Serializable
data class AppUsageSyncRequest(
    val buckets: List<AppUsageBucketInput> = emptyList()
)

@Serializable
data class AppUsageSyncResponse(
    @SerialName("accepted_buckets") val acceptedBuckets: Int = 0,
    @SerialName("upserted_rows") val upsertedRows: Int = 0
)

@Serializable
data class AppUsageDeleteResponse(
    @SerialName("deleted_rows") val deletedRows: Int = 0
)

@Serializable
data class AppUsageKpiSummary(
    @SerialName("total_foreground_ms") val totalForegroundMs: Long = 0L,
    @SerialName("daily_avg_ms") val dailyAvgMs: Long = 0L,
    @SerialName("total_launches") val totalLaunches: Int = 0,
    @SerialName("active_apps_count") val activeAppsCount: Int = 0,
    @SerialName("night_foreground_ms") val nightForegroundMs: Long = 0L,
    @SerialName("peak_hour_local") val peakHourLocal: Int? = null,
    @SerialName("top_app_label") val topAppLabel: String? = null
)

@Serializable
data class AppUsageTimeBucket(
    @SerialName("bucket_start_iso") val bucketStartIso: String,
    val label: String,
    @SerialName("foreground_ms") val foregroundMs: Long = 0L,
    @SerialName("launch_count") val launchCount: Int = 0
)

@Serializable
data class AppUsageHourProfile(
    val hour: Int,
    val label: String,
    @SerialName("foreground_ms") val foregroundMs: Long = 0L,
    @SerialName("launch_count") val launchCount: Int = 0
)

@Serializable
data class AppUsageAppBreakdown(
    @SerialName("package_name") val packageName: String,
    @SerialName("app_label") val appLabel: String,
    val category: String,
    @SerialName("category_label") val categoryLabel: String,
    @SerialName("foreground_ms") val foregroundMs: Long = 0L,
    @SerialName("launch_count") val launchCount: Int = 0,
    @SerialName("share_pct") val sharePct: Double = 0.0,
    @SerialName("last_active_local") val lastActiveLocal: String
)

@Serializable
data class AppUsageCategoryBreakdown(
    val category: String,
    @SerialName("category_label") val categoryLabel: String,
    @SerialName("foreground_ms") val foregroundMs: Long = 0L,
    @SerialName("launch_count") val launchCount: Int = 0,
    @SerialName("apps_count") val appsCount: Int = 0,
    @SerialName("share_pct") val sharePct: Double = 0.0
)

@Serializable
data class AppUsageSummaryResponse(
    val timezone: String,
    val range: String,
    @SerialName("start_iso") val startIso: String,
    @SerialName("end_iso") val endIso: String,
    @SerialName("bucket_size") val bucketSize: String,
    @SerialName("privacy_notice") val privacyNotice: String,
    val summary: AppUsageKpiSummary,
    @SerialName("today_total_ms") val todayTotalMs: Long = 0L,
    @SerialName("today_launches") val todayLaunches: Int = 0,
    @SerialName("week_total_ms") val weekTotalMs: Long = 0L,
    @SerialName("week_daily_avg_ms") val weekDailyAvgMs: Long = 0L,
    val buckets: List<AppUsageTimeBucket> = emptyList(),
    @SerialName("hourly_profile") val hourlyProfile: List<AppUsageHourProfile> = emptyList(),
    @SerialName("by_app") val byApp: List<AppUsageAppBreakdown> = emptyList(),
    @SerialName("by_category") val byCategory: List<AppUsageCategoryBreakdown> = emptyList()
)

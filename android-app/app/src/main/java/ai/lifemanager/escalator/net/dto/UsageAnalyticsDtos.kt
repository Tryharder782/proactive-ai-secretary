package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class UsageKpiSummary(
    @SerialName("requests_total") val requestsTotal: Int = 0,
    @SerialName("requests_completed") val requestsCompleted: Int = 0,
    @SerialName("requests_failed") val requestsFailed: Int = 0,
    @SerialName("error_rate_pct") val errorRatePct: Double? = null,
    @SerialName("latency_p50_ms") val latencyP50Ms: Int? = null,
    @SerialName("latency_p95_ms") val latencyP95Ms: Int? = null,
    @SerialName("latency_avg_ms") val latencyAvgMs: Int? = null,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("missing_counter_requests") val missingCounterRequests: Int = 0,
    @SerialName("cache_hit_ratio_pct") val cacheHitRatioPct: Double? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("cost_completeness") val costCompleteness: String = "empty",
    @SerialName("unpriced_requests") val unpricedRequests: Int = 0
)

@Serializable
data class UsagePeriodTotal(
    val requests: Int = 0,
    val errors: Int = 0,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("cost_completeness") val costCompleteness: String = "empty",
    @SerialName("unpriced_requests") val unpricedRequests: Int = 0
)

@Serializable
data class UsageTimeBucket(
    @SerialName("bucket_start_iso") val bucketStartIso: String,
    val label: String,
    val requests: Int = 0,
    val errors: Int = 0,
    @SerialName("latency_p50_ms") val latencyP50Ms: Int? = null,
    @SerialName("latency_p95_ms") val latencyP95Ms: Int? = null,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("cache_hit_ratio_pct") val cacheHitRatioPct: Double? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("cost_completeness") val costCompleteness: String = "empty"
)

@Serializable
data class UsageBreakdownItem(
    val key: String,
    val label: String,
    val requests: Int = 0,
    val errors: Int = 0,
    @SerialName("latency_p50_ms") val latencyP50Ms: Int? = null,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("cost_completeness") val costCompleteness: String = "empty",
    @SerialName("unpriced_requests") val unpricedRequests: Int = 0
)

@Serializable
data class UsageToolBreakdownItem(
    val tool: String,
    val calls: Int = 0,
    val errors: Int = 0,
    @SerialName("avg_turn_latency_ms") val avgTurnLatencyMs: Int? = null
)

@Serializable
data class UsageAnalyticsSummaryResponse(
    val timezone: String,
    val range: String,
    @SerialName("start_iso") val startIso: String,
    @SerialName("end_iso") val endIso: String,
    @SerialName("bucket_size") val bucketSize: String,
    @SerialName("price_version") val priceVersion: String,
    @SerialName("price_source_url") val priceSourceUrl: String,
    @SerialName("billing_disclaimer") val billingDisclaimer: String,
    val summary: UsageKpiSummary,
    @SerialName("today_total") val todayTotal: UsagePeriodTotal,
    @SerialName("month_total") val monthTotal: UsagePeriodTotal,
    val buckets: List<UsageTimeBucket> = emptyList(),
    @SerialName("by_model") val byModel: List<UsageBreakdownItem> = emptyList(),
    @SerialName("by_purpose") val byPurpose: List<UsageBreakdownItem> = emptyList(),
    @SerialName("by_tool") val byTool: List<UsageToolBreakdownItem> = emptyList()
)

@Serializable
data class UsageToolDetail(
    val name: String,
    val status: String,
    @SerialName("duration_ms") val durationMs: Int? = null,
    @SerialName("args_summary") val argsSummary: String? = null,
    @SerialName("result_summary") val resultSummary: String? = null
)

@Serializable
data class UsageEventItem(
    val id: String,
    @SerialName("created_at_utc") val createdAtUtc: String,
    @SerialName("created_at_local") val createdAtLocal: String,
    val purpose: String,
    @SerialName("purpose_label") val purposeLabel: String,
    val endpoint: String,
    @SerialName("configured_model") val configuredModel: String,
    @SerialName("reported_model") val reportedModel: String? = null,
    val modality: String,
    val outcome: String,
    @SerialName("latency_ms") val latencyMs: Int? = null,
    @SerialName("tools_invoked") val toolsInvoked: List<String> = emptyList(),
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("round_index") val roundIndex: Int = 1,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("pricing_status") val pricingStatus: String,
    @SerialName("price_version") val priceVersion: String,
    @SerialName("input_preview") val inputPreview: String? = null,
    @SerialName("output_preview") val outputPreview: String? = null,
    @SerialName("tool_details") val toolDetails: List<UsageToolDetail> = emptyList()
)

@Serializable
data class UsageHistoryResponse(
    val timezone: String,
    @SerialName("start_iso") val startIso: String,
    @SerialName("end_iso") val endIso: String,
    @SerialName("total_count") val totalCount: Int = 0,
    val limit: Int = 30,
    val offset: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("billing_disclaimer") val billingDisclaimer: String,
    val items: List<UsageEventItem> = emptyList()
)

@Serializable
data class UsageTurnItem(
    @SerialName("turn_id") val turnId: String,
    @SerialName("started_at_utc") val startedAtUtc: String,
    @SerialName("started_at_local") val startedAtLocal: String,
    @SerialName("finished_at_utc") val finishedAtUtc: String,
    @SerialName("finished_at_local") val finishedAtLocal: String,
    @SerialName("primary_purpose") val primaryPurpose: String,
    @SerialName("primary_purpose_label") val primaryPurposeLabel: String,
    val endpoint: String,
    val models: List<String> = emptyList(),
    val modality: String,
    val outcome: String,
    @SerialName("step_count") val stepCount: Int = 1,
    @SerialName("total_latency_ms") val totalLatencyMs: Int? = null,
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("missing_counter_steps") val missingCounterSteps: Int = 0,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("cost_completeness") val costCompleteness: String = "empty",
    @SerialName("unpriced_steps") val unpricedSteps: Int = 0,
    @SerialName("input_preview") val inputPreview: String? = null,
    @SerialName("output_preview") val outputPreview: String? = null,
    @SerialName("tools_invoked") val toolsInvoked: List<String> = emptyList(),
    @SerialName("tool_details") val toolDetails: List<UsageToolDetail> = emptyList(),
    val steps: List<UsageEventItem> = emptyList()
)

@Serializable
data class UsageTurnsResponse(
    val timezone: String,
    @SerialName("start_iso") val startIso: String,
    @SerialName("end_iso") val endIso: String,
    @SerialName("total_count") val totalCount: Int = 0,
    val limit: Int = 20,
    val offset: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("billing_disclaimer") val billingDisclaimer: String,
    val items: List<UsageTurnItem> = emptyList()
)

package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.BuildConfig
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface PcProbeResult {
    data class Healthy(val latencyMs: Long, val node: String) : PcProbeResult
    data class Unreachable(val reason: String) : PcProbeResult
    data object NotConfigured : PcProbeResult
}

data class BackendRouterSnapshot(
    val mode: RoutingMode = RoutingMode.AUTO,
    val pcBaseUrl: String? = null,
    val defaultPcBaseUrl: String? = null,
    val gcpBaseUrl: String = BuildConfig.BACKEND_BASE_URL,
    val lastActiveNode: BackendNode = BackendNode.GCP,
    val pcReachable: Boolean? = null,
    val lastPcLatencyMs: Long? = null,
    val pcCooldownUntilMs: Long = 0L,
    val lastPcError: String? = null
)

@Serializable
private data class HealthzPayload(
    val status: String = "",
    val node: String? = null
)

/**
 * Coordinates PC-primary -> GCP-fallback routing across REST and Live WebSocket transports.
 */
object AdaptiveBackendRouter : RouterEndpointProvider {
    private const val PREFS_NAME = "backend_routing_v1"
    private const val KEY_MODE = "routing_mode"
    private const val KEY_PC_BASE_URL_OVERRIDE = "pc_base_url_override"
    const val PC_FAILURE_COOLDOWN_MS = 45_000L

    private val lock = Any()
    @Volatile
    private var prefs: SharedPreferences? = null

    private var defaultPcUrl: String? = BackendRoutePolicy.normalizeBaseUrl(BuildConfig.PC_BACKEND_BASE_URL)
    private var pcUrlOverride: String? = null
    private var gcpUrl: String = BackendRoutePolicy.normalizeBaseUrl(BuildConfig.BACKEND_BASE_URL)
        ?: BuildConfig.BACKEND_BASE_URL.trim().trimEnd('/')
    private var routingMode: RoutingMode = RoutingMode.AUTO
    private var lastNode: BackendNode = BackendNode.GCP
    private var pcReachable: Boolean? = null
    private var lastPcLatencyMs: Long? = null
    private var pcCooldownUntilMs: Long = 0L
    private var lastPcError: String? = null

    private val _state = MutableStateFlow(snapshotLocked())
    val state: StateFlow<BackendRouterSnapshot> = _state.asStateFlow()

    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .callTimeout(2200, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        synchronized(lock) {
            prefs = sp
            defaultPcUrl = BackendRoutePolicy.normalizeBaseUrl(BuildConfig.PC_BACKEND_BASE_URL)
            gcpUrl = BackendRoutePolicy.normalizeBaseUrl(BuildConfig.BACKEND_BASE_URL)
                ?: BuildConfig.BACKEND_BASE_URL.trim().trimEnd('/')
            routingMode = RoutingMode.fromStorage(sp.getString(KEY_MODE, null))
            pcUrlOverride = BackendRoutePolicy.normalizeBaseUrl(sp.getString(KEY_PC_BASE_URL_OVERRIDE, null))
            lastNode = if (routingMode == RoutingMode.PC_ONLY && effectivePcUrlLocked() != null) {
                BackendNode.PC
            } else {
                BackendNode.GCP
            }
            _state.value = snapshotLocked()
        }
    }

    fun setMode(mode: RoutingMode) {
        synchronized(lock) {
            routingMode = mode
            if (mode == RoutingMode.PC_ONLY) {
                pcCooldownUntilMs = 0L
            }
            prefs?.edit()?.putString(KEY_MODE, mode.storageKey)?.apply()
            _state.value = snapshotLocked()
        }
    }

    fun setPcBaseUrlOverride(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        synchronized(lock) {
            if (trimmed.isEmpty()) {
                pcUrlOverride = null
                pcCooldownUntilMs = 0L
                pcReachable = null
                lastPcError = null
                prefs?.edit()?.remove(KEY_PC_BASE_URL_OVERRIDE)?.apply()
                _state.value = snapshotLocked()
                return true
            }
            val normalized = BackendRoutePolicy.normalizeBaseUrl(trimmed) ?: return false
            pcUrlOverride = normalized
            pcCooldownUntilMs = 0L
            pcReachable = null
            lastPcError = null
            prefs?.edit()?.putString(KEY_PC_BASE_URL_OVERRIDE, normalized)?.apply()
            _state.value = snapshotLocked()
            return true
        }
    }

    fun resetPcCooldown() {
        synchronized(lock) {
            pcCooldownUntilMs = 0L
            _state.value = snapshotLocked()
        }
    }

    override fun candidatesFor(path: String, forceFallbackOnly: Boolean): List<RouteCandidate> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            return BackendRoutePolicy.selectCandidates(
                mode = routingMode,
                pcBaseUrl = effectivePcUrlLocked(),
                gcpBaseUrl = gcpUrl,
                pcCooldownUntilMs = pcCooldownUntilMs,
                nowMs = now,
                forceFallbackOnly = forceFallbackOnly || BackendRoutePolicy.isFallbackOnlyPath(path)
            )
        }
    }

    fun wsCandidates(): List<RouteCandidate> =
        candidatesFor("/ws/v1/live-voice").map { candidate ->
            candidate.copy(baseUrl = BackendRoutePolicy.toWebSocketUrl(candidate.baseUrl))
        }

    override fun recordSuccess(node: BackendNode, latencyMs: Long?) {
        synchronized(lock) {
            lastNode = node
            if (node == BackendNode.PC) {
                pcCooldownUntilMs = 0L
                pcReachable = true
                lastPcError = null
                if (latencyMs != null) {
                    lastPcLatencyMs = latencyMs.coerceAtLeast(1L)
                }
            }
            _state.value = snapshotLocked()
        }
    }

    override fun recordPcFailure(reason: String) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            pcReachable = false
            lastPcError = reason.take(120)
            if (routingMode == RoutingMode.AUTO) {
                pcCooldownUntilMs = now + PC_FAILURE_COOLDOWN_MS
                lastNode = BackendNode.GCP
            }
            _state.value = snapshotLocked()
        }
    }

    suspend fun probePcHealth(force: Boolean = false): PcProbeResult {
        val (pcUrl, shouldSkipCooldown, isGcpOnly) = synchronized(lock) {
            val url = effectivePcUrlLocked()
            val now = System.currentTimeMillis()
            val skip = !force && pcCooldownUntilMs > now
            Triple(url, skip, routingMode == RoutingMode.GCP_ONLY)
        }
        if (pcUrl == null) {
            synchronized(lock) {
                pcReachable = false
                lastPcError = "URL ПК не настроен"
                _state.value = snapshotLocked()
            }
            return PcProbeResult.NotConfigured
        }
        if (!force && (isGcpOnly || shouldSkipCooldown)) {
            return PcProbeResult.Unreachable("Ожидание проверки")
        }

        return withContext(Dispatchers.IO) {
            val startedNs = System.nanoTime()
            val request = try {
                Request.Builder()
                    .url("$pcUrl/healthz")
                    .get()
                    .build()
            } catch (_: IllegalArgumentException) {
                recordPcFailure("Некорректный URL ПК")
                return@withContext PcProbeResult.Unreachable("Некорректный URL ПК")
            }

            try {
                probeClient.newCall(request).execute().use { resp ->
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    if (!resp.isSuccessful) {
                        val reason = "HTTP ${resp.code}"
                        recordPcFailure(reason)
                        return@withContext PcProbeResult.Unreachable(reason)
                    }
                    val raw = resp.body?.string().orEmpty()
                    val parsed = runCatching { BackendJson.format.decodeFromString<HealthzPayload>(raw) }.getOrNull()
                    val reportedNode = parsed?.node?.trim()?.lowercase()
                    if (parsed?.status == "ok" && (reportedNode == null || reportedNode == "pc")) {
                        synchronized(lock) {
                            pcCooldownUntilMs = 0L
                            pcReachable = true
                            lastPcLatencyMs = elapsedMs
                            lastPcError = null
                            if (routingMode != RoutingMode.GCP_ONLY) {
                                lastNode = BackendNode.PC
                            }
                            _state.value = snapshotLocked()
                        }
                        return@withContext PcProbeResult.Healthy(elapsedMs, reportedNode ?: "pc")
                    }
                    val reason = "Неожиданный ответ /healthz (node=${reportedNode ?: "?"})"
                    recordPcFailure(reason)
                    PcProbeResult.Unreachable(reason)
                }
            } catch (err: IOException) {
                val reason = err.message ?: err.javaClass.simpleName
                recordPcFailure(reason)
                PcProbeResult.Unreachable(reason)
            }
        }
    }

    private fun effectivePcUrlLocked(): String? = pcUrlOverride ?: defaultPcUrl

    private fun snapshotLocked(): BackendRouterSnapshot = BackendRouterSnapshot(
        mode = routingMode,
        pcBaseUrl = effectivePcUrlLocked(),
        defaultPcBaseUrl = defaultPcUrl,
        gcpBaseUrl = gcpUrl,
        lastActiveNode = lastNode,
        pcReachable = pcReachable,
        lastPcLatencyMs = lastPcLatencyMs,
        pcCooldownUntilMs = pcCooldownUntilMs,
        lastPcError = lastPcError
    )
}

package ai.lifemanager.escalator.net

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class RoutingMode(val storageKey: String, val labelRu: String) {
    AUTO("auto", "Авто"),
    PC_ONLY("pc_only", "ПК"),
    GCP_ONLY("gcp_only", "GCP");

    companion object {
        fun fromStorage(raw: String?): RoutingMode =
            entries.firstOrNull { it.storageKey == raw?.trim()?.lowercase() } ?: AUTO
    }
}

enum class BackendNode(val id: String, val labelRu: String) {
    PC("pc", "ПК"),
    GCP("gcp", "GCP")
}

enum class RequestFailureStage {
    CONNECT_OR_DNS,
    RESPONSE_READ_OR_TIMEOUT,
    HTTP_STATUS
}

data class RouteCandidate(
    val node: BackendNode,
    val baseUrl: String
)

interface RouterEndpointProvider {
    fun candidatesFor(path: String, forceFallbackOnly: Boolean = false): List<RouteCandidate>
    fun recordSuccess(node: BackendNode, latencyMs: Long? = null)
    fun recordPcFailure(reason: String)
}

object BackendRoutePolicy {
    fun normalizeBaseUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in setOf("http", "https")) return null
        if (uri.host.isNullOrBlank()) return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return trimmed
    }

    fun toWebSocketUrl(httpBaseUrl: String): String {
        val cleaned = httpBaseUrl.trim().trimEnd('/')
        val uri = runCatching { URI(cleaned) }.getOrNull()
        val scheme = if (uri?.scheme.equals("https", ignoreCase = true)) "wss:" else "ws:"
        return scheme + cleaned.substringAfter(':')
    }

    fun toHttpUrl(wsBaseUrl: String): String {
        val cleaned = wsBaseUrl.trim().trimEnd('/')
        val uri = runCatching { URI(cleaned) }.getOrNull()
        val scheme = if (uri?.scheme.equals("wss", ignoreCase = true)) "https:" else "http:"
        return scheme + cleaned.substringAfter(':')
    }

    fun selectCandidates(
        mode: RoutingMode,
        pcBaseUrl: String?,
        gcpBaseUrl: String,
        pcCooldownUntilMs: Long,
        nowMs: Long,
        forceFallbackOnly: Boolean = false
    ): List<RouteCandidate> {
        val validGcp = normalizeBaseUrl(gcpBaseUrl) ?: gcpBaseUrl.trim().trimEnd('/')
        val validPc = normalizeBaseUrl(pcBaseUrl)
        if (forceFallbackOnly || mode == RoutingMode.GCP_ONLY || validPc == null) {
            return listOf(RouteCandidate(BackendNode.GCP, validGcp))
        }
        if (mode == RoutingMode.PC_ONLY) {
            return listOf(RouteCandidate(BackendNode.PC, validPc))
        }
        if (pcCooldownUntilMs > nowMs) {
            return listOf(RouteCandidate(BackendNode.GCP, validGcp))
        }
        if (validPc.equals(validGcp, ignoreCase = true)) {
            return listOf(RouteCandidate(BackendNode.PC, validPc))
        }
        return listOf(
            RouteCandidate(BackendNode.PC, validPc),
            RouteCandidate(BackendNode.GCP, validGcp)
        )
    }

    fun isFallbackOnlyPath(path: String): Boolean =
        path.startsWith("/api/v1/system/app-update")

    fun shouldFailoverToFallback(
        method: String,
        path: String,
        stage: RequestFailureStage,
        httpStatus: Int?
    ): Boolean = when (stage) {
        RequestFailureStage.CONNECT_OR_DNS -> true
        RequestFailureStage.HTTP_STATUS ->
            httpStatus in setOf(502, 503, 504) || (httpStatus == 404 && path.endsWith("/artifact"))
        RequestFailureStage.RESPONSE_READ_OR_TIMEOUT ->
            method.equals("GET", ignoreCase = true)
    }

    fun classifyNetworkException(error: IOException): RequestFailureStage {
        val root = generateSequence<Throwable>(error) { it.cause }.take(6)
        for (cause in root) {
            when (cause) {
                is ConnectException,
                is UnknownHostException,
                is NoRouteToHostException,
                is SSLException -> return RequestFailureStage.CONNECT_OR_DNS
                is SocketTimeoutException -> {
                    val msg = cause.message.orEmpty()
                    if (msg.contains("connect", ignoreCase = true)) {
                        return RequestFailureStage.CONNECT_OR_DNS
                    }
                }
            }
        }
        return RequestFailureStage.RESPONSE_READ_OR_TIMEOUT
    }
}

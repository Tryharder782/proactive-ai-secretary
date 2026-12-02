package ai.lifemanager.escalator.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class BackendRoutePolicyTest {
    @Test
    fun normalizeAndWebsocketConversionHandleValidAndInvalidUrls() {
        assertEquals(
            "https://my-pc.ts.net",
            BackendRoutePolicy.normalizeBaseUrl("  https://my-pc.ts.net/  ")
        )
        assertNull(BackendRoutePolicy.normalizeBaseUrl("ftp://home-pc.ts.net"))
        assertNull(BackendRoutePolicy.normalizeBaseUrl("https://user:pass@home-pc.ts.net"))
        assertNull(BackendRoutePolicy.normalizeBaseUrl("https://home-pc.ts.net?x=1"))
        assertNull(BackendRoutePolicy.normalizeBaseUrl(""))

        assertEquals(
            "wss://my-pc.ts.net",
            BackendRoutePolicy.toWebSocketUrl("https://my-pc.ts.net/")
        )
        assertEquals(
            "ws://192.168.1.10:8000",
            BackendRoutePolicy.toWebSocketUrl("http://192.168.1.10:8000")
        )
        assertEquals(
            "https://my-pc.ts.net",
            BackendRoutePolicy.toHttpUrl("wss://my-pc.ts.net")
        )
    }

    @Test
    fun selectCandidatesRespectsModesCooldownAndFallbackOnlyPaths() {
        val pc = "https://my-pc.ts.net"
        val gcp = "https://api.example.com"

        // AUTO + healthy: PC primary then GCP fallback
        val auto = BackendRoutePolicy.selectCandidates(RoutingMode.AUTO, pc, gcp, 0L, 1000L)
        assertEquals(
            listOf(RouteCandidate(BackendNode.PC, pc), RouteCandidate(BackendNode.GCP, gcp)),
            auto
        )

        // AUTO + active cooldown: GCP immediately
        val cooled = BackendRoutePolicy.selectCandidates(RoutingMode.AUTO, pc, gcp, 50_000L, 10_000L)
        assertEquals(listOf(RouteCandidate(BackendNode.GCP, gcp)), cooled)

        // PC_ONLY ignores cooldown
        val pcOnly = BackendRoutePolicy.selectCandidates(RoutingMode.PC_ONLY, pc, gcp, 50_000L, 10_000L)
        assertEquals(listOf(RouteCandidate(BackendNode.PC, pc)), pcOnly)

        // GCP_ONLY selects GCP only
        val gcpOnly = BackendRoutePolicy.selectCandidates(RoutingMode.GCP_ONLY, pc, gcp, 0L, 1000L)
        assertEquals(listOf(RouteCandidate(BackendNode.GCP, gcp)), gcpOnly)

        // AppUpdate APK paths always go straight to GCP
        assertTrue(BackendRoutePolicy.isFallbackOnlyPath("/api/v1/system/app-update"))
        assertTrue(BackendRoutePolicy.isFallbackOnlyPath("/api/v1/system/app-update/apk"))
        assertFalse(BackendRoutePolicy.isFallbackOnlyPath("/api/v1/orchestrator/voice-turn"))
    }

    @Test
    fun failoverPolicyPreventsDuplicateMutationsWhileRecoveringSafeFailures() {
        val voicePath = "/api/v1/orchestrator/voice-turn"
        val tasksPath = "/api/v1/tasks/today"
        val artifactPath = "/api/v1/tasks/123/artifact"

        // Pre-connect errors fail over safely even on POST
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.CONNECT_OR_DNS, null))
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.HTTP_STATUS, 502))
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.HTTP_STATUS, 503))
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.HTTP_STATUS, 504))

        // Post-send read timeout must NEVER replay POST mutations
        assertFalse(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.RESPONSE_READ_OR_TIMEOUT, null))
        assertFalse(BackendRoutePolicy.shouldFailoverToFallback("PATCH", "/api/v1/tasks/123", RequestFailureStage.RESPONSE_READ_OR_TIMEOUT, null))

        // Domain HTTP errors must NOT mask errors on fallback
        assertFalse(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.HTTP_STATUS, 409))
        assertFalse(BackendRoutePolicy.shouldFailoverToFallback("POST", voicePath, RequestFailureStage.HTTP_STATUS, 401))

        // GET safely retries on read timeout, and 404 on /artifact safely falls back to GCP
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("GET", tasksPath, RequestFailureStage.RESPONSE_READ_OR_TIMEOUT, null))
        assertTrue(BackendRoutePolicy.shouldFailoverToFallback("GET", artifactPath, RequestFailureStage.HTTP_STATUS, 404))
        assertFalse(BackendRoutePolicy.shouldFailoverToFallback("GET", tasksPath, RequestFailureStage.HTTP_STATUS, 404))

        assertEquals(RequestFailureStage.CONNECT_OR_DNS, BackendRoutePolicy.classifyNetworkException(ConnectException("refused")))
        assertEquals(RequestFailureStage.CONNECT_OR_DNS, BackendRoutePolicy.classifyNetworkException(UnknownHostException("nx")))
        assertEquals(RequestFailureStage.CONNECT_OR_DNS, BackendRoutePolicy.classifyNetworkException(SocketTimeoutException("failed to connect")))
        assertEquals(RequestFailureStage.RESPONSE_READ_OR_TIMEOUT, BackendRoutePolicy.classifyNetworkException(SocketTimeoutException("timeout")))
        assertEquals(RequestFailureStage.RESPONSE_READ_OR_TIMEOUT, BackendRoutePolicy.classifyNetworkException(IOException("stream reset")))
    }
}

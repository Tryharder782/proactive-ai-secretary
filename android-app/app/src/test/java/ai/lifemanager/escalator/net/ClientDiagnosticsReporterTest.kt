package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.net.dto.ClientDiagnosticEventPayload
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClientDiagnosticsReporterTest {
    private lateinit var server: MockWebServer
    private val httpClient = OkHttpClient()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun pendingQueueEnforcesBoundAndRoundTripsCleanly() {
        var queue = emptyList<ClientDiagnosticEventPayload>()
        for (i in 1..14) {
            queue = ClientDiagnosticsReporter.enqueuePendingItem(
                queue,
                ClientDiagnosticsReporter.buildPayload(
                    source = "uncaught_exception",
                    level = "error",
                    code = "Crash$i",
                    message = "Boom $i",
                    details = "trace $i"
                )
            )
        }
        assertEquals(10, queue.size)
        assertEquals("Crash5", queue.first().code)
        assertEquals("Crash14", queue.last().code)

        val encoded = ClientDiagnosticsReporter.encodePendingQueue(queue)
        val decoded = ClientDiagnosticsReporter.decodePendingQueue(encoded)
        assertEquals(queue, decoded)
        assertTrue(ClientDiagnosticsReporter.decodePendingQueue("not-json").isEmpty())
    }

    @Test
    fun sendSyncPostsDiagnosticPayloadWithBearerAuth() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"accepted":true}"""))
        val payload = ClientDiagnosticsReporter.buildPayload(
            source = "uncaught_exception",
            level = "error",
            code = "IllegalStateException",
            message = "Failure in overlay",
            details = "stack trace line 1"
        )

        val ok = ClientDiagnosticsReporter.sendSync(
            baseUrl = server.url("/").toString(),
            deviceToken = "tester-secret-token",
            payload = payload,
            client = httpClient
        )
        assertTrue(ok)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/diagnostics/client-events", req.path)
        assertEquals("Bearer tester-secret-token", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("IllegalStateException"))
        assertTrue(body.contains("uncaught_exception"))
    }

    @Test
    fun sendSyncReturnsFalseOnServerError() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"detail":"error"}"""))
        val payload = ClientDiagnosticsReporter.buildPayload(
            source = "main_home",
            level = "error",
            code = "Http500",
            message = "Server error"
        )

        val ok = ClientDiagnosticsReporter.sendSync(
            baseUrl = server.url("/").toString(),
            deviceToken = "tester-secret-token",
            payload = payload,
            client = httpClient
        )
        assertFalse(ok)
    }
}

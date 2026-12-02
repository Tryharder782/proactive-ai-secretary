package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.assist.AttachedImagePayload
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiveSocketClientTest {
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private var client: GeminiLiveAudioClient? = null
    private val devices = CopyOnWriteArrayList<FakeAudio>()
    private val received = CopyOnWriteArrayList<LiveEvent>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()

    @Before
    fun setup() { server = MockWebServer(); server.start(); http = OkHttpClient.Builder().build() }

    @After
    fun cleanup() {
        client?.close()
        sockets.forEach { it.cancel() }
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    private fun start(retries: List<Long> = listOf(20, 40), closeTimeoutMs: Long = 1000): GeminiLiveAudioClient = GeminiLiveAudioClient(
        server.url("/prefix/").toString(), "test-token", LiveCallbacks(onEvent = { received.add(it) }),
        { FakeAudio().also(devices::add) }, WebSocket.Factory { request, listener ->
            http.newWebSocket(request, listener).also(sockets::add)
        }, retries, closeTimeoutMs = closeTimeoutMs
    ).also { client = it; it.start() }

    private suspend fun await(condition: () -> Boolean) = withTimeout(5000) { while (!condition()) delay(10) }

    @Test
    fun websocketUsesBearerRawPcmAndHandlesTranscriptAndPlaybackInterruption() = runBlocking {
        val inbound = CopyOnWriteArrayList<ByteString>()
        val socket = arrayOfNulls<WebSocket>(1)
        val stopped = CountDownLatch(1)
        val controls = CopyOnWriteArrayList<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket[0] = webSocket }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { inbound.add(bytes) }
            override fun onMessage(webSocket: WebSocket, text: String) { super.onMessage(webSocket, text); controls.add(text); if (text.contains("session_end")) stopped.countDown() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
        // This case checks graceful frame delivery; stalled-peer deadlines have dedicated race tests.
        val live = start(closeTimeoutMs = 10000)
        withTimeout(5000) { live.isConnected.first { it } }
        val request = server.takeRequest(3, TimeUnit.SECONDS)!!
        assertEquals("/prefix/ws/v1/live-voice", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0)
        devices.single().input!!(pcm)
        await { inbound.isNotEmpty() }
        assertEquals(pcm.toByteString(), inbound.single())
        socket[0]!!.send(pcm.toByteString())
        await { devices.single().played.isNotEmpty() }
        socket[0]!!.send("""{"type":"transcript","source":"assistant","text":"Ответ","finished":true}""")
        socket[0]!!.send("""{"type":"transcript","source":"assistant","text":"","interrupted":true}""")
        await { devices.single().interruptions == 1 && received.size == 2 }
        assertArrayEquals(pcm, devices.single().played.single())
        assertEquals("Ответ", (received.first() as LiveEvent.Transcript).text)
        val receipt = DeviceEffectReceipt.from("call-1", LiveToolAction.Rejected("Local action failed"))
        live.sendDeviceReceipt(receipt)
        await { controls.any { it.contains("device_result") } }
        assertTrue(controls.single { it.contains("device_result") }.contains("\"reminder_status\":\"failed\""))
        live.close()
        assertTrue(stopped.await(5, TimeUnit.SECONDS))
        assertTrue(controls.any { it.contains("audio_stream_end") })
        await { devices.single().closed == 1 }
        assertFalse(live.isConnected.value)
        val count = controls.count { it.contains("device_result") }
        live.sendDeviceReceipt(receipt)
        delay(30)
        assertEquals(count, controls.count { it.contains("device_result") })
    }

    @Test
    fun authenticationFailureReleasesEarlyMicrophoneWithoutRetry() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(live.state.value.message.contains("доступ"))
        assertFalse(live.state.value.message.contains("test-token"))
        withTimeout(5000) { live.awaitClosed() }
        assertTrue(devices.all { it.closed == 1 })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun retryBudgetIsBoundedEvenWhenEveryHandshakeTemporarilyFails() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503)) }
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals(3, server.requestCount)
        withTimeout(5000) { live.awaitClosed() }
        assertTrue(devices.all { it.closed == 1 })
        assertTrue(live.state.value.message.contains("попытки закончились"))
    }

    @Test
    fun reconnectAfterEstablishedSocketFailureDoesNotResetBudgetOrReplayAudio() = runBlocking {
        repeat(3) {
            server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    super.onMessage(webSocket, text)
                    if (text.contains("client_capabilities")) webSocket.close(1011, "Temporary")
                }
            }))
        }
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        await { devices.all { it.closed == 1 } }
        assertEquals(3, server.requestCount)
        assertEquals(3, devices.size)
    }

    @Test
    fun serverErrorAndNormalSessionEndAreVisibleAndNeverRetried() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"type":"error","code":"tool_round_limit","message":"Лимит команд исчерпан."}""")
            }
        }))
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals("Лимит команд исчерпан.", live.state.value.message)
        assertEquals(1, server.requestCount)
        withTimeout(5000) { live.awaitClosed() }
        assertTrue(devices.all { it.closed == 1 })
    }

    @Test
    fun malformedFrameBeforeReadinessIsControlledErrorReleasingEarlyCapture() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("{") }
        }))
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        withTimeout(5000) { live.awaitClosed() }
        assertTrue(devices.all { it.closed == 1 })
        assertTrue(live.state.value.message.contains("Некорректный"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun explicitServerEndRemainsTerminal() = runBlocking {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("""{"type":"session_end","reason":"server_closed"}""") }
        }))
        val live = start()
        withTimeout(5000) { live.state.first { it.phase == LiveConnectionState.Phase.ENDED } }
        assertEquals(1, server.requestCount)
        withTimeout(5000) { live.awaitClosed() }
        assertTrue(devices.all { it.closed == 1 })
    }

    @Test
    fun speechStartInterruptsOnlyWhenPlaybackBufferIsActive() = runBlocking {
        val socket = arrayOfNulls<WebSocket>(1)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket[0] = webSocket }
        }))
        val live = start()
        withTimeout(5000) { live.isConnected.first { it } }
        devices.single().playbackIdle = true
        socket[0]!!.send("""{"type":"turn_state","state":"speech_start","source":"provider"}""")
        await { received.size == 1 }
        assertEquals(0, devices.single().interruptions)
        devices.single().playbackIdle = false
        socket[0]!!.send("""{"type":"turn_state","state":"speech_start","source":"provider"}""")
        await { devices.single().interruptions == 1 && received.size == 2 }
        live.close()
        withTimeout(5000) { live.awaitClosed() }
    }

    @Test
    fun ignoredNoiseKeepsListeningAndMuteWithoutSpeechSkipsAudioStreamEnd() = runBlocking {
        val socket = arrayOfNulls<WebSocket>(1)
        val controls = CopyOnWriteArrayList<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : ReplyingListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket[0] = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) {
                super.onMessage(webSocket, text)
                controls.add(text)
            }
        }))
        val live = GeminiLiveAudioClient(
            server.url("/prefix/").toString(),
            "test-token",
            LiveCallbacks(onEvent = { received.add(it) }),
            { FakeAudio().also(devices::add) },
            WebSocket.Factory { request, listener -> http.newWebSocket(request, listener).also(sockets::add) },
            listOf(20, 40),
            speechGate = SpeechStreamGate()
        ).also { client = it; it.start() }

        withTimeout(5000) { live.isConnected.first { it } }
        socket[0]!!.send("""{"type":"turn_state","state":"ignored_noise","source":"provider"}""")
        await { received.any { it is LiveEvent.TurnState && it.state == "ignored_noise" } }
        assertEquals(VoiceTurnStage.LISTENING, live.state.value.stage)

        // Mute while idle/quiet must stop input without sending spurious audio_stream_end.
        live.setMicrophoneEnabled(false)
        await { live.state.value.inputPaused }
        assertEquals(VoiceTurnStage.PAUSED, live.state.value.stage)
        assertFalse(controls.any { it.contains("audio_stream_end") })

        live.setMicrophoneEnabled(true)
        await { !live.state.value.inputPaused }
        assertEquals(VoiceTurnStage.LISTENING, live.state.value.stage)

        live.close()
        withTimeout(5000) { live.awaitClosed() }
    }

    @Test
    fun attachedImageSyncsBeforeAndAfterReadyWithoutBlockingPcmStream() = runBlocking {
        val synced = CopyOnWriteArrayList<Pair<String, AttachedImagePayload?>>()
        val socket = arrayOfNulls<WebSocket>(1)
        val audioCount = CopyOnWriteArrayList<Int>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket[0] = webSocket }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { audioCount.add(bytes.size) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
        val img1 = AttachedImagePayload("b64-1", "image/jpeg", 720, 1600, 1024)
        val img2 = AttachedImagePayload("b64-2", "image/png", 1080, 1920, 2048)

        val live = GeminiLiveAudioClient(
            server.url("/prefix/").toString(),
            "test-token",
            LiveCallbacks(onEvent = { received.add(it) }),
            { FakeAudio().also(devices::add) },
            WebSocket.Factory { request, listener -> http.newWebSocket(request, listener).also(sockets::add) },
            listOf(20, 40),
            syncAttachedImage = { sid, img ->
                synced.add(sid to img)
                true
            }
        ).also { client = it }

        // Attach before start/Ready -> queued until session_ready carries live_session_id
        live.setAttachedImage(img1)
        live.start()
        await { socket[0] != null }
        assertEquals(0, synced.size)

        socket[0]!!.send("""{"type":"session_ready","protocol":1,"setup_ms":10,"live_session_id":"sess-42"}""")
        withTimeout(5000) { live.isConnected.first { it } }
        await { synced.size == 1 }
        assertEquals("sess-42" to img1, synced[0])

        // Replace and clear while streaming PCM audio without overflow or blocking
        devices.single().input!!.invoke(ByteArray(640) { 1 })
        live.setAttachedImage(img2)
        await { synced.size == 2 }
        assertEquals("sess-42" to img2, synced[1])

        live.setAttachedImage(null)
        await { synced.size == 3 && audioCount.isNotEmpty() }
        assertEquals("sess-42" to null, synced[2])

        live.close()
        withTimeout(5000) { live.awaitClosed() }
    }

    @Test
    fun switchesImmediatelyToFallbackWebSocketWhenPrimaryFailsBeforeReady() = runBlocking {
        val fallbackServer = MockWebServer()
        fallbackServer.start()
        try {
            server.enqueue(MockResponse().setResponseCode(502))
            fallbackServer.enqueue(MockResponse().withWebSocketUpgrade(ReplyingListener()))
            val switchedUrls = CopyOnWriteArrayList<String>()
            val primaryFailures = CopyOnWriteArrayList<String>()
            val live = GeminiLiveAudioClient(
                backendWsUrl = server.url("/").toString(),
                deviceToken = "test-token",
                callbacks = LiveCallbacks(onEvent = { received.add(it) }),
                audioFactory = { FakeAudio().also(devices::add) },
                socketFactory = WebSocket.Factory { request, listener ->
                    http.newWebSocket(request, listener).also(sockets::add)
                },
                retryDelaysMs = listOf(1000, 2000),
                fallbackWsUrl = fallbackServer.url("/").toString(),
                onActiveWsUrlChanged = { switchedUrls.add(it) },
                onPrimaryConnectionFailed = { primaryFailures.add(it) }
            ).also { client = it; it.start() }

            withTimeout(5000) { live.isConnected.first { it } }
            assertEquals(1, server.requestCount)
            assertEquals(1, fallbackServer.requestCount)
            assertEquals(listOf("http_502"), primaryFailures)
            assertEquals(2, switchedUrls.size)
            assertTrue(switchedUrls.last().contains(fallbackServer.port.toString()))
            live.close()
            withTimeout(5000) { live.awaitClosed() }
        } finally {
            runCatching { fallbackServer.shutdown() }
        }
    }

    private open class ReplyingListener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.contains("client_capabilities")) webSocket.send("""{"type":"session_ready","protocol":1,"setup_ms":10}""")
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
    }

    private class FakeAudio : LiveAudioDevice {
        @Volatile var input: ((ByteArray) -> Unit)? = null
        @Volatile var interruptions = 0
        @Volatile var closed = 0
        @Volatile var playbackIdle = true
        val played = CopyOnWriteArrayList<ByteArray>()
        override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) { input = onInput }
        override fun play(pcm: ByteArray) { played.add(pcm) }
        override fun interruptPlayback() { interruptions++ }
        override fun isPlaybackIdle(): Boolean = playbackIdle
        override fun close() { closed++ }
    }
}

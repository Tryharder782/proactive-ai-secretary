package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveShutdownRaceTest {
    @Test
    fun closeBeforeStartIsTerminalWithoutCreatingAnyResources() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.close(); live.start(); live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.sockets.isEmpty())
        assertTrue(fixture.audio.isEmpty())
    }

    @Test
    fun lateHandshakeAndMessagesAfterCloseCannotAcquireAudioOrNotify() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start()
        fixture.ready(1)
        val socket = fixture.sockets.single()
        live.close()
        socket.open()
        socket.text(transcript)
        socket.listener.onMessage(socket, byteArrayOf(1, 0).toByteString())
        socket.listener.onFailure(socket, java.io.IOException("late"), null)
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, socket.cancelled.get())
        assertTrue(fixture.audio.isEmpty())
        assertTrue(fixture.received.isEmpty())
        assertEquals(LiveConnectionState.Phase.STOPPED, live.state.value.phase)
    }

    @Test
    fun socketReturnedByBlockedFactoryIsCancelledExactlyOnce() = runBlocking {
        val fixture = Fixture()
        val returned = CountDownLatch(1)
        fixture.socketReturn = returned
        val live = fixture.client()
        try {
            live.start(); fixture.ready(1)
            live.close()
            fixture.sockets.single().open()
        } finally { returned.countDown() }
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, fixture.sockets.single().cancelled.get())
        assertTrue(fixture.audio.isEmpty())
    }

    @Test
    fun audioReturnedAfterCloseIsDisposedWithoutStarting() = runBlocking {
        val fixture = Fixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val device = Audio()
        val live = fixture.client(audioFactory = { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)); device })
        try {
            live.start(); fixture.ready(1); fixture.sockets.single().open()
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            live.close()
        } finally { release.countDown() }
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(0, device.started.get())
        assertEquals(1, device.closed.get())
        assertFalse(live.isConnected.value)
    }

    @Test
    fun closeDuringAudioStartNeverPublishesConnectedAndClosesOnlyOnce() = runBlocking {
        val fixture = Fixture()
        val device = Audio(blockStart = true)
        val live = fixture.client(audioFactory = { device })
        live.start(); fixture.ready(1); fixture.sockets.single().open()
        assertTrue(device.entered.await(3, TimeUnit.SECONDS))
        live.close(); live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, device.closed.get())
        assertFalse(live.isConnected.value)
        assertFalse(fixture.states.any { it.phase == LiveConnectionState.Phase.CONNECTED })
        device.input?.invoke(byteArrayOf(1, 0))
        assertTrue(fixture.sockets.single().binary.isEmpty())
    }

    @Test
    fun closeUnblocksPlaybackAndDiscardsQueuedTranscriptAndAudio() = runBlocking {
        val fixture = Fixture()
        val device = Audio(blockPlay = true)
        val live = fixture.client(audioFactory = { device })
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        socket.listener.onMessage(socket, byteArrayOf(1, 0).toByteString())
        assertTrue(device.entered.await(3, TimeUnit.SECONDS))
        socket.text(transcript)
        socket.listener.onMessage(socket, byteArrayOf(2, 0).toByteString())
        live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.received.isEmpty())
        assertEquals(1, device.played.get())
        assertEquals(1, device.closed.get())
    }

    @Test
    fun suspendedCallbackIsCancelledByCloseInsteadOfCompletingLate() = runBlocking {
        val fixture = Fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delivered = AtomicInteger()
        val live = fixture.client(onEvent = { entered.complete(Unit); release.await(); delivered.incrementAndGet() })
        live.start(); fixture.ready(1); fixture.sockets.single().open()
        fixture.sockets.single().text(transcript)
        withTimeout(2000) { entered.await() }
        live.close(); release.complete(Unit)
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(0, delivered.get())
    }

    @Test
    fun oldAttemptCannotAffectReconnectedAudioOrConsumeAnotherRetry() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); val old = fixture.sockets.first(); old.open()
        withTimeout(2000) { live.isConnected.first { it } }
        old.listener.onFailure(old, java.io.IOException("failure"), null)
        fixture.ready(2); val fresh = fixture.sockets[1]; fresh.open()
        withTimeout(2000) { live.isConnected.first { it } }
        old.text(transcript)
        old.open()
        old.listener.onMessage(old, byteArrayOf(1, 0).toByteString())
        old.listener.onFailure(old, java.io.IOException("duplicate"), null)
        fixture.audio.first().input?.invoke(byteArrayOf(1, 0))
        fresh.text(transcript)
        withTimeout(2000) { while (fixture.received.isEmpty()) delay(5) }
        assertEquals(1, fixture.received.size)
        assertEquals(2, fixture.audio.size)
        assertEquals(1, fixture.audio.first().closed.get())
        assertEquals(0, fixture.audio[1].closed.get())
        assertTrue(fresh.binary.isEmpty())
        live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, fixture.audio[1].closed.get())
    }

    @Test
    fun closeCancelsBackoffAndForcesUnresponsivePeerAfterBoundedGrace() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, socket.cancelled.get())
        assertEquals(listOf("{\"type\":\"client_capabilities\",\"device_receipts\":1}",
            "{\"type\":\"audio_stream_end\"}", "{\"type\":\"session_end\"}"), socket.texts.toList())
        assertEquals(1, fixture.sockets.size)

        val second = Fixture()
        val retrying = second.client(retries = listOf(60_000))
        retrying.start(); second.ready(1)
        second.sockets.single().listener.onFailure(second.sockets.single(), java.io.IOException("retry"), null)
        withTimeout(2000) { retrying.state.first { it.phase == LiveConnectionState.Phase.RECONNECTING } }
        retrying.close()
        withTimeout(2000) { retrying.awaitClosed() }
        assertEquals(1, second.sockets.size)
    }

    @Test
    fun rejectedCapabilityFrameRetriesWithoutOpeningTheMicrophone() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client(retries = listOf(1))
        live.start(); fixture.ready(1)
        fixture.sockets[0].acceptControl = false
        fixture.sockets[0].open()
        fixture.ready(2)
        fixture.sockets[1].acceptControl = false
        fixture.sockets[1].open()
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals(2, fixture.sockets.size)
        assertTrue(fixture.audio.isEmpty())
        assertFalse(live.state.value.message.contains("микрофон", ignoreCase = true))
        live.close()
        withTimeout(2000) { live.awaitClosed() }
    }

    private class Fixture {
        val sockets = CopyOnWriteArrayList<Socket>()
        val audio = CopyOnWriteArrayList<Audio>()
        val received = CopyOnWriteArrayList<LiveEvent>()
        val states = CopyOnWriteArrayList<LiveConnectionState>()
        var socketReturn: CountDownLatch? = null
        fun client(audioFactory: () -> LiveAudioDevice = { Audio().also(audio::add) },
            retries: List<Long> = listOf(1), onEvent: suspend (LiveEvent) -> Unit = { received.add(it); Unit }) =
            GeminiLiveAudioClient("http://localhost", "fake-token", LiveCallbacks(onEvent, { states.add(it) }), audioFactory,
                WebSocket.Factory { request, listener -> Socket(request, listener).also {
                    sockets.add(it); check(socketReturn?.await(3, TimeUnit.SECONDS) != false)
                } }, retries, closeTimeoutMs = 30)
        suspend fun ready(count: Int) = withTimeout(2000) { while (sockets.size < count) delay(5) }
    }

    private class Audio(private val blockStart: Boolean = false, private val blockPlay: Boolean = false) : LiveAudioDevice {
        val started = AtomicInteger()
        val closed = AtomicInteger()
        val played = AtomicInteger()
        val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        @Volatile var input: ((ByteArray) -> Unit)? = null
        override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) {
            started.incrementAndGet(); input = onInput
            if (blockStart) { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)) }
        }
        override fun play(pcm: ByteArray) {
            played.incrementAndGet()
            if (blockPlay) { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)) }
        }
        override fun interruptPlayback() {}
        override fun close() { closed.incrementAndGet(); release.countDown() }
    }

    private class Socket(private val req: Request, val listener: WebSocketListener) : WebSocket {
        val cancelled = AtomicInteger()
        val binary = CopyOnWriteArrayList<ByteString>()
        val texts = CopyOnWriteArrayList<String>()
        var acceptControl = true
        override fun request() = req
        override fun queueSize() = 0L
        override fun send(text: String): Boolean { texts.add(text); return acceptControl }
        override fun send(bytes: ByteString): Boolean { binary.add(bytes); return true }
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled.incrementAndGet() }
        fun open() { listener.onOpen(this, Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(101).message("Upgrade").build()) }
        fun text(text: String) { listener.onMessage(this, text) }
    }

    companion object { private const val transcript = """{"type":"transcript","source":"assistant","text":"Поздний ответ"}""" }
}

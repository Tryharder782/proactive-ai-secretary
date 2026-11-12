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
import java.util.concurrent.atomic.AtomicLong

class LiveShutdownRaceTest {
    @Test
    fun systemSilencingIsReportedAsCapturePolicyFailureRatherThanWaitingForSpeech() = runBlocking {
        val fixture = Fixture()
        val device = Audio(inputFault = "input_silenced")
        val live = fixture.client(audioFactory = { device })
        live.start()
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(live.state.value.message.contains("Android отключил звук микрофона"))
        assertEquals("input_silenced", fixture.timings.single { it.event == "capture_error" }.source)
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, device.closed.get())
    }

    @Test
    fun nativePlaybackFailureCannotBeMisreportedAsMicrophoneDenial() = runBlocking {
        val fixture = Fixture()
        val pcm = object : PcmAudioFactory {
            override fun input() = object : PcmAudioFactory.Input {
                override fun start() {}; override fun stop() {}; override fun release() {}
                override fun read(buffer: ByteArray) = 0
            }
            override fun output() = object : PcmAudioFactory.Output {
                override fun start() {}; override fun stop() {}; override fun release() {}; override fun interrupt() {}
                override fun write(buffer: ByteArray, offset: Int, count: Int) = 0
                override fun progress() = PlaybackProgress(0, 0)
            }
        }
        val live = fixture.client(audioFactory = { ManagedLiveAudio(pcm, { true }, playbackStallMs = 50) })
        live.start(); fixture.ready(1); fixture.sockets.single().open()
        withTimeout(2000) { live.isConnected.first { it } }
        fixture.sockets.single().listener.onMessage(fixture.sockets.single(), byteArrayOf(1, 0).toByteString())
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(live.state.value.message.contains("воспроизвести голос"))
        assertEquals("playback_stalled", fixture.timings.single { it.event == "playback_error" }.source)
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun firstPcmIsEnqueuedBeforeWaitingForTheSpeakingUiCallback() = runBlocking {
        val fixture = Fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val live = fixture.client(onState = { if (it.message == "Отвечаю…") { entered.complete(Unit); release.await() } })
        live.start(); fixture.ready(1); fixture.sockets.single().open()
        withTimeout(2000) { live.isConnected.first { it } }
        fixture.sockets.single().listener.onMessage(fixture.sockets.single(), byteArrayOf(1, 0).toByteString())
        withTimeout(2000) { entered.await() }
        assertEquals(1, fixture.audio.single().played.get())
        release.complete(Unit)
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun synchronousPlaybackRejectionReportsAnExactCodeAndReleasesResources() = runBlocking {
        val fixture = Fixture()
        val device = Audio(playFault = "playback_duration_limit")
        val live = fixture.client(audioFactory = { device })
        live.start(); fixture.ready(1); fixture.sockets.single().open()
        withTimeout(2000) { live.isConnected.first { it } }
        fixture.sockets.single().listener.onMessage(fixture.sockets.single(), byteArrayOf(1, 0).toByteString())
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals("playback_duration_limit", fixture.timings.single { it.event == "playback_error" }.source)
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, device.closed.get())
    }

    @Test
    fun manualEosArrivingJustAfterLastPcmStillWaitsForItsAudioDuration() = runBlocking {
        val fixture = Fixture()
        val clock = AtomicLong()
        val live = fixture.client(nanoTime = clock::get)
        live.start(); fixture.ready(1); fixture.capture(1)
        val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        fixture.audio.single().input!!(ByteArray(640))
        withTimeout(2000) { while (socket.binary.isEmpty()) delay(5) }
        delay(10) // Let the worker observe its now-empty queue before EOS is enqueued.
        live.finishUserTurn()
        delay(30)
        assertTrue(socket.texts.none { it.contains("audio_stream_end") })
        clock.set(20_000_000)
        withTimeout(2000) { while (socket.texts.none { it.contains("audio_stream_end") }) delay(5) }
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun initialSpeechAndManualEndSurviveDelayedHandshakeInExactOrder() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); fixture.capture(1)
        val socket = fixture.sockets.single()
        withTimeout(2000) { live.state.first { it.captureStarted } }
        val first = ByteArray(1280) { (it % 127).toByte() }
        val last = byteArrayOf(9, 0)
        fixture.audio.single().input!!(first)
        fixture.audio.single().input!!(last)
        live.finishUserTurn()
        fixture.audio.single().input!!(byteArrayOf(99, 0))
        withTimeout(2000) { live.state.first { it.inputPaused } }
        assertFalse(live.isConnected.value)
        assertTrue(socket.binary.isEmpty()); assertTrue(socket.texts.isEmpty())
        socket.open(ready = false)
        delay(30)
        assertTrue(socket.binary.isEmpty())
        socket.text(readyFrame)
        withTimeout(2000) { while (socket.texts.none { it.contains("audio_stream_end") }) delay(5) }
        assertArrayEquals(first + last, socket.binary.flatMap { it.toByteArray().toList() }.toByteArray())
        assertTrue(socket.wire.last().contains("audio_stream_end"))
        assertEquals(3, socket.wire.count { it == "pcm" })
        assertTrue(fixture.timings.single { it.event == "microphone_started" }.elapsedMs <=
            fixture.timings.single { it.event == "provider_ready" }.elapsedMs)
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun startupOverflowFailsVisiblyWithoutSendingATruncatedTail() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); fixture.capture(1)
        fixture.audio.single().input!!(ByteArray(256000))
        fixture.audio.single().input!!(byteArrayOf(1, 0))
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(live.state.value.message.contains("повторите фразу"))
        assertTrue(fixture.sockets.single().binary.isEmpty())
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, fixture.audio.single().closed.get())
    }

    @Test
    fun expiredStartupIsReleasedEvenIfProviderNeverBecomesReady() = runBlocking {
        val fixture = Fixture()
        val clock = AtomicLong()
        val live = fixture.client(nanoTime = clock::get)
        live.start(); fixture.ready(1); fixture.capture(1)
        fixture.audio.single().input!!(byteArrayOf(1, 0))
        clock.set(10_001_000_000)
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.sockets.single().binary.isEmpty())
        assertEquals(1, fixture.audio.single().closed.get())
    }

    @Test
    fun failedHandshakeNeverReplaysItsBufferedSpeechToANewAttempt() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); fixture.capture(1)
        val old = fixture.sockets.single()
        fixture.audio.single().input!!(byteArrayOf(1, 0))
        old.listener.onFailure(old, java.io.IOException("retry"), null)
        fixture.ready(2); fixture.capture(2)
        val fresh = fixture.sockets[1]; fresh.open()
        withTimeout(2000) { live.isConnected.first { it } }
        fixture.audio[1].input!!(byteArrayOf(2, 0))
        withTimeout(2000) { while (fresh.binary.isEmpty()) delay(5) }
        assertArrayEquals(byteArrayOf(2, 0), fresh.binary.single().toByteArray())
        assertTrue(old.binary.isEmpty())
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.audio.all { it.closed.get() == 1 })
    }

    @Test
    fun incomingAudioWaitingBehindCallbackExpiresWithoutPlayback() = runBlocking {
        val fixture = Fixture()
        val clock = AtomicLong()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val live = fixture.client(nanoTime = clock::get, onEvent = { entered.complete(Unit); release.await() })
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        socket.text(transcript); withTimeout(2000) { entered.await() }
        socket.listener.onMessage(socket, byteArrayOf(1, 0).toByteString())
        clock.set(2_001_000_000)
        release.complete(Unit)
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals(0, fixture.audio.single().played.get())
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun incomingAudioIsLimitedByDurationEvenWithFewLargeFrames() = runBlocking {
        val fixture = Fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val live = fixture.client(onEvent = { entered.complete(Unit); release.await() })
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        socket.text(transcript); withTimeout(2000) { entered.await() }
        socket.listener.onMessage(socket, ByteArray(192002).toByteString())
        release.complete(Unit)
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals(0, fixture.audio.single().played.get())
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun providerReadinessGatesTransmissionAndTimeoutReleasesEarlyCapture() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client(readyTimeoutMs = 100)
        live.start(); fixture.ready(1); fixture.sockets.single().open(ready = false)
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.audio.all { it.closed.get() == 1 })
        assertTrue(fixture.sockets.single().binary.isEmpty())
        assertFalse(live.isConnected.value)
        assertEquals(1, fixture.sockets.size)
        fixture.sockets.single().text(readyFrame)
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.audio.all { it.closed.get() == 1 })
    }

    @Test
    fun manualEndFencesPcmUntilExplicitResumeAndReadinessIsIdempotent() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); val socket = fixture.sockets.single()
        socket.open(ready = false)
        withTimeout(2000) { while (socket.texts.isEmpty()) delay(5) }
        fixture.capture(1)
        assertFalse(live.isConnected.value)
        assertTrue(socket.binary.isEmpty())
        socket.text(readyFrame); socket.text(readyFrame)
        withTimeout(2000) { live.isConnected.first { it } }
        val audio = fixture.audio.single()
        audio.input!!(byteArrayOf(1, 0))
        live.finishUserTurn(); live.finishUserTurn()
        audio.input!!(byteArrayOf(2, 0)) // A native read already in flight cannot cross EOS.
        withTimeout(2000) { live.state.first { it.inputPaused } }
        withTimeout(2000) { while (socket.texts.none { it.contains("audio_stream_end") }) delay(5) }
        assertEquals(listOf(false), audio.inputModes.toList())
        assertEquals(1, socket.binary.size)
        assertEquals(1, socket.texts.count { it.contains("audio_stream_end") })
        live.resumeUserTurn(); live.resumeUserTurn()
        audio.input!!(byteArrayOf(3, 0))
        withTimeout(2000) { live.state.first { !it.inputPaused } }
        withTimeout(2000) { while (socket.binary.size < 2) delay(5) }
        assertEquals(listOf(false, true), audio.inputModes.toList())
        assertEquals(2, socket.binary.size)
        assertEquals(1, fixture.timings.count { it.event == "provider_ready" })
        assertEquals(1, fixture.timings.count { it.event == "manual_input_end" })
        assertEquals(2, fixture.timings.single { it.event == "input_resume_requested" }.turn)
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun blockedSocketCannotAccumulateMoreThanOneSecondOfMicrophonePcm() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        socket.queued = 31000
        fixture.audio.single().input!!(ByteArray(3200))
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(socket.binary.isEmpty())
        assertTrue(live.state.value.message.contains("не успевает"))
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun interruptionBypassesSuspendedTranscriptAndDiscardsOlderQueuedPcm() = runBlocking {
        val fixture = Fixture()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val live = fixture.client(onEvent = { entered.complete(Unit); release.await() })
        live.start(); fixture.ready(1); val socket = fixture.sockets.single(); socket.open()
        withTimeout(2000) { live.isConnected.first { it } }
        socket.text(transcript); withTimeout(2000) { entered.await() }
        socket.listener.onMessage(socket, byteArrayOf(1, 0).toByteString())
        socket.text("""{"type":"transcript","source":"assistant","text":"","interrupted":true}""")
        assertEquals(1, fixture.audio.single().interrupted.get())
        release.complete(Unit)
        socket.text("""{"type":"turn_state","state":"complete","source":"provider"}""")
        withTimeout(2000) { while (fixture.timings.none { it.event == "model_turn_complete" }) delay(5) }
        assertEquals(0, fixture.audio.single().played.get())
        live.close(); withTimeout(2000) { live.awaitClosed() }
    }

    @Test
    fun receivingToolsBeforeReadinessCannotRunAnAction() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client()
        live.start(); fixture.ready(1); fixture.sockets.single().open(ready = false)
        fixture.sockets.single().text("""{"type":"tool_result","call_id":"fake","name":"create_task","ok":true,"result":{}}""")
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertTrue(fixture.received.isEmpty())
        live.close(); withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.audio.all { it.closed.get() == 1 })
        assertTrue(fixture.sockets.single().binary.isEmpty())
    }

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
        fixture.capture(1)
        live.close()
        socket.open()
        socket.text(transcript)
        socket.listener.onMessage(socket, byteArrayOf(1, 0).toByteString())
        socket.listener.onFailure(socket, java.io.IOException("late"), null)
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, socket.cancelled.get())
        assertEquals(1, fixture.audio.single().closed.get())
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
            fixture.capture(1)
            live.close()
            fixture.sockets.single().open()
        } finally { returned.countDown() }
        withTimeout(2000) { live.awaitClosed() }
        assertEquals(1, fixture.sockets.single().cancelled.get())
        assertEquals(1, fixture.audio.single().closed.get())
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
    fun rejectedCapabilityFrameReleasesCaptureAndRetriesWithoutSendingAudio() = runBlocking {
        val fixture = Fixture()
        val live = fixture.client(retries = listOf(1))
        live.start(); fixture.ready(1)
        fixture.capture(1)
        fixture.sockets[0].acceptControl = false
        fixture.sockets[0].open()
        fixture.ready(2)
        fixture.capture(2)
        fixture.sockets[1].acceptControl = false
        fixture.sockets[1].open()
        withTimeout(2000) { live.state.first { it.phase == LiveConnectionState.Phase.ERROR } }
        assertEquals(2, fixture.sockets.size)
        assertFalse(live.state.value.message.contains("микрофон", ignoreCase = true))
        live.close()
        withTimeout(2000) { live.awaitClosed() }
        assertTrue(fixture.audio.all { it.closed.get() == 1 })
        assertTrue(fixture.sockets.all { it.binary.isEmpty() })
    }

    private class Fixture {
        val sockets = CopyOnWriteArrayList<Socket>()
        val audio = CopyOnWriteArrayList<Audio>()
        val received = CopyOnWriteArrayList<LiveEvent>()
        val states = CopyOnWriteArrayList<LiveConnectionState>()
        val timings = CopyOnWriteArrayList<LiveTimingEvent>()
        var socketReturn: CountDownLatch? = null
        fun client(audioFactory: () -> LiveAudioDevice = { Audio().also(audio::add) },
            retries: List<Long> = listOf(1), readyTimeoutMs: Long = 15000, nanoTime: () -> Long = System::nanoTime,
            onState: suspend (LiveConnectionState) -> Unit = {},
            onEvent: suspend (LiveEvent) -> Unit = { received.add(it); Unit }) =
            GeminiLiveAudioClient("http://localhost", "fake-token", LiveCallbacks(onEvent, { states.add(it); onState(it) }, { timings.add(it); Unit }), audioFactory,
                WebSocket.Factory { request, listener -> Socket(request, listener).also {
                    sockets.add(it); check(socketReturn?.await(3, TimeUnit.SECONDS) != false)
                } }, retries, closeTimeoutMs = 30, readyTimeoutMs = readyTimeoutMs, nanoTime = nanoTime)
        suspend fun ready(count: Int) = withTimeout(2000) { while (sockets.size < count) delay(5) }
        suspend fun capture(count: Int) = withTimeout(2000) { while (audio.size < count || audio[count - 1].input == null) delay(5) }
    }

    private class Audio(private val blockStart: Boolean = false, private val blockPlay: Boolean = false, private val playFault: String? = null, private val inputFault: String? = null) : LiveAudioDevice {
        val started = AtomicInteger()
        val closed = AtomicInteger()
        val played = AtomicInteger()
        val interrupted = AtomicInteger()
        val inputModes = CopyOnWriteArrayList<Boolean>()
        val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)
        @Volatile var input: ((ByteArray) -> Unit)? = null
        override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) {
            started.incrementAndGet(); input = onInput
            if (inputFault != null) onFailure()
            if (blockStart) { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)) }
        }
        override fun play(pcm: ByteArray) {
            played.incrementAndGet()
            playFault?.let { throw AudioPlaybackException(it) }
            if (blockPlay) { entered.countDown(); check(release.await(3, TimeUnit.SECONDS)) }
        }
        override fun interruptPlayback() { interrupted.incrementAndGet() }
        override fun setInputEnabled(enabled: Boolean) { inputModes.add(enabled) }
        override fun inputFailureReason(): String? = inputFault
        override fun close() { closed.incrementAndGet(); release.countDown() }
    }

    private class Socket(private val req: Request, val listener: WebSocketListener) : WebSocket {
        val cancelled = AtomicInteger()
        val binary = CopyOnWriteArrayList<ByteString>()
        val texts = CopyOnWriteArrayList<String>()
        val wire = CopyOnWriteArrayList<String>()
        var acceptControl = true
        var queued = 0L
        override fun request() = req
        override fun queueSize() = queued
        override fun send(text: String): Boolean { texts.add(text); wire.add(text); return acceptControl }
        override fun send(bytes: ByteString): Boolean { binary.add(bytes); wire.add("pcm"); return true }
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled.incrementAndGet() }
        fun open(ready: Boolean = true) {
            listener.onOpen(this, Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(101).message("Upgrade").build())
            if (ready) text("""{"type":"session_ready","protocol":1,"setup_ms":10}""")
        }
        fun text(text: String) { listener.onMessage(this, text) }
    }

    companion object {
        private const val transcript = """{"type":"transcript","source":"assistant","text":"Поздний ответ"}"""
        private const val readyFrame = """{"type":"session_ready","protocol":1,"setup_ms":10}"""
    }
}

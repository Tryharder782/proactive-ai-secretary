package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ManagedLiveAudioTest {
    @Test
    fun systemSilencedInputIsNeverForwardedAndFailsWithAnExplicitPolicyCode() = runBlocking {
        val factory = Factory()
        factory.input.silenced.set(true)
        val captured = AtomicInteger()
        val failures = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true }, captureSilenceGraceMs = 20)
        audio.start({ captured.incrementAndGet() }, { failures.incrementAndGet() })
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, captured.get()); assertEquals(1, failures.get())
        assertEquals("input_silenced", audio.inputFailureReason())
        assertEquals(1L, factory.input.ioEntered.count)
    }

    @Test
    fun aBriefPolicyTransitionCanRecoverWithoutSendingSilencedFrames() = runBlocking {
        val factory = Factory()
        factory.input.silenced.set(true)
        factory.input.ioGate = CountDownLatch(0)
        val captured = AtomicInteger()
        val failures = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({ captured.incrementAndGet() }, { failures.incrementAndGet() })
        delay(30); assertEquals(0, captured.get())
        factory.input.silenced.set(false)
        withTimeout(2000) { while (captured.get() == 0) delay(5) }
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, failures.get()); assertNull(audio.inputFailureReason())
    }

    @Test
    fun previousFourSecondBudgetRejectsTheSameNormalProviderBurst() = runBlocking {
        val factory = Factory()
        factory.out.ioGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true }, maxQueuedAudioMs = 4000)
        audio.start({}, {})
        audio.play(ByteArray(28800))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        try {
            repeat(10) { audio.play(ByteArray(28368)) }
            fail("Expected the previous limit to reject the 6.51s burst")
        } catch (error: AudioPlaybackException) {
            assertEquals("playback_duration_limit", error.reason)
        } finally {
            audio.close(); withTimeout(2000) { audio.awaitClosed() }
        }
    }

    @Test
    fun normalSixSecondProviderBurstWaitsForPlaybackInsteadOfAbortingAtFourSeconds() = runBlocking {
        val factory = Factory()
        factory.out.ioGate = CountDownLatch(1)
        factory.out.head = AtomicLong()
        val failures = AtomicInteger()
        val events = CopyOnWriteArrayList<AudioOutputEvent>()
        val audio = ManagedLiveAudio(factory, { true })
        audio.setOutputObserver { events.add(it) }
        audio.start({}, { failures.incrementAndGet() })
        audio.play(ByteArray(28800))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        repeat(10) { audio.play(ByteArray(28368)) } // 312480 bytes total, matching the real 6.51s probe.
        assertEquals(0, failures.get())
        factory.out.ioGate!!.countDown()
        withTimeout(3000) { while (factory.out.written.size != 312480) delay(5) }
        factory.out.head!!.set(156240)
        withTimeout(2000) { while (!audio.isPlaybackIdle()) delay(5) }
        assertTrue(events.none { it.kind == AudioOutputEvent.Kind.FAILED })
        assertTrue(events.any { it.kind == AudioOutputEvent.Kind.FIRST_RENDER })
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
    }

    @Test
    fun aLongBufferedReplyIsStillDiscardedImmediatelyOnInterruption() = runBlocking {
        val factory = Factory()
        factory.out.partial = true
        factory.out.ioGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({}, {})
        audio.play(ByteArray(28800))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        repeat(10) { audio.play(ByteArray(28368)) }
        audio.interruptPlayback()
        factory.out.ioGate!!.countDown()
        audio.play(byteArrayOf(9, 0))
        withTimeout(2000) { while (factory.out.written.size < 2) delay(5) }
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
        assertArrayEquals(byteArrayOf(9, 0), factory.out.written.toByteArray())
        assertEquals(1, factory.out.interrupted.get())
    }

    @Test
    fun aStalledNativeOutputFailsPromptlyWithItsOwnDiagnosticCode() = runBlocking {
        val factory = Factory()
        factory.out.zeroWrites = true
        factory.out.head = AtomicLong()
        val clock = AtomicLong()
        val failures = AtomicInteger()
        val events = CopyOnWriteArrayList<AudioOutputEvent>()
        val audio = ManagedLiveAudio(factory, { true }, nanoTime = clock::get)
        audio.setOutputObserver { events.add(it) }
        audio.start({}, { failures.incrementAndGet() })
        audio.play(ByteArray(4800))
        withTimeout(2000) { while (factory.out.writes.get() == 0) delay(5) }
        clock.set(2_501_000_000)
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, failures.get())
        assertEquals("playback_stalled", events.single { it.kind == AudioOutputEvent.Kind.FAILED }.source)
        assertTrue(events.none { it.kind == AudioOutputEvent.Kind.FIRST_RENDER })
        assertEquals(1, factory.out.released.get())
    }

    @Test
    fun pauseStopsNativeCaptureAndFencesAnAlreadyRunningReadUntilResume() = runBlocking {
        val factory = Factory()
        factory.input.ioGate = CountDownLatch(1)
        val captured = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({ captured.incrementAndGet() }, {})
        assertTrue(factory.input.ioEntered.await(2, TimeUnit.SECONDS))
        audio.setInputEnabled(false)
        withTimeout(2000) { while (!factory.input.modes.contains(false)) delay(5) }
        factory.input.ioGate!!.countDown()
        delay(40)
        assertEquals(0, captured.get())
        audio.setInputEnabled(true)
        withTimeout(2000) { while (captured.get() == 0) delay(5) }
        assertTrue(factory.input.modes.last())
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
        val modeCount = factory.input.modes.size
        audio.setInputEnabled(true)
        assertEquals(modeCount, factory.input.modes.size)
        assertEquals(0, factory.input.releasedDuringIo.get())
    }

    @Test
    fun playbackDurationBudgetIncludesPacketCurrentlyBeingWritten() = runBlocking {
        val factory = Factory()
        factory.out.ioGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true }, maxQueuedAudioMs = 100)
        audio.start({}, {})
        audio.play(ByteArray(4800)) // Exactly 100ms, despite being just one queued packet.
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        try { audio.play(byteArrayOf(1, 0)); fail("Expected duration limit") } catch (_: IllegalStateException) { }
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, factory.out.writes.get())
    }

    @Test
    fun delayedPlaybackFailsInsteadOfReadingOutStaleQueuedSpeech() = runBlocking {
        val factory = Factory()
        factory.out.ioGate = CountDownLatch(1)
        val clock = AtomicLong()
        val failures = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true }, maxPacketAgeMs = 100, nanoTime = clock::get)
        audio.start({}, { failures.incrementAndGet() })
        audio.play(byteArrayOf(1, 0))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        audio.play(byteArrayOf(2, 0))
        clock.set(101_000_000)
        factory.out.ioGate!!.countDown()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, failures.get())
        assertArrayEquals(byteArrayOf(1, 0), factory.out.written.toByteArray())
    }

    @Test
    fun writtenBytesAreNotReportedAsRenderedAndDrainWaitsForPlaybackHead() = runBlocking {
        val factory = Factory()
        factory.out.head = AtomicLong()
        val observed = CopyOnWriteArrayList<AudioOutputEvent>()
        val audio = ManagedLiveAudio(factory, { true })
        audio.setOutputObserver(observed::add)
        audio.start({}, {})
        audio.play(byteArrayOf(1, 0, 2, 0))
        withTimeout(2000) { while (observed.none { it.kind == AudioOutputEvent.Kind.FIRST_WRITE }) delay(5) }
        delay(50)
        assertTrue(observed.none { it.kind == AudioOutputEvent.Kind.FIRST_RENDER || it.kind == AudioOutputEvent.Kind.DRAINED })
        assertFalse(audio.isPlaybackIdle())
        factory.out.head!!.set(1)
        withTimeout(2000) { while (observed.none { it.kind == AudioOutputEvent.Kind.FIRST_RENDER }) delay(5) }
        assertFalse(audio.isPlaybackIdle())
        factory.out.head!!.set(2)
        withTimeout(2000) { while (observed.none { it.kind == AudioOutputEvent.Kind.DRAINED }) delay(5) }
        assertTrue(audio.isPlaybackIdle())
        assertEquals("playback_head", observed.single { it.kind == AudioOutputEvent.Kind.FIRST_RENDER }.source)
        audio.close(); withTimeout(2000) { audio.awaitClosed() }
    }

    @Test
    fun closeBeforeStartNeverAcquiresAnything() = runBlocking {
        val factory = Factory()
        val audio = ManagedLiveAudio(factory, { true })
        audio.close(); audio.start({}, {}); audio.close()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, factory.acquired.get())
    }

    @Test
    fun outputAcquiredAfterCloseIsReleasedWithoutStarting() = runBlocking {
        val factory = Factory()
        factory.outputGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true })
        val start = async(Dispatchers.IO) { audio.start({}, {}) }
        assertTrue(factory.outputEntered.await(2, TimeUnit.SECONDS))
        audio.close()
        factory.outputGate!!.countDown()
        start.await()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, factory.out.started.get())
        assertEquals(1, factory.out.released.get())
        assertEquals(1, factory.acquired.get())
    }

    @Test
    fun inputAcquiredAfterCloseNeverStartsAndBothResourcesReleaseOnce() = runBlocking {
        val factory = Factory()
        factory.inputGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true })
        val start = async(Dispatchers.IO) { audio.start({}, {}) }
        assertTrue(factory.inputEntered.await(2, TimeUnit.SECONDS))
        audio.close(); audio.close()
        factory.inputGate!!.countDown()
        start.await()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, factory.input.started.get())
        assertEquals(1, factory.input.released.get())
        assertEquals(1, factory.out.released.get())
    }

    @Test
    fun closeDuringNativeStartWaitsToStopThenReleasesWithoutCapture() = runBlocking {
        val factory = Factory()
        factory.input.startGate = CountDownLatch(1)
        val captured = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true })
        val start = async(Dispatchers.IO) { audio.start({ captured.incrementAndGet() }, {}) }
        assertTrue(factory.input.startEntered.await(2, TimeUnit.SECONDS))
        audio.close()
        assertEquals(0, factory.input.released.get())
        factory.input.startGate!!.countDown()
        start.await()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, captured.get())
        assertEquals(1, factory.input.stopped.get())
        assertEquals(1, factory.input.released.get())
    }

    @Test
    fun blockedReadIsStoppedBeforeReleaseAndCannotDeliverLatePcm() = runBlocking {
        val factory = Factory()
        factory.input.ioGate = CountDownLatch(1)
        val captured = AtomicInteger()
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({ captured.incrementAndGet() }, {})
        assertTrue(factory.input.ioEntered.await(2, TimeUnit.SECONDS))
        audio.close()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(0, captured.get())
        assertEquals(0, factory.input.releasedDuringIo.get())
        assertEquals(1, factory.input.released.get())
    }

    @Test
    fun blockedWriteIsStoppedBeforeReleaseAndQueuedAudioIsDiscarded() = runBlocking {
        val factory = Factory()
        factory.out.ioGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({}, {})
        audio.play(byteArrayOf(1, 0))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        audio.play(byteArrayOf(2, 0))
        audio.close()
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, factory.out.writes.get())
        assertEquals(0, factory.out.releasedDuringIo.get())
        assertEquals(1, factory.out.released.get())
    }

    @Test
    fun partialAndZeroWritesContinueFromExactByteOffset() = runBlocking {
        val factory = Factory()
        factory.out.partial = true
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({}, {})
        val bytes = byteArrayOf(1, 0, 2, 0, 3, 0)
        audio.play(bytes)
        withTimeout(2000) { while (factory.out.written.size < 6) delay(5) }
        audio.close()
        withTimeout(2000) { audio.awaitClosed() }
        assertArrayEquals(bytes, factory.out.written.toByteArray())
        assertEquals(4, factory.out.writes.get())
    }

    @Test
    fun interruptedRemainderIsDiscardedBeforeNextPacket() = runBlocking {
        val factory = Factory()
        factory.out.partial = true
        factory.out.ioGate = CountDownLatch(1)
        val audio = ManagedLiveAudio(factory, { true })
        audio.start({}, {})
        audio.play(byteArrayOf(1, 0, 2, 0))
        assertTrue(factory.out.ioEntered.await(2, TimeUnit.SECONDS))
        audio.interruptPlayback()
        factory.out.ioGate!!.countDown()
        audio.play(byteArrayOf(9, 0))
        withTimeout(2000) { while (factory.out.written.size < 2) delay(5) }
        audio.close()
        withTimeout(2000) { audio.awaitClosed() }
        assertArrayEquals(byteArrayOf(9, 0), factory.out.written.toByteArray())
        assertEquals(1, factory.out.interrupted.get())
    }

    @Test
    fun partialAcquisitionFailureAndPermissionLossReleaseEverything() = runBlocking {
        val factory = Factory()
        factory.input.failStart = true
        val audio = ManagedLiveAudio(factory, { true })
        try { audio.start({}, {}); fail("Expected start failure") } catch (_: IllegalStateException) { }
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, factory.input.released.get())
        assertEquals(1, factory.out.released.get())

        val deniedFactory = Factory()
        val denied = ManagedLiveAudio(deniedFactory, { false })
        try { denied.start({}, {}); fail("Expected permission failure") } catch (_: IllegalStateException) { }
        withTimeout(2000) { denied.awaitClosed() }
        assertEquals(0, deniedFactory.acquired.get())
    }

    @Test
    fun permissionRevocationStopsAudioWithoutWaitingForTheSocketPump() = runBlocking {
        val factory = Factory()
        val allowed = AtomicBoolean(true)
        val failures = AtomicInteger()
        val audio = ManagedLiveAudio(factory, allowed::get)
        audio.start({}, { failures.incrementAndGet() })
        allowed.set(false)
        withTimeout(2000) { audio.awaitClosed() }
        assertEquals(1, failures.get())
        assertEquals(1, factory.input.released.get())
        assertEquals(1, factory.out.released.get())
    }

    private class Factory : PcmAudioFactory {
        val input = Input()
        val out = Output()
        val acquired = AtomicInteger()
        var outputGate: CountDownLatch? = null
        var inputGate: CountDownLatch? = null
        val outputEntered = CountDownLatch(1)
        val inputEntered = CountDownLatch(1)
        override fun input(): PcmAudioFactory.Input {
            acquired.incrementAndGet(); inputEntered.countDown()
            check(inputGate?.await(3, TimeUnit.SECONDS) != false)
            return input
        }
        override fun output(): PcmAudioFactory.Output {
            acquired.incrementAndGet(); outputEntered.countDown()
            check(outputGate?.await(3, TimeUnit.SECONDS) != false)
            return out
        }
    }

    private open class Endpoint : PcmAudioFactory.Endpoint {
        val started = AtomicInteger()
        val stopped = AtomicInteger()
        val released = AtomicInteger()
        val releasedDuringIo = AtomicInteger()
        val inIo = AtomicInteger()
        val ioEntered = CountDownLatch(1)
        val startEntered = CountDownLatch(1)
        var ioGate: CountDownLatch? = null
        var startGate: CountDownLatch? = null
        var failStart = false
        override fun start() {
            startEntered.countDown(); check(startGate?.await(3, TimeUnit.SECONDS) != false)
            if (failStart) error("Start failure")
            started.incrementAndGet()
        }
        override fun stop() { stopped.incrementAndGet(); ioGate?.countDown() }
        override fun release() { if (inIo.get() != 0) releasedDuringIo.incrementAndGet(); released.incrementAndGet() }
        fun io(block: () -> Int): Int {
            inIo.incrementAndGet()
            try { ioEntered.countDown(); check(ioGate?.await(3, TimeUnit.SECONDS) != false); return block() }
            finally { inIo.decrementAndGet() }
        }
    }
    private class Input : Endpoint(), PcmAudioFactory.Input {
        val silenced = AtomicBoolean()
        override fun isSilenced() = silenced.get()
        val modes = CopyOnWriteArrayList<Boolean>()
        override fun setRecordingEnabled(enabled: Boolean) { modes.add(enabled) }
        override fun read(buffer: ByteArray) = io { if (ioGate == null) 0 else { buffer[0] = 1; buffer[1] = 0; 2 } }
    }
    private class Output : Endpoint(), PcmAudioFactory.Output {
        val writes = AtomicInteger()
        val interrupted = AtomicInteger()
        val written = CopyOnWriteArrayList<Byte>()
        var partial = false
        var zeroWrites = false
        var head: AtomicLong? = null
        override fun progress(): PlaybackProgress? = head?.let { PlaybackProgress(it.get(), (written.size / 2L - it.get()).coerceAtLeast(0)) }
        override fun write(buffer: ByteArray, offset: Int, count: Int) = io {
            val call = writes.incrementAndGet()
            val size = if (zeroWrites || (partial && call == 1)) 0 else if (partial) minOf(2, count) else count
            written.addAll(buffer.copyOfRange(offset, offset + size).toList())
            size
        }
        override fun interrupt() { interrupted.incrementAndGet() }
    }
}

package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

class ManagedLiveAudioTest {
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
        override fun read(buffer: ByteArray) = io { if (ioGate == null) 0 else { buffer[0] = 1; buffer[1] = 0; 2 } }
    }
    private class Output : Endpoint(), PcmAudioFactory.Output {
        val writes = AtomicInteger()
        val interrupted = AtomicInteger()
        val written = CopyOnWriteArrayList<Byte>()
        var partial = false
        override fun write(buffer: ByteArray, offset: Int, count: Int) = io {
            val call = writes.incrementAndGet()
            val size = if (partial && call == 1) 0 else if (partial) minOf(2, count) else count
            written.addAll(buffer.copyOfRange(offset, offset + size).toList())
            size
        }
        override fun interrupt() { interrupted.incrementAndGet() }
    }
}

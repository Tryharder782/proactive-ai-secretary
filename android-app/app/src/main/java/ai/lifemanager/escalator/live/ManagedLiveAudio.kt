package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Owns partially acquired audio and bounded PCM queues independently of the WebSocket event pump. */
class ManagedLiveAudio(
    private val factory: PcmAudioFactory,
    private val recordingAllowed: () -> Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.IO
) : LiveAudioDevice {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ended = false
    private var startRequested = false
    private val acquired = mutableListOf<PcmResource<out PcmAudioFactory.Endpoint>>()
    private val startFinished = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    private val packets = Channel<Packet>(512)
    private val playbackEpoch = AtomicLong()
    private val failed = AtomicBoolean()
    private var failure: () -> Unit = {}

    override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) {
        synchronized(lock) { if (ended || startRequested) return; startRequested = true; failure = onFailure }
        try {
            check(recordingAllowed()) { "Microphone permission or visibility unavailable" }
            val output = resource(factory.output())
            if (!active() || !output.start()) return
            val input = resource(factory.input())
            if (!active()) return
            check(recordingAllowed()) { "Microphone permission or visibility unavailable" }
            if (!input.start()) return
            scope.launch {
                try {
                    val buffer = ByteArray(3200) // 100ms of signed 16-bit 16kHz mono PCM; never a WAV header.
                    while (isActive && active()) {
                        if (!recordingAllowed()) { fail(); break }
                        val read = input.use { it.read(buffer) } ?: break
                        check(read in 0..buffer.size && read % 2 == 0) { "Audio input unavailable" }
                        if (read == 0) delay(10)
                        else synchronized(lock) { if (!ended && recordingAllowed()) onInput(buffer.copyOf(read)) }
                    }
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { fail() }
            }
            scope.launch {
                var flushed = 0L
                try {
                    for (packet in packets) {
                        if (packet.epoch != playbackEpoch.get()) continue
                        if (flushed != packet.epoch) { output.use { it.interrupt() }; flushed = packet.epoch }
                        var offset = 0
                        while (isActive && active() && offset < packet.bytes.size && packet.epoch == playbackEpoch.get()) {
                            val written = output.use { it.write(packet.bytes, offset, packet.bytes.size - offset) } ?: break
                            check(written in 0..(packet.bytes.size - offset) && written % 2 == 0) { "Audio output unavailable" }
                            if (written == 0) delay(5) else offset += written
                        }
                    }
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { fail() }
            }
        } catch (error: Exception) { close(); throw error }
        finally { startFinished.complete(Unit) }
    }

    private fun <T : PcmAudioFactory.Endpoint> resource(endpoint: T): PcmResource<T> {
        val owned = PcmResource(endpoint) { block -> cleanup.launch { block() }; Unit }
        val stop = synchronized(lock) { acquired.add(owned); ended }
        if (stop) owned.close()
        return owned
    }

    private fun active() = synchronized(lock) { !ended }
    private fun fail() = synchronized(lock) {
        if (!ended && failed.compareAndSet(false, true)) try { failure() } finally { close() }
    }

    override fun play(pcm: ByteArray) {
        require(pcm.size % 2 == 0)
        synchronized(lock) {
            if (ended) return
            check(packets.trySend(Packet(playbackEpoch.get(), pcm.copyOf())).isSuccess) { "Audio playback queue full" }
        }
    }

    override fun interruptPlayback() {
        synchronized(lock) {
            if (ended) return
            val epoch = playbackEpoch.incrementAndGet()
            while (packets.tryReceive().isSuccess) Unit
            packets.trySend(Packet(epoch, byteArrayOf()))
        }
    }

    override fun close() {
        val resources = synchronized(lock) {
            if (ended) return
            ended = true
            if (!startRequested) startFinished.complete(Unit)
            acquired.toList()
        }
        packets.cancel()
        scope.cancel()
        resources.forEach { it.close() }
        cleanup.launch {
            try {
                startFinished.await()
                val all = synchronized(lock) { acquired.toList() }
                all.forEach { it.close() }
                all.forEach { it.closed.await() }
                scope.coroutineContext.job.join()
            } finally { closed.complete(Unit); cleanup.cancel() }
        }
    }

    override suspend fun awaitClosed() { closed.await() }
    private data class Packet(val epoch: Long, val bytes: ByteArray)
}

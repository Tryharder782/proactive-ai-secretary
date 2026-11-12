package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Owns partially acquired audio and bounded PCM queues independently of the WebSocket event pump. */
class ManagedLiveAudio(
    private val factory: PcmAudioFactory,
    private val recordingAllowed: () -> Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxQueuedAudioMs: Long = 30000,
    private val maxPacketAgeMs: Long = 32000,
    private val nanoTime: () -> Long = System::nanoTime,
    private val playbackStallMs: Long = 2500,
    private val captureSilenceGraceMs: Long = 500
) : LiveAudioDevice {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var ended = false
    private var startRequested = false
    private val acquired = mutableListOf<PcmResource<out PcmAudioFactory.Endpoint>>()
    private val startFinished = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    private val packets = Channel<Packet>(1600)
    private val playbackEpoch = AtomicLong()
    private val failed = AtomicBoolean()
    private var failure: () -> Unit = {}
    private var inputEnabled = true
    private var captureReady = false
    private var inputEpoch = 0L
    private var inputResource: PcmResource<PcmAudioFactory.Input>? = null
    private val inputTransitions = Mutex()
    private var queuedBytes = 0L
    private var busy = false
    private var wrote = false
    private var rendered = false
    private var renderBaseline = 0L
    private var lastProgressNs = 0L
    private var lastProgressHead: Long? = null
    private var hasPlaybackHead = false
    @Volatile private var inputFault: String? = null
    @Volatile private var outputObserver: (AudioOutputEvent) -> Unit = {}

    override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) {
        synchronized(lock) { if (ended || startRequested) return; startRequested = true; failure = onFailure }
        try {
            check(recordingAllowed()) { "Microphone permission or visibility unavailable" }
            val output = resource(factory.output())
            if (!active() || !output.start()) return
            val input = resource(factory.input())
            synchronized(lock) { inputResource = input }
            if (!active()) return
            check(recordingAllowed()) { "Microphone permission or visibility unavailable" }
            if (!input.start()) return
            updateRecording()
            scope.launch {
                try {
                    val buffer = ByteArray(640) // 20ms of signed 16-bit 16kHz mono PCM; never a WAV header.
                    var silencedSince: Long? = null
                    while (isActive && active()) {
                        if (!recordingAllowed()) { fail(); break }
                        val epoch = synchronized(lock) { if (inputEnabled && captureReady) inputEpoch else null }
                        if (epoch == null) { delay(10); continue }
                        if (input.use { it.isSilenced() } == true) {
                            val now = nanoTime()
                            if (silencedSince == null) silencedSince = now
                            if ((now - silencedSince) / 1_000_000 > captureSilenceGraceMs) throw AudioCaptureException("input_silenced")
                            delay(10); continue
                        }
                        silencedSince = null
                        val read = input.use { it.read(buffer) } ?: break
                        if (synchronized(lock) { ended || epoch != inputEpoch || !captureReady }) continue
                        check(read in 0..buffer.size && read % 2 == 0) { "Audio input unavailable" }
                        if (read == 0) delay(10)
                        else synchronized(lock) { if (!ended && inputEnabled && epoch == inputEpoch && recordingAllowed()) onInput(buffer.copyOf(read)) }
                    }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) { inputFault = (error as? AudioCaptureException)?.reason ?: "native_read_failed"; fail() }
            }
            scope.launch {
                var flushed = 0L
                try {
                    for (packet in packets) {
                        if (packet.epoch != playbackEpoch.get()) continue
                        if (flushed != packet.epoch) { output.use { it.interrupt() }; flushed = packet.epoch }
                        var offset = 0
                        while (isActive && active() && offset < packet.bytes.size && packet.epoch == playbackEpoch.get()) {
                            if ((nanoTime() - packet.createdNs) / 1_000_000 > maxPacketAgeMs) throw AudioPlaybackException("playback_age_limit")
                            val baseline = if (synchronized(lock) { !wrote }) output.use { it.progress()?.renderedFrames } else null
                            val written = output.use { it.write(packet.bytes, offset, packet.bytes.size - offset) } ?: break
                            if (written !in 0..(packet.bytes.size - offset) || written % 2 != 0) throw AudioPlaybackException("native_write_failed")
                            if (written == 0) delay(5) else {
                                offset += written
                                val first = synchronized(lock) {
                                    if (packet.epoch != playbackEpoch.get()) false else {
                                        queuedBytes = (queuedBytes - written).coerceAtLeast(0)
                                        if (!hasPlaybackHead) lastProgressNs = nanoTime()
                                        if (wrote) false else { wrote = true; renderBaseline = baseline ?: 0; true }
                                    }
                                }
                                if (first) emitOutput(AudioOutputEvent.Kind.FIRST_WRITE, "write_accepted")
                            }
                        }
                    }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    emitOutput(AudioOutputEvent.Kind.FAILED, (error as? AudioPlaybackException)?.reason ?: "native_write_failed")
                    fail()
                }
            }
            scope.launch {
                try {
                    while (isActive && active()) {
                        delay(20)
                        val epoch = playbackEpoch.get()
                        if (!synchronized(lock) { busy }) continue
                        val progress = output.use { it.progress() }
                        val notifications = synchronized(lock) {
                            if (ended || epoch != playbackEpoch.get() || !busy) emptyList() else buildList {
                                val now = nanoTime()
                                if (progress != null) {
                                    hasPlaybackHead = true
                                    if (progress.renderedFrames > (lastProgressHead ?: renderBaseline)) lastProgressNs = now
                                    lastProgressHead = progress.renderedFrames
                                }
                                if ((now - lastProgressNs) / 1_000_000 > playbackStallMs &&
                                    (queuedBytes > 0 || (progress?.pendingFrames ?: 0) > 0)) throw AudioPlaybackException("playback_stalled")
                                if (!wrote) return@buildList
                                if (progress != null && !rendered && progress.renderedFrames > renderBaseline) {
                                    rendered = true; add(AudioOutputEvent.Kind.FIRST_RENDER to "playback_head")
                                }
                                if (queuedBytes == 0L && (progress == null || progress.pendingFrames == 0L)) {
                                    busy = false; add(AudioOutputEvent.Kind.DRAINED to if (progress == null) "write_accepted" else "playback_head")
                                }
                            }
                        }
                        notifications.forEach { (kind, source) -> emitOutput(kind, source) }
                    }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    emitOutput(AudioOutputEvent.Kind.FAILED, (error as? AudioPlaybackException)?.reason ?: "native_progress_failed")
                    fail()
                }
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
        if (pcm.size % 2 != 0) throw AudioPlaybackException("unaligned_pcm")
        synchronized(lock) {
            if (ended) return
            if (queuedBytes + pcm.size > maxQueuedAudioMs * 48) throw AudioPlaybackException("playback_duration_limit")
            if (!busy && pcm.isNotEmpty()) {
                busy = true; wrote = false; rendered = false
                lastProgressNs = nanoTime(); lastProgressHead = null
            }
            queuedBytes += pcm.size
            if (packets.trySend(Packet(playbackEpoch.get(), pcm.copyOf(), nanoTime())).isFailure) {
                queuedBytes -= pcm.size
                throw AudioPlaybackException("playback_packet_limit")
            }
        }
    }

    override fun interruptPlayback() {
        synchronized(lock) {
            if (ended) return
            val epoch = playbackEpoch.incrementAndGet()
            while (packets.tryReceive().isSuccess) Unit
            queuedBytes = 0; busy = false; wrote = false; rendered = false
            packets.trySend(Packet(epoch, byteArrayOf(), nanoTime()))
        }
    }

    override fun setInputEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (ended || inputEnabled == enabled) return
            inputEnabled = enabled; captureReady = false; inputEpoch++
        }
        updateRecording()
    }

    private fun updateRecording() {
        scope.launch {
            try {
                inputTransitions.withLock {
                    val state = synchronized(lock) { Triple(inputResource, inputEnabled && !ended, inputEpoch) }
                    val changed = state.first?.use { it.setRecordingEnabled(state.second); true } == true
                    synchronized(lock) { if (!ended && state.third == inputEpoch) captureReady = changed && state.second }
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { fail() }
        }
    }

    override fun setOutputObserver(observer: (AudioOutputEvent) -> Unit) { outputObserver = observer }
    override fun isPlaybackIdle(): Boolean = synchronized(lock) { !busy }
    override fun inputFailureReason(): String? = inputFault
    private fun emitOutput(kind: AudioOutputEvent.Kind, source: String) {
        if (active()) runCatching { outputObserver(AudioOutputEvent(kind, nanoTime(), source)) }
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
    private data class Packet(val epoch: Long, val bytes: ByteArray, val createdNs: Long)
}

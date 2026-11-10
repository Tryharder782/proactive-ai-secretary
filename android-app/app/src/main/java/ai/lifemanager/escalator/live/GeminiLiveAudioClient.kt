@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.encodeToString
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// =============================================================================
// 1. BIDIRECTIONAL REAL-TIME AUDIO ENGINE (`gemini-3.8-live` WebSocket Client)
//    Streams 16kHz PCM Mono microphone input & plays back 24kHz PCM AI voice
// =============================================================================

class GeminiLiveAudioClient(
    private val backendWsUrl: String,
    private val deviceToken: String,
    private val callbacks: LiveCallbacks,
    private val audioFactory: () -> LiveAudioDevice,
    private val socketFactory: WebSocket.Factory = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
    private val retryDelaysMs: List<Long> = listOf(1000, 2000, 4000),
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val closeTimeoutMs: Long = 1000
) : LiveConnection {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = CompletableDeferred<Unit>()
    private val events = Channel<Signal>(512)
    private val connected = MutableStateFlow(false)
    val isConnected = connected.asStateFlow()
    private val connectionState = MutableStateFlow(stopped())
    val state = connectionState.asStateFlow()
    private var started = false
    private var terminal = false
    private var attempt: Attempt? = null
    private val attempts = mutableListOf<Attempt>()
    private var processor: Job? = null
    private var retryJob: Job? = null
    private var retries = 0

    override fun start() {
        val job = synchronized(lock) {
            if (started || terminal) return
            started = true
            scope.launch(start = CoroutineStart.LAZY) { process() }.also { processor = it }
        }
        job.invokeOnCompletion {
            val all = synchronized(lock) { terminal = true; connected.value = false; attempts.toList() }
            events.cancel()
            retryJob?.cancel()
            all.forEach { it.close(false) }
            cleanup.launch {
                try { all.forEach { it.awaitClosed() } } finally { closed.complete(Unit); cleanup.cancel() }
            }
            scope.cancel()
        }
        job.start()
    }

    private suspend fun process() {
        try {
            currentCoroutineContext().ensureActive()
            connect(false)
            for (signal in events) {
                currentCoroutineContext().ensureActive()
                if (!current(signal.attempt, signal is Signal.Retry)) continue
                when (signal) {
                    is Signal.Open -> {
                        if (!signal.attempt.opened.compareAndSet(false, true)) continue
                        try {
                            if (!signal.attempt.sendControl("{\"type\":\"client_capabilities\",\"device_receipts\":1}")) {
                                lost(signal.attempt, null)
                                continue
                            }
                            val audio = OwnedAudio(audioFactory())
                            if (!signal.attempt.install(audio)) { audio.close(); continue }
                            if (!current(signal.attempt)) continue
                            audio.device.start({ pcm ->
                                synchronized(lock) {
                                    if (isCurrent(signal.attempt) && !signal.attempt.send(pcm)) offer(Signal.Failed(signal.attempt, null))
                                }
                            }, { offer(Signal.AudioFailed(signal.attempt)) })
                            publish(signal.attempt, LiveConnectionState.Phase.CONNECTED, "Микрофон включён — можно говорить")
                        } catch (error: CancellationException) { throw error }
                        catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Не удалось включить микрофон. Проверьте разрешение и вернитесь в приложение.") }
                    }
                    is Signal.Text -> {
                        val event = try { LiveProtocol.decode(signal.text) } catch (_: Exception) {
                            end(LiveConnectionState.Phase.ERROR, "Некорректный ответ голосового сервера. Подключитесь снова.")
                            continue
                        }
                        if (event is LiveEvent.Transcript && event.interrupted) signal.attempt.audio()?.device?.interruptPlayback()
                        currentCoroutineContext().ensureActive()
                        if (!current(signal.attempt)) continue
                        callbacks.onEvent(event)
                        when (event) {
                            is LiveEvent.Error -> end(LiveConnectionState.Phase.ERROR, event.message.take(500))
                            is LiveEvent.SessionEnd -> end(LiveConnectionState.Phase.ENDED,
                                if (event.reason == "tool_round_limit") "Лимит команд исчерпан. Начните новый разговор." else "Голосовой сеанс завершён. Можно подключиться снова.")
                            else -> Unit
                        }
                    }
                    is Signal.Bytes -> try { signal.attempt.audio()?.device?.play(signal.bytes) }
                        catch (error: CancellationException) { throw error }
                        catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Не удалось воспроизвести голос. Подключитесь снова.") }
                    is Signal.AudioFailed -> end(LiveConnectionState.Phase.ERROR, "Микрофон недоступен. Проверьте разрешение и подключитесь снова.")
                    is Signal.Failed -> lost(signal.attempt, signal.status)
                    is Signal.Closed -> if (signal.code in setOf(1000, 1008))
                        end(LiveConnectionState.Phase.ENDED, "Голосовой сеанс завершён. Можно подключиться снова.") else lost(signal.attempt, null)
                    is Signal.Retry -> connect(true)
                    is Signal.Overflow -> end(LiveConnectionState.Phase.ERROR, "Связь не успевает передавать данные. Подключитесь снова.")
                }
                if (synchronized(lock) { terminal }) break
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Подключитесь снова.") }
    }

    fun startFullDuplexStream() = start()

    private suspend fun connect(retry: Boolean) {
        val next = synchronized(lock) {
            if (terminal) return
            Attempt().also { attempt = it; attempts.add(it) }
        }
        publish(next, if (retry) LiveConnectionState.Phase.RECONNECTING else LiveConnectionState.Phase.CONNECTING,
            if (retry) "Повторное подключение ($retries/${retryDelaysMs.size})…" else "Подключаю голосовую связь…")
        currentCoroutineContext().ensureActive()
        if (!current(next)) return
        val request = Request.Builder().url("${backendWsUrl.trimEnd('/')}/ws/v1/live-voice")
            .header("Authorization", "Bearer $deviceToken").build()
        val socket = socketFactory.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!current(next)) { next.cancelSocket(webSocket); return }
                offer(Signal.Open(next))
            }
            override fun onMessage(webSocket: WebSocket, text: String) { offer(Signal.Text(next, text)) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { offer(Signal.Bytes(next, bytes.toByteArray())) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                offer(Signal.Closed(next, code))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { next.peerClosed.complete(Unit); offer(Signal.Closed(next, code)) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { next.peerClosed.complete(Unit); offer(Signal.Failed(next, response?.code)) }
        })
        next.install(socket)
    }

    private suspend fun lost(old: Attempt, status: Int?) {
        synchronized(lock) { if (!isCurrent(old)) return; connected.value = false }
        old.close(false)
        if (status in setOf(401, 403)) end(LiveConnectionState.Phase.ERROR, "Сервер отклонил доступ. Проверьте токен устройства.")
        else if (status != null && status in 400..499 && status !in setOf(408, 429))
            end(LiveConnectionState.Phase.ERROR, "Голосовой сервер отклонил подключение (HTTP $status).")
        else if (retries >= retryDelaysMs.size) end(LiveConnectionState.Phase.ERROR, "Связь потеряна. Автоматические попытки закончились; проверьте интернет и подключитесь снова.")
        else {
            val delayMs = retryDelaysMs[retries++]
            publish(old, LiveConnectionState.Phase.RECONNECTING, "Связь потеряна. Повторное подключение ($retries/${retryDelaysMs.size})…", allowClosedAttempt = true)
            retryJob = scope.launch { delay(delayMs); offer(Signal.Retry(old), allowClosedAttempt = true) }
        }
    }

    private suspend fun publish(owner: Attempt, phase: LiveConnectionState.Phase, message: String, allowClosedAttempt: Boolean = false) {
        val update = synchronized(lock) {
            if (!isCurrent(owner, allowClosedAttempt)) return
            LiveConnectionState(phase, message).also { connectionState.value = it; connected.value = phase == LiveConnectionState.Phase.CONNECTED }
        }
        currentCoroutineContext().ensureActive()
        callbacks.onState(update)
    }

    private suspend fun end(phase: LiveConnectionState.Phase, message: String) {
        val update = synchronized(lock) {
            if (terminal) return
            terminal = true
            connected.value = false
            LiveConnectionState(phase, message.ifBlank { "Голосовой сеанс завершён." }).also { connectionState.value = it }
        }
        attempt?.close(true)
        retryJob?.cancel()
        events.close()
        callbacks.onState(update)
    }

    private fun isCurrent(owner: Attempt, allowClosed: Boolean = false) = !terminal && attempt === owner && (allowClosed || !owner.isClosed())
    private fun current(owner: Attempt, allowClosed: Boolean = false) = synchronized(lock) { isCurrent(owner, allowClosed) }

    private fun offer(signal: Signal, allowClosedAttempt: Boolean = false) {
        synchronized(lock) {
            if (!isCurrent(signal.attempt, allowClosedAttempt)) return
            if (events.trySend(signal).isFailure) {
                // Replace queued data with one terminal error; never let overflow strand the actor.
                while (events.tryReceive().isSuccess) Unit
                events.trySend(Signal.Overflow(signal.attempt))
            }
        }
    }

    override fun finishUserTurn() {
        synchronized(lock) {
            val currentAttempt = attempt
            if (currentAttempt != null && isCurrent(currentAttempt)) {
                currentAttempt.sendAudioStreamEnd()
            }
        }
    }

    override fun sendDeviceReceipt(receipt: DeviceEffectReceipt) {
        val text = BackendJson.format.encodeToString(receipt)
        synchronized(lock) {
            val currentAttempt = attempt
            if (currentAttempt != null && isCurrent(currentAttempt)) currentAttempt.sendControl(text)
        }
    }

    override fun close() {
        val owner: Attempt?
        val job: Job?
        synchronized(lock) {
            if (!terminal) { terminal = true; connected.value = false; connectionState.value = stopped() }
            owner = attempt
            job = processor
            events.cancel()
        }
        owner?.close(true)
        retryJob?.cancel()
        job?.cancel()
        scope.cancel()
        if (job == null) { cleanup.cancel(); closed.complete(Unit) }
    }

    internal suspend fun awaitClosed() { closed.await() }
    fun stopFullDuplexStream() = close()
    private fun stopped() = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")

    private class OwnedAudio(val device: LiveAudioDevice) {
        private val closed = AtomicBoolean()
        fun close() { if (closed.compareAndSet(false, true)) runCatching { device.close() } }
    }

    private inner class Attempt {
        private val guard = Any()
        private var ended = false
        private var socket: WebSocket? = null
        private var audio: OwnedAudio? = null
        private var socketCancelled = false
        private var closeJob: Job? = null
        private val disposed = CompletableDeferred<Unit>()
        val opened = AtomicBoolean()
        val peerClosed = CompletableDeferred<Unit>()
        fun isClosed() = synchronized(guard) { ended }
        fun audio() = synchronized(guard) { if (ended) null else audio }
        fun install(device: OwnedAudio): Boolean = synchronized(guard) { audio = device; !ended }
        fun install(value: WebSocket) {
            val reject = synchronized(guard) { socket = value; ended }
            if (reject) cancelSocket(value)
        }
        fun send(pcm: ByteArray): Boolean = synchronized(guard) { !ended && socket?.send(pcm.toByteString()) == true }
        fun sendAudioStreamEnd(): Boolean = synchronized(guard) { !ended && opened.get() && socket?.send("{\"type\":\"audio_stream_end\"}") == true }
        fun sendControl(text: String): Boolean = synchronized(guard) { !ended && opened.get() && socket?.send(text) == true }
        fun cancelSocket(value: WebSocket) {
            val cancel = synchronized(guard) { if (socketCancelled) false else { socketCancelled = true; true } }
            if (cancel) value.cancel()
        }
        fun close(graceful: Boolean) {
            val resources = synchronized(guard) {
                if (ended) return
                ended = true
                audio to socket
            }
            try {
                resources.first?.close()
                val value = resources.second ?: return
                if (graceful && opened.get()) {
                    value.send("{\"type\":\"audio_stream_end\"}")
                    value.send("{\"type\":\"session_end\"}")
                    value.close(1000, "Session ended")
                    val job = cleanup.launch {
                        withTimeoutOrNull(closeTimeoutMs) { peerClosed.await() }
                        cancelSocket(value)
                    }
                    synchronized(guard) { closeJob = job }
                } else cancelSocket(value)
            } finally { disposed.complete(Unit) }
        }
        suspend fun awaitClosed() {
            disposed.await()
            val resources = synchronized(guard) { audio to closeJob }
            resources.first?.device?.awaitClosed()
            resources.second?.join()
        }
    }

    private sealed interface Signal {
        val attempt: Attempt
        data class Open(override val attempt: Attempt) : Signal
        data class Text(override val attempt: Attempt, val text: String) : Signal
        data class Bytes(override val attempt: Attempt, val bytes: ByteArray) : Signal
        data class Failed(override val attempt: Attempt, val status: Int?) : Signal
        data class Closed(override val attempt: Attempt, val code: Int) : Signal
        data class AudioFailed(override val attempt: Attempt) : Signal
        data class Retry(override val attempt: Attempt) : Signal
        data class Overflow(override val attempt: Attempt) : Signal
    }
}

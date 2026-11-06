@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.live

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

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
    dispatcher: CoroutineDispatcher = Dispatchers.IO
) : LiveConnection {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val events = Channel<Signal>(64)
    private val connected = MutableStateFlow(false)
    val isConnected = connected.asStateFlow()
    private val connectionState = MutableStateFlow(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен"))
    val state = connectionState.asStateFlow()
    @Volatile private var running = false
    @Volatile private var terminal = false
    @Volatile private var overflow = false
    @Volatile private var epoch = 0L
    private var socket: WebSocket? = null
    private var audio: LiveAudioDevice? = null
    private var retryJob: Job? = null
    private var retries = 0

    @Synchronized
    override fun start() {
        if (running || terminal) return
        running = true
        scope.launch {
            try {
                connect(false)
                for (signal in events) {
                    if (signal is Signal.Stop) break
                    if (!running) continue
                    if (overflow) { end(LiveConnectionState.Phase.ERROR, "Связь не успевает передавать данные. Подключитесь снова."); continue }
                    if (signal.epoch != epoch) continue
                    when (signal) {
                        is Signal.Open -> {
                            try {
                                val device = audioFactory()
                                audio = device
                                device.start({ pcm ->
                                    if (running && signal.epoch == epoch && !signal.socket.send(pcm.toByteString())) offer(Signal.Failed(signal.epoch, null))
                                }, { offer(Signal.AudioFailed(signal.epoch)) })
                                connected.value = true
                                publish(LiveConnectionState.Phase.CONNECTED, "Микрофон включён — можно говорить")
                            } catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Не удалось включить микрофон. Проверьте разрешение и вернитесь в приложение.") }
                        }
                        is Signal.Text -> {
                            val event = try { LiveProtocol.decode(signal.text) } catch (_: Exception) {
                                end(LiveConnectionState.Phase.ERROR, "Некорректный ответ голосового сервера. Подключитесь снова.")
                                continue
                            }
                            if (event is LiveEvent.Transcript && event.interrupted) audio?.interruptPlayback()
                            callbacks.onEvent(event)
                            when (event) {
                                is LiveEvent.Error -> end(LiveConnectionState.Phase.ERROR, event.message.take(500))
                                is LiveEvent.SessionEnd -> end(LiveConnectionState.Phase.ENDED,
                                    if (event.reason == "tool_round_limit") "Лимит команд исчерпан. Начните новый разговор." else "Голосовой сеанс завершён. Можно подключиться снова.")
                                else -> Unit
                            }
                        }
                        is Signal.Bytes -> try { audio?.play(signal.bytes) } catch (_: Exception) {
                            end(LiveConnectionState.Phase.ERROR, "Не удалось воспроизвести голос. Подключитесь снова.")
                        }
                        is Signal.AudioFailed -> end(LiveConnectionState.Phase.ERROR, "Микрофон недоступен. Проверьте разрешение и подключитесь снова.")
                        is Signal.Failed -> lost(signal.status)
                        is Signal.Closed -> if (signal.code in setOf(1000, 1008)) {
                            end(LiveConnectionState.Phase.ENDED, "Голосовой сеанс завершён. Можно подключиться снова.")
                        } else lost(null)
                        is Signal.Retry -> connect(true)
                        is Signal.Stop -> Unit
                    }
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Подключитесь снова.") }
            finally {
                connected.value = false
                runCatching { audio?.close() }
                audio = null
                if (!terminal) socket?.cancel()
                retryJob?.cancel()
                events.close()
                scope.cancel()
            }
        }
    }

    fun startFullDuplexStream() = start()

    private suspend fun connect(retry: Boolean) {
        epoch++
        publish(if (retry) LiveConnectionState.Phase.RECONNECTING else LiveConnectionState.Phase.CONNECTING,
            if (retry) "Повторное подключение ($retries/${retryDelaysMs.size})…" else "Подключаю голосовую связь…")
        if (!running) return
        val attempt = epoch
        val request = Request.Builder().url("${backendWsUrl.trimEnd('/')}/ws/v1/live-voice")
            .header("Authorization", "Bearer $deviceToken").build()
        socket = socketFactory.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { offer(Signal.Open(attempt, webSocket)) }
            override fun onMessage(webSocket: WebSocket, text: String) { offer(Signal.Text(attempt, text)) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { offer(Signal.Bytes(attempt, bytes.toByteArray())) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null); offer(Signal.Closed(attempt, code)) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { offer(Signal.Closed(attempt, code)) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { offer(Signal.Failed(attempt, response?.code)) }
        })
    }

    private suspend fun lost(status: Int?) {
        connected.value = false
        runCatching { audio?.close() }
        audio = null
        socket?.cancel()
        socket = null
        // Invalidate duplicate close/failure callbacks before scheduling the next handshake.
        epoch++
        if (status in setOf(401, 403)) {
            end(LiveConnectionState.Phase.ERROR, "Сервер отклонил доступ. Проверьте токен устройства.")
        } else if (status != null && status in 400..499 && status !in setOf(408, 429)) {
            end(LiveConnectionState.Phase.ERROR, "Голосовой сервер отклонил подключение (HTTP $status).")
        } else if (retries >= retryDelaysMs.size) {
            end(LiveConnectionState.Phase.ERROR, "Связь потеряна. Автоматические попытки закончились; проверьте интернет и подключитесь снова.")
        } else {
            val delayMs = retryDelaysMs[retries++]
            publish(LiveConnectionState.Phase.RECONNECTING, "Связь потеряна. Повторное подключение ($retries/${retryDelaysMs.size})…")
            val attempt = epoch
            retryJob = scope.launch { delay(delayMs); offer(Signal.Retry(attempt)) }
        }
    }

    private suspend fun publish(phase: LiveConnectionState.Phase, message: String) {
        connectionState.value = LiveConnectionState(phase, message)
        callbacks.onState(connectionState.value)
    }

    private suspend fun end(phase: LiveConnectionState.Phase, message: String) {
        if (!running) return
        running = false
        terminal = true
        connected.value = false
        runCatching { audio?.close() }
        audio = null
        socket?.close(1000, "Session ended")
        retryJob?.cancel()
        publish(phase, message.ifBlank { "Голосовой сеанс завершён." })
        events.close()
    }

    private fun offer(signal: Signal) {
        if (running && events.trySend(signal).isFailure) { overflow = true; socket?.cancel() }
    }

    @Synchronized
    override fun close() {
        if (terminal) return
        terminal = true
        running = false
        retryJob?.cancel()
        socket?.send("{\"type\":\"audio_stream_end\"}")
        socket?.send("{\"type\":\"session_end\"}")
        if (connected.value) socket?.close(1000, "Client finished") else socket?.cancel()
        connected.value = false
        connectionState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
        events.close()
    }

    fun stopFullDuplexStream() = close()

    private sealed interface Signal {
        val epoch: Long
        data class Open(override val epoch: Long, val socket: WebSocket) : Signal
        data class Text(override val epoch: Long, val text: String) : Signal
        data class Bytes(override val epoch: Long, val bytes: ByteArray) : Signal
        data class Failed(override val epoch: Long, val status: Int?) : Signal
        data class Closed(override val epoch: Long, val code: Int) : Signal
        data class AudioFailed(override val epoch: Long) : Signal
        data class Retry(override val epoch: Long) : Signal
        data object Stop : Signal { override val epoch = -1L }
    }
}

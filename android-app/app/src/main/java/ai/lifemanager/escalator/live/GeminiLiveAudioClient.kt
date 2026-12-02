@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.assist.AttachedImagePayload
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID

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
    private val closeTimeoutMs: Long = 1000,
    private val readyTimeoutMs: Long = 15000,
    private val nanoTime: () -> Long = System::nanoTime,
    private val lockedTaskId: String? = null,
    private val speechGate: SpeechStreamGate? = null,
    private val syncAttachedImage: (suspend (sessionId: String, image: AttachedImagePayload?) -> Boolean)? = null,
    private val fallbackWsUrl: String? = null,
    private val onActiveWsUrlChanged: ((String) -> Unit)? = null,
    private val onPrimaryConnectionFailed: ((String) -> Unit)? = null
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
    private var pendingAttachedImage: AttachedImagePayload? = null
    @Volatile
    private var activeWsUrl: String = backendWsUrl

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
                if (signal is Signal.Bytes) signal.attempt.releaseIncoming(signal.bytes.size)
                if (!current(signal.attempt, signal is Signal.Retry)) continue
                when (signal) {
                    is Signal.Open -> {
                        if (!signal.attempt.opened.compareAndSet(false, true)) continue
                        if (!signal.attempt.sendControl("{\"type\":\"client_capabilities\",\"device_receipts\":1}")) {
                            lost(signal.attempt, null); continue
                        }
                        milestone(signal.attempt, "socket_open", "client")
                        publishCaptureState(signal.attempt)
                        signal.attempt.readyJob = scope.launch { delay(readyTimeoutMs); offer(Signal.ReadyTimeout(signal.attempt)) }
                    }
                    is Signal.Text -> {
                        val event = try { LiveProtocol.decode(signal.text) } catch (_: Exception) {
                            end(LiveConnectionState.Phase.ERROR, "Некорректный ответ голосового сервера. Подключитесь снова.")
                            continue
                        }
                        if (event is LiveEvent.Ready) {
                            if (signal.attempt.ready.compareAndSet(false, true)) {
                                signal.attempt.readyJob?.cancel()
                                val initialImage = synchronized(lock) {
                                    signal.attempt.liveSessionId = event.liveSessionId
                                    signal.attempt.input.markReady()
                                    pendingAttachedImage
                                }
                                milestone(signal.attempt, "provider_ready", "client", signal.createdNs)
                                publishCaptureState(signal.attempt)
                                val sessionId = event.liveSessionId
                                if (sessionId != null && initialImage != null) {
                                    scheduleImageSync(signal.attempt, sessionId, initialImage)
                                }
                            }
                            continue
                        }
                        if (!signal.attempt.ready.get() && event !is LiveEvent.Error && event !is LiveEvent.SessionEnd && event !is LiveEvent.Ignored) {
                            end(LiveConnectionState.Phase.ERROR, "Сервер не подтвердил готовность голосовой модели."); continue
                        }
                        if (event is LiveEvent.Transcript && event.interrupted) {
                            milestone(signal.attempt, "response_interrupted", "provider")
                            signal.attempt.turnComplete.set(true)
                        }
                        currentCoroutineContext().ensureActive()
                        if (!current(signal.attempt)) continue
                        if (event is LiveEvent.ToolResult) {
                            milestone(signal.attempt, "tool_result_received", "client", signal.createdNs)
                            publish(
                                signal.attempt,
                                LiveConnectionState.Phase.CONNECTED,
                                "Результат получен · Готовлю ответ…",
                                stage = VoiceTurnStage.THINKING
                            )
                        }
                        callbacks.onEvent(event)
                        when (event) {
                            is LiveEvent.TurnState -> {
                                when (event.state) {
                                    "speech_start" -> {
                                        signal.attempt.beginTurn()
                                        milestone(signal.attempt, "speech_start", event.source, signal.createdNs)
                                        if (signal.attempt.ready.get() && signal.attempt.captureStarted.get() && !signal.attempt.inputPaused.get()) {
                                            publish(
                                                signal.attempt,
                                                LiveConnectionState.Phase.CONNECTED,
                                                "Микрофон включён — слушаю",
                                                stage = VoiceTurnStage.LISTENING
                                            )
                                        }
                                    }
                                    "input_ended" -> {
                                        if (event.source == "provider") signal.attempt.beginTurn()
                                        milestone(signal.attempt, "input_ended", event.source, signal.createdNs)
                                        publish(
                                            signal.attempt,
                                            LiveConnectionState.Phase.CONNECTED,
                                            "Обрабатываю запрос…",
                                            stage = VoiceTurnStage.THINKING
                                        )
                                    }
                                    "tool_running" -> {
                                        publish(
                                            signal.attempt,
                                            LiveConnectionState.Phase.CONNECTED,
                                            "Выполняю команду…",
                                            stage = VoiceTurnStage.TOOL_RUNNING
                                        )
                                    }
                                    "complete" -> {
                                        signal.attempt.turnComplete.set(true)
                                        milestone(signal.attempt, "model_turn_complete", event.source)
                                        val isSpeaking = signal.attempt.audio()?.device?.isPlaybackIdle() == false
                                        val paused = signal.attempt.inputPaused.get()
                                        val nextStage = when {
                                            isSpeaking -> VoiceTurnStage.SPEAKING
                                            paused -> VoiceTurnStage.PAUSED
                                            else -> VoiceTurnStage.LISTENING
                                        }
                                        publish(
                                            signal.attempt,
                                            LiveConnectionState.Phase.CONNECTED,
                                            if (isSpeaking) "Озвучиваю ответ…"
                                            else if (paused) "Микрофон выключен"
                                            else "Микрофон включён — можно говорить",
                                            stage = nextStage
                                        )
                                    }
                                    "ignored_noise" -> {
                                        signal.attempt.turnComplete.set(true)
                                        val paused = signal.attempt.inputPaused.get()
                                        publish(
                                            signal.attempt,
                                            LiveConnectionState.Phase.CONNECTED,
                                            if (paused) "Микрофон выключен" else "Микрофон включён — можно говорить",
                                            stage = if (paused) VoiceTurnStage.PAUSED else VoiceTurnStage.LISTENING
                                        )
                                    }
                                }
                            }
                            is LiveEvent.Transcript -> if (event.source == "user" && event.text.isNotBlank()) {
                                signal.attempt.beginTurn()
                                if (signal.attempt.sawRecognition.compareAndSet(false, true)) milestone(signal.attempt, "recognition_received", "provider", signal.createdNs)
                            }
                            is LiveEvent.Error -> end(LiveConnectionState.Phase.ERROR, event.message.take(500))
                            is LiveEvent.SessionEnd -> end(LiveConnectionState.Phase.ENDED,
                                if (event.reason == "tool_round_limit") "Лимит команд исчерпан. Начните новый разговор." else "Голосовой сеанс завершён. Можно подключиться снова.")
                            else -> Unit
                        }
                    }
                    is Signal.Bytes -> try {
                        if (signal.epoch != signal.attempt.outputEpoch.get()) continue
                        if (!signal.attempt.ready.get()) throw AudioPlaybackException("audio_before_ready")
                        if ((nanoTime() - signal.createdNs) / 1_000_000 > 2000) throw AudioPlaybackException("incoming_age_limit")
                        signal.attempt.beginTurn()
                        val first = signal.attempt.sawAudio.compareAndSet(false, true)
                        if (first) {
                            milestone(signal.attempt, "first_audio_received", "client", signal.createdNs)
                        }
                        signal.attempt.audio()?.device?.play(signal.bytes)
                        if (first) publish(signal.attempt, LiveConnectionState.Phase.CONNECTED, "Отвечаю…")
                    }
                        catch (error: CancellationException) { throw error }
                        catch (error: Exception) {
                            milestone(signal.attempt, "playback_error", (error as? AudioPlaybackException)?.reason ?: "playback_device_failed")
                            end(LiveConnectionState.Phase.ERROR, "Не удалось воспроизвести голос. Подключитесь снова.")
                        }
                    is Signal.AudioFailed -> end(LiveConnectionState.Phase.ERROR,
                        if (signal.reason == "input_silenced") "Android отключил звук микрофона для этого сеанса. Откройте ассистента снова."
                        else "Микрофон недоступен. Проверьте разрешение и подключитесь снова.")
                    is Signal.Failed -> lost(signal.attempt, signal.status)
                    is Signal.Closed -> if (signal.code in setOf(1000, 1008))
                        end(LiveConnectionState.Phase.ENDED, "Голосовой сеанс завершён. Можно подключиться снова.") else lost(signal.attempt, null)
                    is Signal.Retry -> connect(true)
                    is Signal.ReadyTimeout -> if (!signal.attempt.ready.get()) end(LiveConnectionState.Phase.ERROR, "Голосовая модель не подключилась вовремя. Подключитесь снова.")
                    is Signal.InputMode -> publishCaptureState(signal.attempt)
                    is Signal.CaptureStarted -> publishCaptureState(signal.attempt)
                    is Signal.InputExpired -> end(LiveConnectionState.Phase.ERROR,
                        "Подключение задержалось: начало фразы не удалось сохранить целиком. Подключитесь снова и повторите фразу.")
                    is Signal.Output -> {
                        if (signal.epoch != signal.attempt.outputEpoch.get() || signal.turn != signal.attempt.turn.get()) continue
                        milestone(signal.attempt, when (signal.event.kind) {
                            AudioOutputEvent.Kind.FIRST_WRITE -> "first_audio_write"
                            AudioOutputEvent.Kind.FIRST_RENDER -> "first_audio_render"
                            AudioOutputEvent.Kind.DRAINED -> "audio_drained"
                            AudioOutputEvent.Kind.FAILED -> "playback_error"
                        }, signal.event.source, signal.event.observedNs, signal.turn)
                        if (signal.event.kind == AudioOutputEvent.Kind.FAILED) {
                            end(LiveConnectionState.Phase.ERROR, "Не удалось воспроизвести голос. Подключитесь снова.")
                            continue
                        }
                        if (signal.event.kind == AudioOutputEvent.Kind.DRAINED && signal.attempt.turnComplete.get()) {
                            publish(signal.attempt, LiveConnectionState.Phase.CONNECTED,
                                if (signal.attempt.inputPaused.get()) "Микрофон выключен" else "Микрофон включён — можно говорить")
                        }
                    }
                    is Signal.Overflow -> end(LiveConnectionState.Phase.ERROR, "Связь не успевает передавать данные. Подключитесь снова.")
                }
                if (synchronized(lock) { terminal }) break
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { end(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Подключитесь снова.") }
    }

    fun startFullDuplexStream() = start()

    private suspend fun publishCaptureState(owner: Attempt) {
        val phase = if (owner.ready.get() && owner.captureStarted.get()) LiveConnectionState.Phase.CONNECTED else LiveConnectionState.Phase.CONNECTING
        val repeatNotice = if (owner.restarted && owner.turn.get() == 1 && !owner.sawRecognition.get()) "Связь прерывалась — повторите фразу. " else ""
        publish(owner, phase, repeatNotice + when {
            owner.inputPaused.get() && !owner.ready.get() -> "Микрофон выключен"
            owner.inputPaused.get() -> "Микрофон выключен"
            owner.captureStarted.get() && !owner.ready.get() -> "Слушаю, подключаю модель…"
            owner.captureStarted.get() -> "Микрофон включён — можно говорить"
            else -> "Включаю микрофон…"
        })
    }

    private suspend fun startCapture(owner: Attempt) {
        try {
            val audio = OwnedAudio(audioFactory())
            if (!owner.install(audio)) { audio.close(); return }
            if (!current(owner)) return
            audio.device.setOutputObserver { event -> offer(Signal.Output(owner, event, owner.turn.get(), owner.outputEpoch.get())) }
            audio.device.start({ pcm -> synchronized(lock) {
                if (isCurrent(owner) && !owner.inputPaused.get()) {
                    try {
                        val now = nanoTime()
                        val frames = speechGate?.process(pcm, now) ?: listOf(pcm)
                        for (frame in frames) {
                            if (!owner.input.isStartup && owner.socketQueuedBytes() + owner.input.queuedBytes + frame.size > 32000) {
                                offer(Signal.Overflow(owner))
                                break
                            } else {
                                owner.input.add(frame, now)
                            }
                        }
                    } catch (_: Exception) { offer(Signal.InputExpired(owner)) }
                }
            } }, {
                val reason = audio.device.inputFailureReason()
                if (reason != null) milestone(owner, "capture_error", reason)
                offer(Signal.AudioFailed(owner, reason))
            })
            if (!current(owner)) return
            owner.captureStarted.set(true)
            milestone(owner, "microphone_started", "client")
            offer(Signal.CaptureStarted(owner))
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { offer(Signal.AudioFailed(owner)) }
    }

    private suspend fun pumpInput(owner: Attempt) {
        try {
            while (currentCoroutineContext().isActive && current(owner)) {
                val waitMs = synchronized(lock) {
                    if (!isCurrent(owner)) return
                    val now = nanoTime()
                    val frame = owner.input.peek(now)
                    val pacedWait = owner.inputPacer.waitMs(now)
                    if (!owner.ready.get()) { owner.inputPacer.reset(); 5L }
                    else if (frame == null) { if (pacedWait == 0L) owner.inputPacer.reset(); 5L }
                    else if (pacedWait > 0) pacedWait
                    else if (owner.socketQueuedBytes() + (frame.pcm?.size ?: 0) > 32000) 5L
                    else {
                        val accepted = frame.pcm?.let(owner::send) ?: owner.sendAudioStreamEnd()
                        if (!accepted) { offer(Signal.Failed(owner, null)); return }
                        frame.pcm?.let { owner.inputPacer.sent(it.size, now) }
                        val startup = owner.input.isStartup
                        owner.input.remove()
                        if (startup && !owner.input.isStartup) milestone(owner, "startup_audio_drained", "client")
                        0L
                    }
                }
                if (waitMs > 0) delay(waitMs) else yield()
            }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { offer(Signal.InputExpired(owner)) }
    }

    private fun milestone(owner: Attempt, name: String, source: String, atNs: Long = nanoTime(), turn: Int = owner.turn.get()) {
        runCatching { callbacks.onTiming(LiveTimingEvent(owner.id, turn, name, ((atNs - owner.startedNs) / 1_000_000).coerceAtLeast(0), source)) }
    }

    private suspend fun connect(retry: Boolean) {
        val next = synchronized(lock) {
            if (terminal) return
            Attempt(retry).also { attempt = it; attempts.add(it) }
        }
        next.launchCapture()
        publish(next, if (retry) LiveConnectionState.Phase.RECONNECTING else LiveConnectionState.Phase.CONNECTING,
            if (retry) "Повторное подключение ($retries/${retryDelaysMs.size})…" else "Подключаю голосовую связь…")
        currentCoroutineContext().ensureActive()
        if (!current(next)) return
        val targetBaseWs = activeWsUrl
        onActiveWsUrlChanged?.invoke(targetBaseWs)
        val wsUrl = buildString {
            append(targetBaseWs.trimEnd('/'))
            append("/ws/v1/live-voice")
            val taskId = lockedTaskId?.takeIf { it.isNotBlank() }
            if (taskId != null) {
                append("?locked_task_id=")
                append(java.net.URLEncoder.encode(taskId, "UTF-8"))
            }
        }
        val request = Request.Builder().url(wsUrl)
            .header("Authorization", "Bearer $deviceToken").build()
        val socket = socketFactory.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!current(next)) { next.cancelSocket(webSocket); return }
                offer(Signal.Open(next))
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val decoded = runCatching { LiveProtocol.decode(text) }.getOrNull()
                val shouldInterrupt = when (decoded) {
                    is LiveEvent.Transcript -> decoded.interrupted
                    is LiveEvent.TurnState -> decoded.state == "speech_start" &&
                        next.audio()?.device?.isPlaybackIdle() == false
                    else -> false
                }
                if (shouldInterrupt && current(next)) {
                    next.outputEpoch.incrementAndGet()
                    next.audio()?.device?.interruptPlayback()
                }
                offer(Signal.Text(next, text, nanoTime()))
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!current(next)) return
                if (!next.reserveIncoming(bytes.size)) { offer(Signal.Overflow(next)); return }
                offer(Signal.Bytes(next, bytes.toByteArray(), nanoTime(), next.outputEpoch.get()))
            }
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
        val fb = fallbackWsUrl?.takeIf { it.isNotBlank() && !it.equals(activeWsUrl, ignoreCase = true) }
        if (!old.ready.get() && fb != null && status !in setOf(401, 403)) {
            activeWsUrl = fb
            onPrimaryConnectionFailed?.invoke("http_${status ?: "network"}")
            publish(old, LiveConnectionState.Phase.RECONNECTING, "Подключаю резервный сервер…", allowClosedAttempt = true)
            retryJob = scope.launch { delay(50); offer(Signal.Retry(old), allowClosedAttempt = true) }
        } else if (status in setOf(401, 403)) {
            end(LiveConnectionState.Phase.ERROR, "Сервер отклонил доступ. Проверьте токен устройства.")
        } else if (status != null && status in 400..499 && status !in setOf(408, 429)) {
            end(LiveConnectionState.Phase.ERROR, "Голосовой сервер отклонил подключение (HTTP $status).")
        } else if (retries >= retryDelaysMs.size) {
            end(LiveConnectionState.Phase.ERROR, "Связь потеряна. Автоматические попытки закончились; проверьте интернет и подключитесь снова.")
        } else {
            val delayMs = retryDelaysMs[retries++]
            publish(old, LiveConnectionState.Phase.RECONNECTING, "Связь потеряна. Повторное подключение ($retries/${retryDelaysMs.size})…", allowClosedAttempt = true)
            retryJob = scope.launch { delay(delayMs); offer(Signal.Retry(old), allowClosedAttempt = true) }
        }
    }

    private suspend fun publish(
        owner: Attempt,
        phase: LiveConnectionState.Phase,
        message: String,
        allowClosedAttempt: Boolean = false,
        stage: VoiceTurnStage? = null
    ) {
        val update = synchronized(lock) {
            if (!isCurrent(owner, allowClosedAttempt)) return
            val paused = owner.inputPaused.get()
            val capturing = owner.captureStarted.get() && !owner.isClosed()
            LiveConnectionState(
                phase = phase,
                message = message,
                inputPaused = paused,
                captureStarted = capturing,
                stage = stage ?: VoiceTurnStage.fromState(phase, message, paused, capturing)
            ).also { connectionState.value = it; connected.value = phase == LiveConnectionState.Phase.CONNECTED }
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
        val owner = synchronized(lock) {
            val value = attempt ?: return
            if (!isCurrent(value) || !value.captureStarted.get() || value.inputPaused.getAndSet(true)) return
            value.beginTurn()
            milestone(value, "manual_input_end", "client")
            try { value.input.end(nanoTime()) } catch (_: Exception) { offer(Signal.InputExpired(value)) }
            value
        }
        owner.audio()?.device?.setInputEnabled(false)
        offer(Signal.InputMode(owner, true))
    }

    override fun resumeUserTurn() {
        val owner = synchronized(lock) {
            val value = attempt ?: return
            if (!isCurrent(value) || !value.ready.get() || !value.inputPaused.getAndSet(false)) return
            value.turnComplete.set(true); value.beginTurn()
            value
        }
        owner.outputEpoch.incrementAndGet()
        owner.audio()?.device?.interruptPlayback()
        owner.audio()?.device?.setInputEnabled(true)
        milestone(owner, "input_resume_requested", "client")
        offer(Signal.InputMode(owner, false))
    }

    override fun setMicrophoneEnabled(enabled: Boolean) {
        if (enabled) {
            speechGate?.reset()
            resumeUserTurn()
            return
        }
        val owner = synchronized(lock) {
            val value = attempt ?: return
            if (!isCurrent(value) || value.inputPaused.getAndSet(true)) return
            val activeSpeech = speechGate?.isSpeakingOrHangover == true
            if (activeSpeech && value.captureStarted.get()) {
                value.beginTurn()
                milestone(value, "manual_input_end", "client")
                try { value.input.end(nanoTime()) } catch (_: Exception) { offer(Signal.InputExpired(value)) }
            }
            speechGate?.reset()
            value
        }
        owner.audio()?.device?.setInputEnabled(false)
        offer(Signal.InputMode(owner, true))
    }

    override fun sendDeviceReceipt(receipt: DeviceEffectReceipt) {
        val text = BackendJson.format.encodeToString(receipt)
        synchronized(lock) {
            val currentAttempt = attempt
            if (currentAttempt != null && isCurrent(currentAttempt) && currentAttempt.ready.get()) {
                if (currentAttempt.sendControl(text)) milestone(currentAttempt, "device_receipt_sent", "client")
                else offer(Signal.Failed(currentAttempt, null))
            }
        }
    }

    override fun setAttachedImage(image: AttachedImagePayload?) {
        val target = synchronized(lock) {
            pendingAttachedImage = image
            val owner = attempt ?: return@synchronized null
            val sessionId = owner.liveSessionId
            if (isCurrent(owner) && owner.ready.get() && sessionId != null) owner to sessionId else null
        } ?: return
        scheduleImageSync(target.first, target.second, image)
    }

    private fun scheduleImageSync(owner: Attempt, sessionId: String, image: AttachedImagePayload?) {
        val sync = syncAttachedImage ?: return
        var previous: Job? = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.cancelAndJoin()
            try {
                sync(sessionId, image)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep real-time voice streaming resilient if attachment upload fails.
            }
        }
        val accepted = synchronized(lock) {
            if (!isCurrent(owner)) false
            else {
                val (ok, prev) = owner.swapImageSyncJob(job)
                previous = prev
                ok
            }
        }
        if (!accepted) job.cancel() else job.start()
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

    private inner class Attempt(val restarted: Boolean) {
        val input = LiveInputBuffer()
        val inputPacer = LiveInputPacer()
        val captureStarted = AtomicBoolean()
        private var captureJob: Job? = null
        private var inputJob: Job? = null
        fun launchCapture() {
            val capture = scope.launch(start = CoroutineStart.LAZY) { startCapture(this@Attempt) }
            val pump = scope.launch(start = CoroutineStart.LAZY) { pumpInput(this@Attempt) }
            val rejected = synchronized(guard) { captureJob = capture; inputJob = pump; ended }
            if (rejected) { capture.cancel(); pump.cancel() } else { capture.start(); pump.start() }
        }
        val id = UUID.randomUUID().toString()
        val startedNs = nanoTime()
        val turn = AtomicInteger(1)
        val turnComplete = AtomicBoolean()
        val sawAudio = AtomicBoolean()
        val sawRecognition = AtomicBoolean()
        fun beginTurn() {
            if (turnComplete.compareAndSet(true, false)) {
                turn.incrementAndGet(); sawAudio.set(false); sawRecognition.set(false)
            }
        }
        val ready = AtomicBoolean()
        val inputPaused = AtomicBoolean()
        val outputEpoch = AtomicLong()
        private var incomingBytes = 0L
        fun reserveIncoming(size: Int): Boolean = synchronized(guard) {
            if (ended || incomingBytes + size > 192000) false else { incomingBytes += size; true }
        }
        fun releaseIncoming(size: Int) = synchronized(guard) { incomingBytes = (incomingBytes - size).coerceAtLeast(0) }
        var readyJob: Job? = null
        var liveSessionId: String? = null
        private var imageSyncJob: Job? = null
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
        fun swapImageSyncJob(next: Job): Pair<Boolean, Job?> = synchronized(guard) {
            if (ended) false to null else true to imageSyncJob.also { imageSyncJob = next }
        }
        fun audio() = synchronized(guard) { if (ended) null else audio }
        fun install(device: OwnedAudio): Boolean = synchronized(guard) { audio = device; !ended }
        fun install(value: WebSocket) {
            val reject = synchronized(guard) { socket = value; ended }
            if (reject) cancelSocket(value)
        }
        fun send(pcm: ByteArray): Boolean = synchronized(guard) { !ended && (socket?.queueSize() ?: Long.MAX_VALUE) + pcm.size <= 32000 && socket?.send(pcm.toByteString()) == true }
        fun socketQueuedBytes(): Long = synchronized(guard) { socket?.queueSize() ?: 0L }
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
                Triple(audio, socket, imageSyncJob)
            }
            try {
                captureJob?.cancel()
                inputJob?.cancel()
                synchronized(lock) { input.clear() }
                readyJob?.cancel()
                resources.third?.cancel()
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
            captureJob?.join()
            inputJob?.join()
            val resources = synchronized(guard) { Triple(audio, closeJob, imageSyncJob) }
            resources.first?.device?.awaitClosed()
            resources.second?.join()
            resources.third?.join()
        }
    }

    private sealed interface Signal {
        val attempt: Attempt
        data class Open(override val attempt: Attempt) : Signal
        data class Text(override val attempt: Attempt, val text: String, val createdNs: Long) : Signal
        data class Bytes(override val attempt: Attempt, val bytes: ByteArray, val createdNs: Long, val epoch: Long) : Signal
        data class Output(override val attempt: Attempt, val event: AudioOutputEvent, val turn: Int, val epoch: Long) : Signal
        data class ReadyTimeout(override val attempt: Attempt) : Signal
        data class InputMode(override val attempt: Attempt, val paused: Boolean) : Signal
        data class CaptureStarted(override val attempt: Attempt) : Signal
        data class InputExpired(override val attempt: Attempt) : Signal
        data class Failed(override val attempt: Attempt, val status: Int?) : Signal
        data class Closed(override val attempt: Attempt, val code: Int) : Signal
        data class AudioFailed(override val attempt: Attempt, val reason: String? = null) : Signal
        data class Retry(override val attempt: Attempt) : Signal
        data class Overflow(override val attempt: Attempt) : Signal
    }
}

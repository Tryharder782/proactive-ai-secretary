@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.BuildConfig

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.View
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.appfunctions.AppFunction
import androidx.appfunctions.AppFunctionContext
import androidx.appfunctions.AppFunctionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// =============================================================================
// 1. BIDIRECTIONAL REAL-TIME AUDIO ENGINE (`gemini-3.8-live` WebSocket Client)
//    Streams 16kHz PCM Mono microphone input & plays back 24kHz PCM AI voice
// =============================================================================

class GeminiLiveAudioClient(
    private val backendWsUrl: String,
    private val deviceToken: String,
    private val onTranscriptUpdate: (String) -> Unit,
    private val onToolCallExecuted: (String, JSONObject) -> Unit
) {
    private val okHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var streamingJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected

    companion object {
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val CHUNK_SIZE_BYTES = 3200 // 100ms of 16kHz 16-bit mono PCM
    }

    @SuppressLint("MissingPermission")
    fun startFullDuplexStream() {
        if (_isConnected.value) return

        val minOutBuffer = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minOutBuffer * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }

        val request = Request.Builder()
            .url("$backendWsUrl/ws/v1/live-voice")
            .header("Authorization", "Bearer $deviceToken")
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _isConnected.value = true
                startMicrophoneCapture(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Raw PCM audio chunk from `gemini-3.8-live`
                val pcmData = bytes.toByteArray()
                audioTrack?.write(pcmData, 0, pcmData.size)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val json = JSONObject(text)
                when (json.optString("type")) {
                    "transcript" -> onTranscriptUpdate(json.optString("text"))
                    "tool_call_executed" -> {
                        val toolName = json.optString("name")
                        val args = json.optJSONObject("args") ?: JSONObject()
                        onToolCallExecuted(toolName, args)
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                stopFullDuplexStream()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _isConnected.value = false
                stopFullDuplexStream()
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun startMicrophoneCapture(ws: WebSocket) {
        val minInBuffer = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_SIZE_BYTES * 2)

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minInBuffer
        ).apply { startRecording() }

        streamingJob = scope.launch {
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            while (isActive && _isConnected.value) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: -1
                if (read > 0) {
                    ws.send(buffer.toByteString(0, read))
                }
            }
        }
    }

    fun stopFullDuplexStream() {
        _isConnected.value = false
        streamingJob?.cancel()
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioRecord = null
        audioTrack = null
        webSocket?.close(1000, "Session finished")
        webSocket = null
    }
}

// =============================================================================
// 2. PATH A: POWER BUTTON AUTONOMOUS OVERLAY (`VoiceInteractionService`)
//    Triggered immediately when user holds the Android 17 Power Button
// =============================================================================

class ProactiveVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // Pre-warm audio & network stack when Digital Assistant role becomes active
    }
}

class ProactiveVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return ProactivePowerButtonSession(this)
    }
}

class ProactivePowerButtonSession(context: Context) : VoiceInteractionSession(context) {

    private var liveClient: GeminiLiveAudioClient? = null
    private val transcriptState = mutableStateOf("Слушаю... Говори без воды.")
    private val lastExecutedToolState = mutableStateOf<String?>(null)

    override fun onCreateContentView(): View {
        return ComposeView(context).apply {
            setContent {
                PowerButtonVoiceOverlaySheet(
                    transcript = transcriptState.value,
                    lastToolBadge = lastExecutedToolState.value,
                    onDismiss = { hide() }
                )
            }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        liveClient = GeminiLiveAudioClient(
            backendWsUrl = "wss://api.lifemanager.ai",
            deviceToken = BuildConfig.DEVICE_API_TOKEN,
            onTranscriptUpdate = { text -> transcriptState.value = text },
            onToolCallExecuted = { name, toolArgs ->
                lastExecutedToolState.value = "Выполнено: $name"
                // If Orchestrator armed an alarm during live voice, schedule it locally on device
                if (name == "sync_android_alarm_state") {
                    ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.scheduleFromJson(
                        context = context,
                        directiveJson = toolArgs
                    )
                }
            }
        ).also { it.startFullDuplexStream() }
    }

    override fun onHide() {
        liveClient?.stopFullDuplexStream()
        liveClient = null
        super.onHide()
    }
}

@Composable
fun PowerButtonVoiceOverlaySheet(
    transcript: String,
    lastToolBadge: String?,
    onDismiss: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "micPulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF121318),
            tonalElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Pulsing Live Indicator
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .scale(pulseScale)
                        .background(Color(0xFFFF3B30).copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(Color(0xFFFF3B30), CircleShape)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "GEMINI 3.8 LIVE • ОРКЕСТРАТОР",
                    color = Color(0xFF8E929F),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = transcript,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )

                if (lastToolBadge != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = Color(0xFF1E2D24),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = lastToolBadge,
                            color = Color(0xFF4ADE80),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Закрыть оверлей", color = Color.White)
                }
            }
        }
    }
}

// =============================================================================
// 3. PATH B: ANDROID 17 NATIVE MCP & APPFUNCTIONS INTEGRATION
//    Exposes on-device MCP tools to the Android 17 OS System Agent
// =============================================================================

class ProactiveMcpAppFunctionService : AppFunctionService() {

    private val backendRestClient = BackendOrchestratorRestClient(
        baseUrl = "https://api.lifemanager.ai",
        deviceToken = BuildConfig.DEVICE_API_TOKEN
    )

    @AppFunction(
        isEnabledByDefault = true,
        description = "Schedules a smart task or exam sprint with Pareto 20/80 filtering and Escalation Engine."
    )
    suspend fun schedule_smart_task(
        appFunctionContext: AppFunctionContext,
        title: String,
        category: String,
        scheduledAtIso: String,
        durationMin: Int = 45
    ): String {
        val voicePrompt = "Поставь задачу '$title' (категория $category) на $scheduledAtIso длительностью $durationMin мин."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Задача поставлена.")
    }

    @AppFunction(
        isEnabledByDefault = true,
        description = "Reschedules an active task via freeform excuse, raising escalation level and locking in a fallback action."
    )
    suspend fun reschedule_freeform(
        appFunctionContext: AppFunctionContext,
        freeformVoiceExcuse: String
    ): String {
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = freeformVoiceExcuse,
            triggerSource = "alarm_negotiation"
        )
        return response.optString("spoken_reply", "Перенос зафиксирован под жесткий контроль.")
    }

    @AppFunction(
        isEnabledByDefault = true,
        description = "Delegates routine homework ('халтура') to the background AI worker so user only spends 5 minutes reviewing."
    )
    suspend fun delegate_homework(
        appFunctionContext: AppFunctionContext,
        subject: String,
        assignmentDetails: String,
        readyByIso: String
    ): String {
        val voicePrompt = "Сделай в фоне домашку по предмету '$subject': $assignmentDetails. К $readyByIso должен быть черновик."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Фоновый воркер запущен.")
    }

    @AppFunction(
        isEnabledByDefault = true,
        description = "Spawns an isolated zero-context gemini-4-argon study subagent for live exam preparation."
    )
    suspend fun start_exam_prep(
        appFunctionContext: AppFunctionContext,
        taskId: String,
        topic: String,
        timeLimitMin: Int = 45
    ): String {
        val voicePrompt = "Запускай спринт подготовки к экзамену по теме '$topic' (task_id=$taskId) на $timeLimitMin минут."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Субагент gemini-4-argon инициализирован.")
    }
}

// =============================================================================
// 4. REST BRIDGE TO FASTAPI ORCHESTRATOR (`/api/v1/orchestrator/voice-turn`)
// =============================================================================

class BackendOrchestratorRestClient(
    private val baseUrl: String,
    private val deviceToken: String
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun sendVoiceTurn(
        context: Context,
        transcript: String,
        triggerSource: String,
        previousInteractionId: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("voice_transcript", transcript)
            put("trigger_source", triggerSource)
            if (previousInteractionId != null) {
                put("previous_interaction_id", previousInteractionId)
            }
        }

        val req = Request.Builder()
            .url("$baseUrl/api/v1/orchestrator/voice-turn")
            .header("Authorization", "Bearer $deviceToken")
            .post(
                okhttp3.RequestBody.create(
                    okhttp3.MediaType.parse("application/json; charset=utf-8"),
                    payload.toString()
                )
            )
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body()?.string() ?: "{}"
            val json = JSONObject(bodyStr)
            // Automatically arm Android AlarmManager if backend returned an `alarm_directive`
            json.optJSONObject("alarm_directive")?.let { directive ->
                ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.scheduleFromJson(
                    context = context,
                    directiveJson = directive
                )
            }
            json
        }
    }
}

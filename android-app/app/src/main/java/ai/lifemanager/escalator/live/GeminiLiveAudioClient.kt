@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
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

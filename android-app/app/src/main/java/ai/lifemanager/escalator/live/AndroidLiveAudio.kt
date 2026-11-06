package ai.lifemanager.escalator.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AndroidLiveAudio(private val recordingAllowed: () -> Boolean) : LiveAudioDevice {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null

    @SuppressLint("MissingPermission")
    override fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit) {
        check(recordingAllowed()) { "Microphone permission or visibility unavailable" }
        try {
            track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4800) * 2)
                .setTransferMode(AudioTrack.MODE_STREAM).build().also { it.play() }
            val input = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(6400))
            record = input
            input.startRecording()
            scope.launch {
                try {
                    val buffer = ByteArray(3200) // 100ms of signed 16-bit 16kHz mono PCM; never a WAV header.
                    while (isActive && recordingAllowed()) {
                        val read = input.read(buffer, 0, buffer.size)
                        if (read < 0) { onFailure(); break }
                        if (read > 0 && isActive && recordingAllowed()) onInput(buffer.copyOf(read))
                    }
                } catch (_: RuntimeException) { if (isActive) onFailure() }
            }
        } catch (error: Exception) { close(); throw error }
    }

    override fun play(pcm: ByteArray) {
        require(pcm.size % 2 == 0)
        track?.let { output ->
            if (output.write(pcm, 0, pcm.size) < 0) error("Audio output unavailable")
        }
    }

    override fun interruptPlayback() {
        track?.let { it.pause(); it.flush(); it.play() }
    }

    override fun close() {
        scope.cancel()
        val input = record
        record = null
        runCatching { input?.stop() }
        runCatching { input?.release() }
        val output = track
        track = null
        runCatching { output?.stop() }
        runCatching { output?.release() }
    }
}

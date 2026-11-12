package ai.lifemanager.escalator.live

import android.annotation.SuppressLint
import android.media.*

class AndroidPcmAudioFactory : PcmAudioFactory {
    @SuppressLint("MissingPermission")
    override fun input(): PcmAudioFactory.Input {
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(6400))
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); error("Audio input unavailable") }
        return object : PcmAudioFactory.Input {
            private val guard = Any()
            private var stopped = false
            private var recording = false
            @Volatile private var silenced = false
            private var registered = false
            private val callback = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                    silenced = configs.any { it.clientAudioSessionId == record.audioSessionId && it.isClientSilenced }
                }
            }
            override fun start() = synchronized(guard) {
                check(!stopped)
                record.registerAudioRecordingCallback({ it.run() }, callback)
                registered = true
                record.startRecording(); recording = true
                silenced = record.activeRecordingConfiguration?.isClientSilenced == true
            }
            override fun isSilenced(): Boolean = silenced
            override fun read(buffer: ByteArray) = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
            override fun setRecordingEnabled(enabled: Boolean) = synchronized(guard) {
                if (!stopped && recording != enabled) {
                    if (enabled) record.startRecording() else record.stop()
                    recording = enabled
                }
            }
            override fun stop() = synchronized(guard) {
                stopped = true
                if (recording) { record.stop(); recording = false }
            }
            override fun release() = synchronized(guard) {
                stopped = true
                if (registered) { record.unregisterAudioRecordingCallback(callback); registered = false }
                record.release()
            }
        }
    }

    override fun output(): PcmAudioFactory.Output {
        val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4800) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        if (track.state != AudioTrack.STATE_INITIALIZED) { track.release(); error("Audio output unavailable") }
        return object : PcmAudioFactory.Output {
            private val guard = Any()
            private var written = 0L
            private var lastHead = 0L
            private var wrap = 0L
            override fun start() = track.play()
            override fun write(buffer: ByteArray, offset: Int, count: Int): Int = synchronized(guard) {
                track.write(buffer, offset, count, AudioTrack.WRITE_NON_BLOCKING).also { if (it > 0) written += it / 2 }
            }
            override fun progress(): PlaybackProgress = synchronized(guard) {
                val head = track.playbackHeadPosition.toLong() and 0xffffffffL
                if (head < lastHead && lastHead > 0xf0000000L) wrap += 0x100000000L
                lastHead = head
                val rendered = head + wrap
                PlaybackProgress(rendered, (written - rendered).coerceAtLeast(0))
            }
            override fun interrupt() = synchronized(guard) {
                track.pause(); track.flush(); written = 0; lastHead = 0; wrap = 0; track.play()
            }
            override fun stop() = track.stop()
            override fun release() = track.release()
        }
    }
}

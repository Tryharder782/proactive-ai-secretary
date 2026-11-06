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
            override fun start() = record.startRecording()
            override fun read(buffer: ByteArray) = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
            override fun stop() = record.stop()
            override fun release() = record.release()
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
            override fun start() = track.play()
            override fun write(buffer: ByteArray, offset: Int, count: Int) = track.write(buffer, offset, count, AudioTrack.WRITE_NON_BLOCKING)
            override fun interrupt() { track.pause(); track.flush(); track.play() }
            override fun stop() = track.stop()
            override fun release() = track.release()
        }
    }
}

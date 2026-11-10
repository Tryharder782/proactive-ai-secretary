package ai.lifemanager.escalator.timers

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.RingtoneManager
import java.util.concurrent.atomic.AtomicBoolean

/** Alarm audio only: never records, changes volume or starts an external Clock activity. */
class NativeTimerSound(context: Context) : TimerSound {
    private val closed = AtomicBoolean()
    private val audio = context.getSystemService(AudioManager::class.java)!!
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val ringtone = requireNotNull(RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)))
        .apply { audioAttributes = attributes; isLooping = true }
    private var focused = false
    private var requested = false
    private var released = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener(::focusChanged).build()

    @Synchronized private fun focusChanged(change: Int) {
        if (closed.get()) return
        if (change == AudioManager.AUDIOFOCUS_GAIN) { focused = true; ringtone.play() }
        else if (change < 0) { focused = false; ringtone.stop() }
        TimerPlayback.audioStatus(ringtone.isPlaying && audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0)
    }

    @Synchronized override fun start(): Boolean {
        if (closed.get()) return false
        if (!focused) { requested = true; focused = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
        if (!focused) return false
        if (!ringtone.isPlaying) ringtone.play()
        return ringtone.isPlaying && audio.getStreamVolume(AudioManager.STREAM_ALARM) > 0
    }

    @Synchronized override fun close() {
        if (released) return
        closed.set(true)
        try { ringtone.stop(); check(!ringtone.isPlaying) { "Alarm sound is still playing" } }
        finally { if (requested) { audio.abandonAudioFocusRequest(focus); requested = false; focused = false } }
        released = true
    }
}

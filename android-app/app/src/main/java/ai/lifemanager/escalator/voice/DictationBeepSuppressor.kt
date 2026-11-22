package ai.lifemanager.escalator.voice

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Temporarily mutes system/media/notification audio streams while Android SpeechRecognizer starts
 * and finishes listening so Google STT start/end earcons do not chirp audibly. Never touches
 * alarm, ring, or voice-call streams.
 */
object DictationBeepSuppressor {
    interface StreamMuteAdapter {
        fun isMuted(stream: Int): Boolean
        fun mute(stream: Int)
        fun unmute(stream: Int)
    }

    interface DelayedScheduler {
        fun postDelayed(delayMs: Long, action: () -> Unit): Any
        fun cancel(token: Any)
    }

    class Controller(
        private val adapter: StreamMuteAdapter,
        private val scheduler: DelayedScheduler,
        private val streams: List<Int> = TARGET_STREAMS,
        private val restoreDelayMs: Long = RESTORE_DELAY_MS,
        private val safetyTimeoutMs: Long = SAFETY_TIMEOUT_MS
    ) {
        private val mutedByUs = mutableSetOf<Int>()
        private var restoreToken: Any? = null
        private var safetyToken: Any? = null

        fun suppress() {
            cancelRestore()
            cancelSafety()
            for (stream in streams) {
                if (stream in mutedByUs) continue
                val alreadyMuted = runCatching { adapter.isMuted(stream) }.getOrDefault(true)
                if (!alreadyMuted) {
                    runCatching { adapter.mute(stream) }.onSuccess {
                        mutedByUs.add(stream)
                    }
                }
            }
            if (mutedByUs.isNotEmpty()) {
                safetyToken = scheduler.postDelayed(safetyTimeoutMs) { restoreImmediately() }
            }
        }

        fun scheduleRestore() {
            cancelRestore()
            if (mutedByUs.isEmpty()) {
                cancelSafety()
                return
            }
            restoreToken = scheduler.postDelayed(restoreDelayMs) { restoreImmediately() }
        }

        fun restoreImmediately() {
            cancelRestore()
            cancelSafety()
            if (mutedByUs.isEmpty()) return
            for (stream in mutedByUs.toList()) {
                runCatching { adapter.unmute(stream) }
            }
            mutedByUs.clear()
        }

        private fun cancelRestore() {
            restoreToken?.let { scheduler.cancel(it) }
            restoreToken = null
        }

        private fun cancelSafety() {
            safetyToken?.let { scheduler.cancel(it) }
            safetyToken = null
        }
    }

    private const val RESTORE_DELAY_MS = 450L
    private const val SAFETY_TIMEOUT_MS = 30_000L
    private val TARGET_STREAMS = listOf(
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_SYSTEM,
        AudioManager.STREAM_NOTIFICATION
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var controller: Controller? = null

    fun suppress(context: Context) {
        val appContext = context.applicationContext
        runOnMain { ensureController(appContext).suppress() }
    }

    fun scheduleRestore(context: Context) {
        val appContext = context.applicationContext
        runOnMain { ensureController(appContext).scheduleRestore() }
    }

    fun restoreImmediately(context: Context) {
        val appContext = context.applicationContext
        runOnMain { ensureController(appContext).restoreImmediately() }
    }

    private fun ensureController(appContext: Context): Controller {
        controller?.let { return it }
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val adapter = object : StreamMuteAdapter {
            override fun isMuted(stream: Int): Boolean =
                if (audioManager == null) true else runCatching { audioManager.isStreamMute(stream) }.getOrDefault(true)

            override fun mute(stream: Int) {
                audioManager?.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
            }

            override fun unmute(stream: Int) {
                audioManager?.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            }
        }
        val scheduler = object : DelayedScheduler {
            override fun postDelayed(delayMs: Long, action: () -> Unit): Any {
                val runnable = Runnable { action() }
                mainHandler.postDelayed(runnable, delayMs)
                return runnable
            }

            override fun cancel(token: Any) {
                (token as? Runnable)?.let(mainHandler::removeCallbacks)
            }
        }
        return Controller(adapter, scheduler).also { controller = it }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() === mainHandler.looper) block() else mainHandler.post(block)
    }
}

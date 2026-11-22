package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.voice.DictationBeepSuppressor
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.ui.graphics.Color
import java.util.Locale
import java.util.UUID

class ReplySpeaker(
    context: Context,
    private val onSpeakingChange: (Boolean) -> Unit
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var initializing = false
    private var speaking = false
    private var closed = false
    private var pendingPlainText: String? = null
    private var activeUtteranceId: String? = null

    fun toggle(markdownText: String) {
        runOnMain {
            if (closed) return@runOnMain
            if (speaking) {
                stopInternal()
                return@runOnMain
            }
            val plain = MarkdownParser.parse(markdownText, Color.Transparent).text.trim()
            if (plain.isEmpty()) return@runOnMain
            pendingPlainText = plain
            if (ready && tts != null) {
                speakPending()
            } else if (!initializing) {
                initializing = true
                setSpeaking(true)
                tts = TextToSpeech(appContext) { status ->
                    runOnMain {
                        initializing = false
                        if (closed) {
                            tts?.shutdown()
                            tts = null
                            return@runOnMain
                        }
                        if (status == TextToSpeech.SUCCESS) {
                            val engine = tts
                            ready = true
                            engine?.setLanguage(Locale.forLanguageTag("ru-RU"))
                            engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    runOnMain { if (!closed && utteranceId == activeUtteranceId) setSpeaking(true) }
                                }

                                override fun onDone(utteranceId: String?) {
                                    runOnMain {
                                        if (utteranceId == activeUtteranceId) {
                                            activeUtteranceId = null
                                            setSpeaking(false)
                                        }
                                    }
                                }

                                @Deprecated("Required override for API < 26 compatibility")
                                override fun onError(utteranceId: String?) {
                                    runOnMain {
                                        if (utteranceId == activeUtteranceId) {
                                            activeUtteranceId = null
                                            setSpeaking(false)
                                        }
                                    }
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    runOnMain {
                                        if (utteranceId == activeUtteranceId) {
                                            activeUtteranceId = null
                                            setSpeaking(false)
                                        }
                                    }
                                }
                            })
                            speakPending()
                        } else {
                            ready = false
                            pendingPlainText = null
                            activeUtteranceId = null
                            setSpeaking(false)
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        runOnMain { stopInternal() }
    }

    override fun close() {
        runOnMain {
            if (closed) return@runOnMain
            closed = true
            pendingPlainText = null
            activeUtteranceId = null
            ready = false
            initializing = false
            setSpeaking(false)
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
        }
    }

    private fun speakPending() {
        val text = pendingPlainText ?: return
        pendingPlainText = null
        val engine = tts ?: run {
            activeUtteranceId = null
            setSpeaking(false)
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        activeUtteranceId = utteranceId
        val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceAtLeast(1)
        val speechText = if (text.length > maxLen) text.take(maxLen) else text
        DictationBeepSuppressor.restoreImmediately(appContext)
        setSpeaking(true)
        val result = engine.speak(speechText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            setSpeaking(false)
        }
    }

    private fun stopInternal() {
        pendingPlainText = null
        activeUtteranceId = null
        runCatching { tts?.stop() }
        setSpeaking(false)
    }

    private fun setSpeaking(value: Boolean) {
        if (speaking != value) {
            speaking = value
            onSpeakingChange(value)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() === mainHandler.looper) block() else mainHandler.post(block)
    }
}

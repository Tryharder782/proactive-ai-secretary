package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class AndroidVoiceDictationClient(
    context: Context,
    private val callbacks: VoiceDictationCallbacks
) : VoiceDictationClient {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var closed = false
    private var listening = false
    private var stoppedByUser = false
    private var lastPartialText = ""
    private var lastRms = 0f

    private val stopFinalizeFallback = Runnable {
        if (closed || !listening || !stoppedByUser) return@Runnable
        listening = false
        stoppedByUser = false
        val recoveredPartial = lastPartialText
        lastPartialText = ""
        destroyRecognizer()
        DictationBeepSuppressor.scheduleRestore(appContext)
        callbacks.onState(DictationState(phase = DictationState.Phase.IDLE))
        if (recoveredPartial.isNotBlank()) {
            callbacks.onFinalResult(recoveredPartial)
        }
    }

    override fun startListening() {
        runOnMain {
            if (closed) return@runOnMain
            mainHandler.removeCallbacks(stopFinalizeFallback)
            val engine = ensureRecognizer()
            if (engine == null) {
                listening = false
                stoppedByUser = false
                ClientDiagnosticsReporter.report(
                    source = "voice_dictation",
                    code = "stt_unavailable",
                    message = "No external RecognitionService available",
                    level = "warning"
                )
                callbacks.onState(
                    DictationState(
                        phase = DictationState.Phase.ERROR,
                        message = "На устройстве не найден сервис распознавания речи."
                    )
                )
                return@runOnMain
            }
            if (listening) {
                engine.cancel()
            }
            lastPartialText = ""
            lastRms = 0f
            stoppedByUser = false
            listening = true
            callbacks.onState(DictationState(phase = DictationState.Phase.LISTENING))
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
            }
            try {
                DictationBeepSuppressor.suppress(appContext)
                engine.startListening(intent)
            } catch (exc: Exception) {
                DictationBeepSuppressor.scheduleRestore(appContext)
                listening = false
                destroyRecognizer()
                ClientDiagnosticsReporter.report(
                    source = "voice_dictation",
                    code = "stt_start_failed",
                    message = exc.message ?: exc.javaClass.simpleName,
                    level = "warning"
                )
                callbacks.onState(
                    DictationState(
                        phase = DictationState.Phase.ERROR,
                        message = "Не удалось запустить голосовой ввод."
                    )
                )
            }
        }
    }

    override fun stopListening() {
        runOnMain {
            if (closed || !listening) return@runOnMain
            stoppedByUser = true
            mainHandler.removeCallbacks(stopFinalizeFallback)
            mainHandler.postDelayed(stopFinalizeFallback, STOP_FINALIZE_TIMEOUT_MS)
            runCatching { recognizer?.stopListening() }
        }
    }

    override fun cancel() {
        runOnMain {
            if (closed) return@runOnMain
            mainHandler.removeCallbacks(stopFinalizeFallback)
            listening = false
            stoppedByUser = false
            lastPartialText = ""
            runCatching { recognizer?.cancel() }
            DictationBeepSuppressor.scheduleRestore(appContext)
            callbacks.onState(DictationState(phase = DictationState.Phase.IDLE))
        }
    }

    override fun close() {
        runOnMain {
            if (closed) return@runOnMain
            mainHandler.removeCallbacks(stopFinalizeFallback)
            closed = true
            listening = false
            stoppedByUser = false
            lastPartialText = ""
            destroyRecognizer()
            DictationBeepSuppressor.scheduleRestore(appContext)
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        val component = VoiceDictationResolver.resolveComponentName(appContext)
        val created = when {
            component != null -> SpeechRecognizer.createSpeechRecognizer(appContext, component)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) ->
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            SpeechRecognizer.isRecognitionAvailable(appContext) ->
                SpeechRecognizer.createSpeechRecognizer(appContext)
            else -> null
        } ?: return null
        created.setRecognitionListener(listener)
        recognizer = created
        return created
    }

    private fun destroyRecognizer() {
        val current = recognizer ?: return
        recognizer = null
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) {
            lastRms = rmsdB
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (closed || !listening) return
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) {
                lastPartialText = partial
                callbacks.onState(
                    DictationState(
                        phase = DictationState.Phase.LISTENING,
                        partialText = partial,
                        rmsDb = lastRms
                    )
                )
            }
        }

        override fun onResults(results: Bundle?) {
            if (closed || !listening) return
            mainHandler.removeCallbacks(stopFinalizeFallback)
            listening = false
            stoppedByUser = false
            DictationBeepSuppressor.scheduleRestore(appContext)
            val finalText = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
                .ifEmpty { lastPartialText }
            lastPartialText = ""
            callbacks.onState(DictationState(phase = DictationState.Phase.IDLE))
            if (finalText.isNotBlank()) {
                callbacks.onFinalResult(finalText)
            }
        }

        override fun onError(error: Int) {
            if (closed || !listening) return
            mainHandler.removeCallbacks(stopFinalizeFallback)
            listening = false
            val userStopped = stoppedByUser
            val recoveredPartial = lastPartialText
            stoppedByUser = false
            lastPartialText = ""
            DictationBeepSuppressor.scheduleRestore(appContext)

            if (error == SpeechRecognizer.ERROR_CLIENT && userStopped) {
                callbacks.onState(DictationState(phase = DictationState.Phase.IDLE))
                if (recoveredPartial.isNotBlank()) {
                    callbacks.onFinalResult(recoveredPartial)
                }
                return
            }
            val isTimeout = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (isTimeout && userStopped && recoveredPartial.isNotBlank()) {
                callbacks.onState(DictationState(phase = DictationState.Phase.IDLE))
                callbacks.onFinalResult(recoveredPartial)
                return
            }
            if (isTimeout) {
                callbacks.onState(
                    DictationState(
                        phase = DictationState.Phase.IDLE,
                        message = "Нажмите на микрофон или введите текст"
                    )
                )
                return
            }

            destroyRecognizer()
            val message = when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Нет связи для распознавания речи."
                SpeechRecognizer.ERROR_AUDIO -> "Ошибка записи с микрофона."
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Сервис распознавания занят, попробуйте ещё раз."
                else -> "Не удалось распознать речь ($error)."
            }
            ClientDiagnosticsReporter.report(
                source = "voice_dictation",
                code = "stt_error_$error",
                message = message,
                level = "warning"
            )
            callbacks.onState(DictationState(phase = DictationState.Phase.ERROR, message = message))
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() === mainHandler.looper) block() else mainHandler.post(block)
    }

    companion object {
        private const val STOP_FINALIZE_TIMEOUT_MS = 900L
    }
}

package ai.lifemanager.escalator.voice

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Valid framework endpoint required by voice-interaction metadata.
 * Live voice uses its own audio stream; this adapter never opens the microphone or fabricates text.
 */
class ProactiveRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}

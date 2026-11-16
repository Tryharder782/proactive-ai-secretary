package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.config.AppConfig
import android.content.Context
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.encodeToString

/** Application dependency boundary, also allowing device tests to replace network/audio without intent overrides. */
object LiveClientProvider {
    private fun createClient(callbacks: LiveCallbacks, allowed: () -> Boolean, lockedTaskId: String?): LiveConnection {
        check(allowed()) { "Microphone permission or visibility unavailable" }
        val observed = callbacks.copy(onTiming = { event ->
            callbacks.onTiming(event)
            ClientDiagnosticsReporter.report("live_voice", "voice_timing", event.event,
                details = BackendJson.format.encodeToString(event), level = if (event.event in setOf("playback_error", "capture_error")) "error" else "info")
        })
        return GeminiLiveAudioClient(
            AppConfig.backendWsUrl,
            AppConfig.deviceApiToken,
            observed,
            { AndroidLiveAudio(allowed) },
            lockedTaskId = lockedTaskId,
            speechGate = SpeechStreamGate()
        )
    }

    private val defaultFactory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = { _, callbacks, allowed ->
        createClient(callbacks, allowed, lockedTaskId = null)
    }

    internal var factory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = defaultFactory

    fun create(
        context: Context,
        callbacks: LiveCallbacks,
        recordingAllowed: () -> Boolean,
        lockedTaskId: String? = null
    ): LiveConnection = if (lockedTaskId != null && factory === defaultFactory) {
        createClient(callbacks, recordingAllowed, lockedTaskId)
    } else {
        factory(context, callbacks, recordingAllowed)
    }
}

package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.config.AppConfig
import android.content.Context
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.encodeToString

/** Application dependency boundary, also allowing device tests to replace network/audio without intent overrides. */
object LiveClientProvider {
    internal var factory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = { _, callbacks, allowed ->
        check(allowed()) { "Microphone permission or visibility unavailable" }
        val observed = callbacks.copy(onTiming = { event ->
            callbacks.onTiming(event)
            ClientDiagnosticsReporter.report("live_voice", "voice_timing", event.event,
                details = BackendJson.format.encodeToString(event), level = if (event.event in setOf("playback_error", "capture_error")) "error" else "info")
        })
        GeminiLiveAudioClient(AppConfig.backendWsUrl, AppConfig.deviceApiToken, observed, { AndroidLiveAudio(allowed) })
    }
    fun create(context: Context, callbacks: LiveCallbacks, recordingAllowed: () -> Boolean): LiveConnection = factory(context, callbacks, recordingAllowed)
}

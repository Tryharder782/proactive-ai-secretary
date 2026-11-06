package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.config.AppConfig
import android.content.Context

/** Application dependency boundary, also allowing device tests to replace network/audio without intent overrides. */
object LiveClientProvider {
    internal var factory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = { _, callbacks, allowed ->
        check(allowed()) { "Microphone permission or visibility unavailable" }
        GeminiLiveAudioClient(AppConfig.backendWsUrl, AppConfig.deviceApiToken, callbacks, { AndroidLiveAudio(allowed) })
    }
    fun create(context: Context, callbacks: LiveCallbacks, recordingAllowed: () -> Boolean): LiveConnection = factory(context, callbacks, recordingAllowed)
}

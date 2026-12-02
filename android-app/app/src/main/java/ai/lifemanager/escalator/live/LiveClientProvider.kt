package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.config.AppConfig
import android.content.Context
import ai.lifemanager.escalator.net.AdaptiveBackendRouter
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.BackendNode
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.BackendRoutePolicy
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicReference

/** Application dependency boundary, also allowing device tests to replace network/audio without intent overrides. */
object LiveClientProvider {
    private fun createClient(callbacks: LiveCallbacks, allowed: () -> Boolean, lockedTaskId: String?): LiveConnection {
        check(allowed()) { "Microphone permission or visibility unavailable" }
        val wsCandidates = AdaptiveBackendRouter.wsCandidates()
        val primaryWs = wsCandidates.firstOrNull()?.baseUrl ?: AppConfig.backendWsUrl
        val fallbackWs = wsCandidates.getOrNull(1)?.baseUrl
        val activeHttpBase = AtomicReference(BackendRoutePolicy.toHttpUrl(primaryWs))

        val observed = callbacks.copy(onTiming = { event ->
            callbacks.onTiming(event)
            if (event.event == "provider_ready") {
                val snap = AdaptiveBackendRouter.state.value
                val activeNode = if (snap.pcBaseUrl != null && activeHttpBase.get().equals(snap.pcBaseUrl, ignoreCase = true)) {
                    BackendNode.PC
                } else {
                    BackendNode.GCP
                }
                AdaptiveBackendRouter.recordSuccess(activeNode)
            }
            ClientDiagnosticsReporter.report("live_voice", "voice_timing", event.event,
                details = BackendJson.format.encodeToString(event), level = if (event.event in setOf("playback_error", "capture_error")) "error" else "info")
        })
        val syncImage: suspend (String, AttachedImagePayload?) -> Boolean = { sessionId, image ->
            val rest = MainActivity.restClientFactory?.invoke() ?: BackendOrchestratorRestClient(
                activeHttpBase.get(),
                AppConfig.deviceApiToken
            )
            when (rest.syncLiveSessionImage(sessionId, image)) {
                is BackendResult.Success -> {
                    ClientDiagnosticsReporter.report(
                        source = "live_voice",
                        code = "live_image_synced",
                        message = if (image != null) "Synced screenshot to live session" else "Cleared screenshot from live session",
                        level = "info"
                    )
                    true
                }
                is BackendResult.Failure -> {
                    ClientDiagnosticsReporter.report(
                        source = "live_voice",
                        code = "live_image_sync_failed",
                        message = if (image != null) "Failed syncing screenshot to live session" else "Failed clearing screenshot from live session",
                        level = "warning"
                    )
                    false
                }
            }
        }
        return GeminiLiveAudioClient(
            primaryWs,
            AppConfig.deviceApiToken,
            observed,
            { AndroidLiveAudio(allowed) },
            lockedTaskId = lockedTaskId,
            speechGate = SpeechStreamGate(),
            syncAttachedImage = syncImage,
            fallbackWsUrl = fallbackWs,
            onActiveWsUrlChanged = { wsUrl -> activeHttpBase.set(BackendRoutePolicy.toHttpUrl(wsUrl)) },
            onPrimaryConnectionFailed = { reason -> AdaptiveBackendRouter.recordPcFailure("live_ws_$reason") }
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

@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.live.GeminiLiveAudioClient
import ai.lifemanager.escalator.voice.ui.PowerButtonVoiceOverlaySheet
import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView

class ProactivePowerButtonSession(context: Context) : VoiceInteractionSession(context) {

    private var liveClient: GeminiLiveAudioClient? = null
    private val transcriptState = mutableStateOf("Слушаю... Говори без воды.")
    private val lastExecutedToolState = mutableStateOf<String?>(null)

    override fun onCreateContentView(): View {
        return ComposeView(context).apply {
            setContent {
                PowerButtonVoiceOverlaySheet(
                    transcript = transcriptState.value,
                    lastToolBadge = lastExecutedToolState.value,
                    onDismiss = { hide() }
                )
            }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        liveClient = GeminiLiveAudioClient(
            backendWsUrl = "wss://api.lifemanager.ai",
            deviceToken = BuildConfig.DEVICE_API_TOKEN,
            onTranscriptUpdate = { text -> transcriptState.value = text },
            onToolCallExecuted = { name, toolArgs ->
                lastExecutedToolState.value = "Выполнено: $name"
                // If Orchestrator armed an alarm during live voice, schedule it locally on device
                if (name == "sync_android_alarm_state") {
                    ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.scheduleFromJson(
                        context = context,
                        directiveJson = toolArgs
                    )
                }
            }
        ).also { it.startFullDuplexStream() }
    }

    override fun onHide() {
        liveClient?.stopFullDuplexStream()
        liveClient = null
        super.onHide()
    }
}

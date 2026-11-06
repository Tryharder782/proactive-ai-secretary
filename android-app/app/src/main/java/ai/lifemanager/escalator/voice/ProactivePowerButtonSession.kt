@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.live.GeminiLiveAudioClient
import ai.lifemanager.escalator.voice.ui.PowerButtonVoiceOverlaySheet
import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

class ProactivePowerButtonSession(
    context: Context,
    private val createConnection: ((String) -> Unit, (String, JSONObject) -> Unit) -> VoiceSessionConnection = { onTranscript, onTool ->
        val client = GeminiLiveAudioClient(
            backendWsUrl = AppConfig.backendWsUrl,
            deviceToken = AppConfig.deviceApiToken,
            onTranscriptUpdate = onTranscript,
            onToolCallExecuted = onTool
        )
        object : VoiceSessionConnection {
            override fun start() = client.startFullDuplexStream()
            override fun close() = client.stopFullDuplexStream()
        }
    }
) : VoiceInteractionSession(context) {

    private val viewLifecycleOwner = VoiceSessionLifecycleOwner()
    private var contentView: ComposeView? = null
    private var liveConnection: VoiceSessionConnection? = null
    private val transcriptState = mutableStateOf("Слушаю... Говори без воды.")
    private val lastExecutedToolState = mutableStateOf<String?>(null)

    override fun onCreateContentView(): View {
        check(viewLifecycleOwner.lifecycle.currentState != Lifecycle.State.DESTROYED)
        contentView?.disposeComposition()
        // WindowRecomposer searches from the content root, above the ComposeView itself.
        window.window?.decorView?.apply {
            setViewTreeLifecycleOwner(viewLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
        }
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(viewLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PowerButtonVoiceOverlaySheet(
                    transcript = transcriptState.value,
                    lastToolBadge = lastExecutedToolState.value,
                    onDismiss = { hide() }
                )
            }
            contentView = this
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (viewLifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        viewLifecycleOwner.show()
        // The framework may deliver onShow again while this same window is already visible.
        if (liveConnection != null) return
        val connection = createConnection(
            { text -> transcriptState.value = text },
            { name, toolArgs ->
                lastExecutedToolState.value = "Выполнено: $name"
                // If Orchestrator armed an alarm during live voice, schedule it locally on device
                if (name == "sync_android_alarm_state") {
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.scheduleFromJson(context, toolArgs)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            lastExecutedToolState.value = "Будильник не установлен. Проверьте разрешения в настройках приложения."
                        }
                    }
                }
            }
        )
        liveConnection = connection
        try {
            connection.start()
        } catch (error: Exception) {
            closeConnection()
            throw error
        }
    }

    override fun onHide() {
        try {
            closeConnection()
        } finally {
            viewLifecycleOwner.hide()
            super.onHide()
        }
    }

    override fun onDestroy() {
        try {
            closeConnection()
        } finally {
            viewLifecycleOwner.destroy()
            contentView?.disposeComposition()
            contentView = null
            super.onDestroy()
        }
    }

    private fun closeConnection() {
        val connection = liveConnection
        liveConnection = null
        connection?.close()
    }
}

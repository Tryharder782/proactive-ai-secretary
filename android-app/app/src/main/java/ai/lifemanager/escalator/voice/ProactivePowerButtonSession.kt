@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.live.LiveCallbacks
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.voice.ui.PowerButtonVoiceOverlaySheet
import android.Manifest
import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.BuildConfig
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

class ProactivePowerButtonSession(
    context: Context,
    private val captureHost: VoiceCaptureHost? = context as? VoiceCaptureHost,
    private val createConnection: ((LiveCallbacks) -> LiveConnection)? = null
) : VoiceInteractionSession(context) {

    private val viewLifecycleOwner = VoiceSessionLifecycleOwner()
    private var contentView: ComposeView? = null
    private var liveConnection: LiveConnection? = null
    private var captureClaimed = false
    private val transcriptState = mutableStateOf("Голосовой разговор")
    private val recognizedPhraseState = mutableStateOf<String?>(null)
    private val lastExecutedToolState = mutableStateOf<String?>(null)
    private val activeStudyTaskIdState = mutableStateOf<String?>(null)
    private val connectionState = mutableStateOf(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен"))
    private val toolFailed = mutableStateOf(false)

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
                val studyTaskId = activeStudyTaskIdState.value
                PowerButtonVoiceOverlaySheet(
                    transcript = transcriptState.value,
                    recognizedPhrase = recognizedPhraseState.value,
                    lastToolBadge = lastExecutedToolState.value,
                    onDismiss = { hide() },
                    connectionMessage = connectionState.value.message,
                    toolFailed = toolFailed.value,
                    onRetry = if (!connectionState.value.isRunning) ({ closeConnection(); startConnection() }) else null,
                    onFinishTurn = if (connectionState.value.isRunning && (connectionState.value.captureStarted || connectionState.value.phase == LiveConnectionState.Phase.CONNECTED) && !connectionState.value.inputPaused) ({ liveConnection?.finishUserTurn() }) else null,
                    onResumeTurn = if (connectionState.value.phase == LiveConnectionState.Phase.CONNECTED && connectionState.value.inputPaused) ({ liveConnection?.resumeUserTurn() }) else null,
                    onOpenStudySprint = studyTaskId?.let { taskId -> { openStudySprint(taskId) } }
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
        startConnection()
    }

    private fun startConnection() {
        recognizedPhraseState.value = null
        try {
            if (!captureClaimed && captureHost != null) {
                captureHost.acquireCapture(this)
                captureClaimed = true
            }
        } catch (error: RuntimeException) {
            if (BuildConfig.DEBUG) android.util.Log.w("VoiceCapture", "Foreground microphone promotion failed", error)
            connectionState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, context.getString(R.string.voice_capture_unavailable))
            ClientDiagnosticsReporter.report("power_button_live", "capture_foreground_unavailable", "Microphone foreground promotion failed")
            return
        }
        val allowed = { viewLifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        val connection = LiveConversation(context, null, "Пора вернуться к задаче.", allowed,
            onTranscript = {
                if (it.startsWith("Вы: ")) recognizedPhraseState.value = it.removePrefix("Вы: ").take(2048)
                transcriptState.value = it
            },
            onState = { state ->
                connectionState.value = state
                if (state.phase in setOf(LiveConnectionState.Phase.ERROR, LiveConnectionState.Phase.ENDED, LiveConnectionState.Phase.STOPPED)) releaseCapture()
                if (state.phase == LiveConnectionState.Phase.ERROR) {
                    ClientDiagnosticsReporter.report("power_button_live", "live_connection_error", state.message)
                }
            },
            onAction = { action ->
                toolFailed.value = action is LiveToolAction.Rejected
                if (action is LiveToolAction.Rejected) {
                    ClientDiagnosticsReporter.report("power_button_live", "tool_rejected", action.message)
                }
                if (action is LiveToolAction.StudyStarted) {
                    activeStudyTaskIdState.value = action.session.taskId
                }
                lastExecutedToolState.value = when (action) {
                    is LiveToolAction.TimerCancelled -> "Таймер остановлен на этом телефоне"
                    is LiveToolAction.Rejected -> action.message
                    is LiveToolAction.TaskCreated -> when {
                        action.directive?.timerSeconds != null -> "Таймер сохранён на телефоне: ${action.title}"
                        action.timerSeconds != null -> when (action.clockStatus) {
                            ai.lifemanager.escalator.live.ClockTimerRequestStatus.REQUEST_SENT -> "Напоминание сохранено; в Часы отправлен запрос. Запуск таймера не подтверждён: ${action.title}"
                            else -> "Напоминание сохранено; таймер в Часах не подтверждён: ${action.title}"
                        }
                        action.directive != null -> "Задача и будильник сохранены: ${action.title}"
                        else -> "Задача создана: ${action.title}"
                    }
                    is LiveToolAction.Rescheduled -> "Перенос подтверждён: ${action.confirmation.fallbackAction}"
                    is LiveToolAction.AlarmSynced -> "Будильник сохранён на телефоне"
                    is LiveToolAction.StudyStarted -> action.session.openingQuestion
                    is LiveToolAction.Other -> "Команда подтверждена сервером"
                }
            },
            createConnection = createConnection ?: { callbacks -> LiveClientProvider.create(context, callbacks, allowed) }
        )
        liveConnection = connection
        try {
            connection.start()
        } catch (error: Exception) {
            closeConnection()
            connectionState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Проверьте разрешение микрофона и подключитесь снова.")
        }
    }

    private fun openStudySprint(taskId: String) {
        hide()
        context.startActivity(
            Intent(context, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, taskId)
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    override fun onHide() {
        try {
            closeConnection()
        } finally {
            releaseCapture()
            viewLifecycleOwner.hide()
            super.onHide()
        }
    }

    override fun onDestroy() {
        try {
            closeConnection()
        } finally {
            releaseCapture()
            viewLifecycleOwner.destroy()
            contentView?.disposeComposition()
            contentView = null
            super.onDestroy()
        }
    }

    private fun closeConnection() {
        recognizedPhraseState.value = null
        val connection = liveConnection
        liveConnection = null
        connection?.close()
        connectionState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
    }

    private fun releaseCapture() {
        if (!captureClaimed) return
        captureClaimed = false
        try { captureHost?.releaseCapture(this) }
        catch (_: RuntimeException) { ClientDiagnosticsReporter.report("power_button_live", "capture_foreground_release_failed", "Microphone foreground release failed") }
    }
}

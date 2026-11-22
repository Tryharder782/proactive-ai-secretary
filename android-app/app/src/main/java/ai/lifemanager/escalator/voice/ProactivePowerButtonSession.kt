@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ImageAttachmentResult
import ai.lifemanager.escalator.assist.ImageEncoder
import ai.lifemanager.escalator.assist.LiveActionFormatter
import ai.lifemanager.escalator.assist.ScreenshotBlackoutDetector
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.live.LiveCallbacks
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.voice.ui.PowerButtonVoiceOverlaySheet
import android.Manifest
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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

    private val textInputState = mutableStateOf("")
    private val availableScreenshotState = mutableStateOf<AttachedImagePayload?>(null)
    private val availableScreenshotPreviewState = mutableStateOf<Bitmap?>(null)
    private val attachedScreenshotState = mutableStateOf<AttachedImagePayload?>(null)
    private val attachedScreenshotPreviewState = mutableStateOf<Bitmap?>(null)
    private val screenshotStatusMessageState = mutableStateOf<String?>(null)
    private val textBusyState = mutableStateOf(false)
    private val textReplyState = mutableStateOf<String?>(null)
    private val textToolBadgeState = mutableStateOf<String?>(null)
    private val textToolFailedState = mutableStateOf(false)
    private val previousInteractionIdState = mutableStateOf<String?>(null)
    private var textJob: Job? = null
    private var screenshotJob: Job? = null
    private var openGeneration = 0L
    private val openGenerationState = mutableLongStateOf(0L)
    private var sessionVisible = false
    private var assistWindowTopPx: Int? = null
    private var assistWindowBottomPx: Int? = null
    private var assistBlockedMainWindow = false

    override fun onCreateContentView(): View {
        check(viewLifecycleOwner.lifecycle.currentState != Lifecycle.State.DESTROYED)
        contentView?.disposeComposition()
        // WindowRecomposer searches from the content root, above the ComposeView itself.
        window.window?.let { hostWindow ->
            @Suppress("DEPRECATION")
            runCatching { hostWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
            hostWindow.decorView.apply {
                setViewTreeLifecycleOwner(viewLifecycleOwner)
                setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
            }
        }
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(viewLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val studyTaskId = activeStudyTaskIdState.value
                PowerButtonVoiceOverlaySheet(
                    transcript = transcriptState.value,
                    lastToolBadge = lastExecutedToolState.value,
                    onDismiss = { hide() },
                    connectionMessage = connectionState.value.message,
                    toolFailed = toolFailed.value,
                    onRetry = if (!connectionState.value.isRunning) ({ closeConnection(); startConnection() }) else null,
                    onToggleMicrophone = if (connectionState.value.isRunning &&
                        (connectionState.value.captureStarted || connectionState.value.phase == LiveConnectionState.Phase.CONNECTED)
                    ) ({ liveConnection?.setMicrophoneEnabled(connectionState.value.inputPaused) }) else null,
                    isMicrophoneEnabled = connectionState.value.isRunning && !connectionState.value.inputPaused,
                    onOpenStudySprint = studyTaskId?.let { taskId -> { openStudySprint(taskId) } },
                    recognizedPhrase = recognizedPhraseState.value,
                    textInput = textInputState.value,
                    onTextInputChange = { textInputState.value = it },
                    availableScreenshot = availableScreenshotState.value,
                    availableScreenshotPreview = availableScreenshotPreviewState.value,
                    attachedScreenshot = attachedScreenshotState.value,
                    attachedScreenshotPreview = attachedScreenshotPreviewState.value,
                    screenshotStatusMessage = screenshotStatusMessageState.value,
                    textBusy = textBusyState.value,
                    textReply = textReplyState.value,
                    textToolBadge = textToolBadgeState.value,
                    textToolFailed = textToolFailedState.value,
                    hasActiveTextSession = previousInteractionIdState.value != null,
                    onTextFieldFocused = {
                        if (liveConnection != null) {
                            closeConnection()
                            releaseCapture()
                        }
                    },
                    onAttachCapturedScreenshot = if (availableScreenshotState.value != null) ::attachCapturedScreenshot else null,
                    onClearAttachedScreenshot = ::clearAttachedScreenshot,
                    onSubmitText = ::submitTextTurn,
                    onCancelText = ::cancelTextTurn,
                    onResetTextSession = {
                        previousInteractionIdState.value = null
                        textToolBadgeState.value = null
                        textToolFailedState.value = false
                        textReplyState.value = null
                        activeStudyTaskIdState.value = null
                        screenshotStatusMessageState.value = null
                    },
                    scrollResetKey = openGenerationState.longValue,
                    isVoiceActive = connectionState.value.isRunning,
                    voiceTurnStage = connectionState.value.stage
                )
            }
            contentView = this
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (viewLifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val wasVisible = sessionVisible
        sessionVisible = true
        if (!wasVisible) {
            resetSessionUiState()
        }
        viewLifecycleOwner.show()
        ClientDiagnosticsReporter.report(
            source = "power_button_assist",
            code = "session_shown",
            message = "VoiceInteractionSession opened",
            details = buildJsonObject {
                put("show_flags", showFlags)
                put("with_assist_flag", (showFlags and SHOW_WITH_ASSIST) != 0)
                put("with_screenshot_flag", (showFlags and SHOW_WITH_SCREENSHOT) != 0)
            }.toString(),
            level = "info"
        )
        // The framework may deliver onShow again while this same window is already visible.
        if (liveConnection != null) return
        startConnection()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        val mainWindow = selectMainAssistWindow(state.assistStructure)
        assistWindowTopPx = mainWindow?.top
        assistWindowBottomPx = mainWindow?.let { it.top + it.height }
        assistBlockedMainWindow = mainWindow?.rootViewNode?.let {
            it.isAssistBlocked && !hasValidAssistUi(it)
        } == true
        if (assistBlockedMainWindow && (availableScreenshotState.value != null || attachedScreenshotState.value != null)) {
            clearScreenshots()
            screenshotStatusMessageState.value = PROTECTED_SCREENSHOT_MESSAGE
            ClientDiagnosticsReporter.report(
                source = "power_button_assist",
                code = "assist_screenshot_protected_blackout",
                message = "AssistStructure reported blocked main window without valid UI",
                details = mainWindow?.let { "${it.width}x${it.height}" },
                level = "info"
            )
        }
        ClientDiagnosticsReporter.report(
            source = "power_button_assist",
            code = "assist_context_received",
            message = "Assist context delivered",
            details = buildJsonObject {
                put("has_data", state.assistData != null)
                put("has_structure", state.assistStructure != null)
                put("has_content", state.assistContent != null)
                put("assist_blocked", assistBlockedMainWindow)
            }.toString(),
            level = "info"
        )
    }

    override fun onAssistStructureFailure(failure: Throwable?) {
        super.onAssistStructureFailure(failure)
        ClientDiagnosticsReporter.report(
            source = "power_button_assist",
            code = "assist_structure_failure",
            message = "AssistStructure delivery failed",
            details = failure?.javaClass?.simpleName,
            level = "warning"
        )
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        screenshotJob?.cancel()
        if (screenshot == null) {
            clearScreenshots()
            screenshotStatusMessageState.value = PROTECTED_SCREENSHOT_MESSAGE
            ClientDiagnosticsReporter.report(
                source = "power_button_assist",
                code = "assist_screenshot_unavailable",
                message = "System returned null assist screenshot",
                level = "info"
            )
            return
        }
        val bitmapCopy = screenshot.copy(Bitmap.Config.ARGB_8888, false) ?: return
        val requestGen = openGeneration
        val topPx = assistWindowTopPx
        val bottomPx = assistWindowBottomPx
        val blocked = assistBlockedMainWindow
        val srcWidth = bitmapCopy.width
        val srcHeight = bitmapCopy.height
        screenshotJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (isProtectedBlackout, encoded) = withContext(Dispatchers.Default) {
                    try {
                        val blackout = blocked || ScreenshotBlackoutDetector.isLikelyProtectedBlackout(
                            bitmap = bitmapCopy,
                            focusedWindowTopPx = topPx,
                            focusedWindowBottomPx = bottomPx,
                            assistBlocked = blocked
                        )
                        if (blackout) {
                            true to null
                        } else {
                            false to ImageEncoder.encodeBitmap(bitmapCopy, "power_button_assist")
                        }
                    } finally {
                        if (!bitmapCopy.isRecycled) bitmapCopy.recycle()
                    }
                }
                if (requestGen != openGeneration) {
                    (encoded as? ImageAttachmentResult.Ready)?.preview?.let {
                        if (!it.isRecycled) it.recycle()
                    }
                    return@launch
                }
                if (isProtectedBlackout) {
                    clearScreenshots()
                    screenshotStatusMessageState.value = PROTECTED_SCREENSHOT_MESSAGE
                    ClientDiagnosticsReporter.report(
                        source = "power_button_assist",
                        code = "assist_screenshot_protected_blackout",
                        message = "Detected protected or blacked-out assist screenshot",
                        details = "${srcWidth}x${srcHeight}",
                        level = "info"
                    )
                    return@launch
                }
                when (encoded) {
                    is ImageAttachmentResult.Ready -> {
                        clearAvailableScreenshot()
                        availableScreenshotState.value = encoded.payload
                        availableScreenshotPreviewState.value = encoded.preview
                        screenshotStatusMessageState.value = null
                    }
                    is ImageAttachmentResult.Failed -> {
                        screenshotStatusMessageState.value = encoded.message
                    }
                    null -> Unit
                }
            } finally {
                if (requestGen == openGeneration) {
                    screenshotJob = null
                }
            }
        }
    }

    private fun attachCapturedScreenshot() {
        val payload = availableScreenshotState.value ?: return
        val preview = availableScreenshotPreviewState.value ?: return
        attachedScreenshotState.value = payload
        attachedScreenshotPreviewState.value = preview.copy(Bitmap.Config.ARGB_8888, false)
        screenshotStatusMessageState.value = if (liveConnection != null) "Скриншот прикреплён (голос и текст)" else null
        liveConnection?.setAttachedImage(payload)
        ClientDiagnosticsReporter.report(
            source = "power_button_assist",
            code = "assist_screenshot_attached",
            message = "User attached captured assist screenshot",
            details = buildJsonObject {
                put("width", payload.width)
                put("height", payload.height)
                put("byte_count", payload.byteCount)
            }.toString(),
            level = "info"
        )
    }

    private fun clearAttachedScreenshot() {
        attachedScreenshotPreviewState.value?.let {
            if (!it.isRecycled && it !== availableScreenshotPreviewState.value) it.recycle()
        }
        attachedScreenshotPreviewState.value = null
        attachedScreenshotState.value = null
        screenshotStatusMessageState.value = null
        liveConnection?.setAttachedImage(null)
    }

    private fun clearAvailableScreenshot() {
        availableScreenshotPreviewState.value?.let { if (!it.isRecycled) it.recycle() }
        availableScreenshotPreviewState.value = null
        availableScreenshotState.value = null
    }

    private fun clearScreenshots() {
        clearAttachedScreenshot()
        clearAvailableScreenshot()
        screenshotStatusMessageState.value = null
    }

    private fun submitTextTurn() {
        if (textBusyState.value) return
        val query = textInputState.value
        val image = attachedScreenshotState.value
        if (query.isBlank() && image == null) return
        if (liveConnection != null) {
            closeConnection()
            releaseCapture()
        }
        textBusyState.value = true
        textToolBadgeState.value = null
        textToolFailedState.value = false
        val restClient = MainActivity.restClientFactory?.invoke() ?: BackendOrchestratorRestClient(
            baseUrl = AppConfig.backendBaseUrl,
            deviceToken = AppConfig.deviceApiToken
        )
        val requestGen = openGeneration
        textJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val outcome = AssistantTurnCoordinator.submit(
                    context = context.applicationContext,
                    restClient = restClient,
                    text = query,
                    image = image,
                    triggerSource = TriggerSource.ASSIST_OVERLAY,
                    previousInteractionId = previousInteractionIdState.value,
                    entrySource = "power_button_assist"
                )
                if (requestGen != openGeneration) return@launch
                when (outcome) {
                    is AssistantTurnOutcome.Answer -> {
                        textReplyState.value = outcome.reply
                        previousInteractionIdState.value = outcome.interactionId ?: previousInteractionIdState.value
                        textToolBadgeState.value = outcome.toolBadge
                        textToolFailedState.value = outcome.warningMessage != null
                        if (outcome.studyTaskId != null) activeStudyTaskIdState.value = outcome.studyTaskId
                        textInputState.value = ""
                        clearAttachedScreenshot()
                    }
                    is AssistantTurnOutcome.Cancelled -> {
                        textReplyState.value = "Запрос отменён."
                    }
                    is AssistantTurnOutcome.Failed -> {
                        textToolFailedState.value = true
                        textToolBadgeState.value = outcome.message
                    }
                }
            } catch (_: CancellationException) {
                if (requestGen == openGeneration) {
                    textReplyState.value = "Запрос отменён."
                }
            } finally {
                if (requestGen == openGeneration) {
                    textBusyState.value = false
                    textJob = null
                }
            }
        }
    }

    private fun cancelTextTurn() {
        textJob?.cancel()
        textJob = null
        textBusyState.value = false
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
                if (action is LiveToolAction.QuestionAnswered) {
                    textReplyState.value = action.answer
                }
                lastExecutedToolState.value = LiveActionFormatter.formatBadge(action)
            },
            createConnection = createConnection ?: { callbacks -> LiveClientProvider.create(context, callbacks, allowed) }
        )
        liveConnection = connection
        try {
            connection.start()
            attachedScreenshotState.value?.let(connection::setAttachedImage)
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
            sessionVisible = false
            resetSessionUiState()
            closeConnection()
        } finally {
            releaseCapture()
            viewLifecycleOwner.hide()
            super.onHide()
        }
    }

    override fun onDestroy() {
        try {
            sessionVisible = false
            resetSessionUiState()
            closeConnection()
        } finally {
            releaseCapture()
            viewLifecycleOwner.destroy()
            contentView?.disposeComposition()
            contentView = null
            super.onDestroy()
        }
    }

    private fun resetSessionUiState() {
        // Bump generation before cancelling in-flight jobs so hide cleanup never writes "Запрос отменён." for the next open.
        openGeneration += 1L
        openGenerationState.longValue = openGeneration
        cancelTextTurn()
        screenshotJob?.cancel()
        screenshotJob = null
        clearScreenshots()
        transcriptState.value = "Голосовой разговор"
        recognizedPhraseState.value = null
        lastExecutedToolState.value = null
        activeStudyTaskIdState.value = null
        toolFailed.value = false
        textInputState.value = ""
        textReplyState.value = null
        textToolBadgeState.value = null
        textToolFailedState.value = false
        previousInteractionIdState.value = null
        textBusyState.value = false
        assistWindowTopPx = null
        assistWindowBottomPx = null
        assistBlockedMainWindow = false
    }

    private fun selectMainAssistWindow(structure: AssistStructure?): AssistStructure.WindowNode? {
        if (structure == null || structure.windowNodeCount <= 0) return null
        var bestNonSystem: AssistStructure.WindowNode? = null
        var bestNonSystemArea = -1L
        var bestAny: AssistStructure.WindowNode? = null
        var bestAnyArea = -1L
        for (i in 0 until structure.windowNodeCount) {
            val windowNode = structure.getWindowNodeAt(i)
            val area = windowNode.width.toLong().coerceAtLeast(0L) * windowNode.height.toLong().coerceAtLeast(0L)
            if (area > bestAnyArea) {
                bestAny = windowNode
                bestAnyArea = area
            }
            val pkg = windowNode.rootViewNode?.idPackage
            if (pkg != "com.android.systemui" && area > bestNonSystemArea) {
                bestNonSystem = windowNode
                bestNonSystemArea = area
            }
        }
        return bestNonSystem ?: bestAny
    }

    private fun hasValidAssistUi(node: AssistStructure.ViewNode?): Boolean {
        if (node == null || node.isAssistBlocked) return false
        if (!node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()) return true
        for (i in 0 until node.childCount) {
            if (hasValidAssistUi(node.getChildAt(i))) return true
        }
        return false
    }

    companion object {
        private const val PROTECTED_SCREENSHOT_MESSAGE =
            "Содержимое экрана защищено (FLAG_SECURE) или скриншот недоступен."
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

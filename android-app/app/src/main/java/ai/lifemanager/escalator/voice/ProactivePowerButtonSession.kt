@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.assist.AssistOverlayHandoff
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.AttachmentEncoder
import ai.lifemanager.escalator.assist.AttachmentPickerAction
import ai.lifemanager.escalator.assist.ComposerAttachment
import ai.lifemanager.escalator.assist.ImageAttachmentResult
import ai.lifemanager.escalator.assist.ImageEncoder
import ai.lifemanager.escalator.assist.ReplySpeaker
import ai.lifemanager.escalator.assist.ScreenshotBlackoutDetector
import ai.lifemanager.escalator.config.AppConfig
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
import android.view.ViewTreeObserver
import android.view.Window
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
    private val createDictation: ((VoiceDictationCallbacks) -> VoiceDictationClient)? = null
) : VoiceInteractionSession(context) {

    private val viewLifecycleOwner = VoiceSessionLifecycleOwner()
    private var contentView: ComposeView? = null
    private var dictationClient: VoiceDictationClient? = null
    private var captureClaimed = false
    private val draftState = mutableStateOf(VoiceDraftComposer.State())
    private var dictationToken = 0L
    private val lastSubmittedPromptState = mutableStateOf<String?>(null)
    private val isSpeakingReplyState = mutableStateOf(false)
    private val replySpeaker = ReplySpeaker(context) { isSpeakingReplyState.value = it }

    private val availableScreenshotState = mutableStateOf<AttachedImagePayload?>(null)
    private val availableScreenshotPreviewState = mutableStateOf<Bitmap?>(null)
    private val attachmentsState = mutableStateOf<List<ComposerAttachment>>(emptyList())
    private val screenshotStatusMessageState = mutableStateOf<String?>(null)
    private val attachmentStatusIsErrorState = mutableStateOf(false)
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
    private var attachedDecorView: View? = null
    private var decorAttachListener: View.OnAttachStateChangeListener? = null
    private var decorFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null

    private fun applySoftInputMode(hostWindow: Window) {
        val desiredMode =
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        @Suppress("DEPRECATION")
        runCatching { hostWindow.setDecorFitsSystemWindows(false) }
        runCatching { hostWindow.setSoftInputMode(desiredMode) }
        runCatching {
            val attrs = hostWindow.attributes
            if (attrs.softInputMode != desiredMode) {
                attrs.softInputMode = desiredMode
                hostWindow.attributes = attrs
            }
        }
    }

    private fun detachHostWindowListeners() {
        val prev = attachedDecorView ?: return
        decorAttachListener?.let { prev.removeOnAttachStateChangeListener(it) }
        decorFocusListener?.let { listener ->
            if (prev.viewTreeObserver.isAlive) {
                prev.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            }
        }
        attachedDecorView = null
        decorAttachListener = null
        decorFocusListener = null
    }

    private fun configureHostWindow() {
        // WindowRecomposer searches from the content root, above the ComposeView itself.
        window.window?.let { hostWindow ->
            applySoftInputMode(hostWindow)
            val decor = hostWindow.decorView
            decor.setViewTreeLifecycleOwner(viewLifecycleOwner)
            decor.setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
            if (attachedDecorView !== decor) {
                detachHostWindowListeners()
                val attachListener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        window.window?.let(::applySoftInputMode)
                    }

                    override fun onViewDetachedFromWindow(v: View) = Unit
                }
                val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                    if (hasFocus) {
                        window.window?.let(::applySoftInputMode)
                    }
                }
                decor.addOnAttachStateChangeListener(attachListener)
                if (decor.viewTreeObserver.isAlive) {
                    decor.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
                }
                attachedDecorView = decor
                decorAttachListener = attachListener
                decorFocusListener = focusListener
            }
            decor.post { window.window?.let(::applySoftInputMode) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ClientDiagnosticsReporter.init(context.applicationContext)
        ClientDiagnosticsReporter.installCrashHandler()
    }

    override fun onCreateContentView(): View {
        check(viewLifecycleOwner.lifecycle.currentState != Lifecycle.State.DESTROYED)
        contentView?.disposeComposition()
        configureHostWindow()
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(viewLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(viewLifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val draft = draftState.value
                val dState = draft.dictation
                PowerButtonVoiceOverlaySheet(
                    onDismiss = { hide() },
                    isListening = draft.isListening,
                    isPaused = draft.isPaused,
                    manualConfirmationRequired = draft.manualConfirmationRequired,
                    dictationStatusMessage = if (dState.phase != DictationState.Phase.ERROR) dState.message else null,
                    dictationErrorMessage = if (dState.phase == DictationState.Phase.ERROR) dState.message else null,
                    onRetryVoice = if (!draft.isListening && dState.phase == DictationState.Phase.ERROR) ({ startDictation() }) else null,
                    onToggleVoiceInput = ::toggleVoiceInput,
                    lastSubmittedPrompt = lastSubmittedPromptState.value,
                    textInput = draft.text,
                    onTextInputChange = ::handleUserTextChanged,
                    availableScreenshot = availableScreenshotState.value,
                    availableScreenshotPreview = availableScreenshotPreviewState.value,
                    attachments = attachmentsState.value,
                    screenshotStatusMessage = screenshotStatusMessageState.value,
                    attachmentStatusIsError = attachmentStatusIsErrorState.value,
                    textBusy = textBusyState.value,
                    textReply = textReplyState.value,
                    textToolBadge = textToolBadgeState.value,
                    textToolFailed = textToolFailedState.value,
                    hasActiveTextSession = previousInteractionIdState.value != null,
                    isSpeakingReply = isSpeakingReplyState.value,
                    onToggleSpeakReply = {
                        textReplyState.value?.let(replySpeaker::toggle)
                    },
                    onTextFieldFocused = ::pauseDictationForTyping,
                    onAttachCapturedScreenshot = if (availableScreenshotState.value != null) ::attachCapturedScreenshot else null,
                    onPickMedia = { handoffToAttachmentPicker(AttachmentPickerAction.MEDIA) },
                    onPickFiles = { handoffToAttachmentPicker(AttachmentPickerAction.FILE) },
                    onRemoveAttachment = ::removeAttachment,
                    onSubmitText = { submitTextTurn() },
                    onCancelText = ::cancelTextTurn,
                    onResetTextSession = {
                        replySpeaker.stop()
                        previousInteractionIdState.value = null
                        lastSubmittedPromptState.value = null
                        textToolBadgeState.value = null
                        textToolFailedState.value = false
                        textReplyState.value = null
                        screenshotStatusMessageState.value = null
                        attachmentStatusIsErrorState.value = false
                    },
                    scrollResetKey = openGenerationState.longValue
                )
            }
            contentView = this
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (viewLifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        configureHostWindow()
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
        if (dictationClient != null) return
        startDictation()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        val mainWindow = selectMainAssistWindow(state.assistStructure)
        assistWindowTopPx = mainWindow?.top
        assistWindowBottomPx = mainWindow?.let { it.top + it.height }
        assistBlockedMainWindow = mainWindow?.rootViewNode?.let {
            it.isAssistBlocked && !hasValidAssistUi(it)
        } == true
        if (assistBlockedMainWindow && (availableScreenshotState.value != null || attachmentsState.value.any { it.source == ComposerAttachment.Source.SCREENSHOT })) {
            clearScreenshots()
            attachmentStatusIsErrorState.value = true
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
            attachmentStatusIsErrorState.value = false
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
                    attachmentStatusIsErrorState.value = true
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
                        attachmentStatusIsErrorState.value = false
                    }
                    is ImageAttachmentResult.Failed -> {
                        attachmentStatusIsErrorState.value = true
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
        if (attachmentsState.value.any { it.source == ComposerAttachment.Source.SCREENSHOT }) return
        AttachmentEncoder.checkCanAdd(attachmentsState.value, payload.byteCount)?.let { err ->
            attachmentStatusIsErrorState.value = true
            screenshotStatusMessageState.value = err
            return
        }
        val copy = preview.takeUnless { it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)
        attachmentsState.value = attachmentsState.value + ComposerAttachment.fromScreenshot(payload, copy)
        screenshotStatusMessageState.value = null
        attachmentStatusIsErrorState.value = false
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

    private fun removeAttachment(id: String) {
        val current = attachmentsState.value
        val removed = current.firstOrNull { it.id == id } ?: return
        removed.previewBitmap?.let {
            if (!it.isRecycled && it !== availableScreenshotPreviewState.value) it.recycle()
        }
        attachmentsState.value = current.filterNot { it.id == id }
        screenshotStatusMessageState.value = null
        attachmentStatusIsErrorState.value = false
    }

    private fun clearAttachedItems() {
        attachmentsState.value.forEach { item ->
            item.previewBitmap?.let {
                if (!it.isRecycled && it !== availableScreenshotPreviewState.value) it.recycle()
            }
        }
        attachmentsState.value = emptyList()
        screenshotStatusMessageState.value = null
        attachmentStatusIsErrorState.value = false
    }

    private fun clearAvailableScreenshot() {
        availableScreenshotPreviewState.value?.let { if (!it.isRecycled) it.recycle() }
        availableScreenshotPreviewState.value = null
        availableScreenshotState.value = null
    }

    private fun clearScreenshots() {
        clearAttachedItems()
        clearAvailableScreenshot()
        screenshotStatusMessageState.value = null
        attachmentStatusIsErrorState.value = false
    }

    private fun handoffToAttachmentPicker(action: AttachmentPickerAction) {
        if (textBusyState.value) return
        if (attachmentsState.value.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            attachmentStatusIsErrorState.value = true
            screenshotStatusMessageState.value = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
            return
        }
        closeDictation()
        replySpeaker.stop()
        val payload = AssistOverlayHandoff.Payload(
            pickerAction = action,
            draftText = draftState.value.text,
            availableScreenshot = availableScreenshotState.value,
            availableScreenshotPreview = availableScreenshotPreviewState.value
                ?.takeUnless { it.isRecycled }
                ?.copy(Bitmap.Config.ARGB_8888, false),
            attachments = attachmentsState.value.map { it.copyPreviewForTransfer() },
            previousInteractionId = previousInteractionIdState.value,
            lastSubmittedPrompt = lastSubmittedPromptState.value,
            textReply = textReplyState.value,
            textToolBadge = textToolBadgeState.value,
            textToolFailed = textToolFailedState.value
        )
        val handoffId = AssistOverlayHandoff.stage(payload)
        ClientDiagnosticsReporter.report(
            source = "power_button_assist",
            code = "assist_attachment_handoff",
            message = "Handing off overlay to QuickAssistOverlayActivity for attachment picker",
            details = buildJsonObject {
                put("picker_action", action.name.lowercase())
                put("attachment_count", payload.attachments.size)
                put("has_screen", payload.availableScreenshot != null)
            }.toString(),
            level = "info"
        )
        val intent = Intent(context, QuickAssistOverlayActivity::class.java)
            .setAction(QuickAssistOverlayActivity.ACTION_HANDOFF_ATTACH)
            .putExtra(QuickAssistOverlayActivity.EXTRA_HANDOFF_ID, handoffId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { startAssistantActivity(intent) }.isSuccess ||
            runCatching { context.startActivity(intent) }.isSuccess
        if (!launched) {
            AssistOverlayHandoff.clear()
            attachmentStatusIsErrorState.value = true
            screenshotStatusMessageState.value = "Не удалось открыть выбор вложений."
            return
        }
        hide()
    }

    private fun submitTextTurn(overrideText: String? = null) {
        if (textBusyState.value) return
        val query = (overrideText ?: draftState.value.text).trim()
        val currentAttachments = attachmentsState.value
        if (query.isEmpty() && currentAttachments.isEmpty()) return
        closeDictation()
        replySpeaker.stop()
        lastSubmittedPromptState.value = query.ifEmpty { AttachmentEncoder.defaultPromptForAttachments(currentAttachments) }
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
        textBusyState.value = true
        textToolBadgeState.value = null
        textToolFailedState.value = false
        val restClient = MainActivity.restClientFactory?.invoke()
            ?: BackendOrchestratorRestClient.adaptive(AppConfig.deviceApiToken)
        val requestGen = openGeneration
        textJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val outcome = AssistantTurnCoordinator.submit(
                    context = context.applicationContext,
                    restClient = restClient,
                    text = query,
                    attachments = currentAttachments,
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
                        clearAttachedItems()
                    }
                    is AssistantTurnOutcome.Cancelled -> {
                        textReplyState.value = "Запрос отменён."
                    }
                    is AssistantTurnOutcome.Failed -> {
                        if (outcome.clearSession) {
                            previousInteractionIdState.value = null
                        }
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

    private fun toggleVoiceInput() {
        val current = dictationClient
        if (draftState.value.isListening && current != null) {
            draftState.value = VoiceDraftComposer.onPauseRequested(draftState.value, immediateForTyping = false)
            current.stopListening()
        } else {
            replySpeaker.stop()
            startDictation()
        }
    }

    private fun pauseDictationForTyping() {
        window.window?.let(::applySoftInputMode)
        if (!draftState.value.isListening && dictationClient == null) return
        dictationToken += 1L
        val current = dictationClient
        dictationClient = null
        current?.close()
        releaseCapture()
        draftState.value = VoiceDraftComposer.onPauseRequested(draftState.value, immediateForTyping = true)
    }

    private fun handleUserTextChanged(newText: String) {
        if (dictationClient != null) {
            dictationToken += 1L
            val current = dictationClient
            dictationClient = null
            current?.close()
            releaseCapture()
        }
        draftState.value = VoiceDraftComposer.onUserTextChanged(draftState.value, newText)
    }

    private fun startDictation() {
        if (dictationClient != null || textBusyState.value) return
        if (createDictation == null &&
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            draftState.value = draftState.value.copy(
                pausePending = false,
                dictation = DictationState(
                    phase = DictationState.Phase.ERROR,
                    message = "Нет разрешения на микрофон. Откройте настройки приложения."
                )
            )
            ClientDiagnosticsReporter.report("power_button_assist", "voice_mic_permission_missing", "RECORD_AUDIO denied", level = "warning")
            return
        }
        try {
            if (!captureClaimed && captureHost != null) {
                captureHost.acquireCapture(this)
                captureClaimed = true
            }
        } catch (error: RuntimeException) {
            if (BuildConfig.DEBUG) android.util.Log.w("VoiceCapture", "Foreground microphone promotion failed", error)
            draftState.value = draftState.value.copy(
                pausePending = false,
                dictation = DictationState(
                    phase = DictationState.Phase.ERROR,
                    message = context.getString(R.string.voice_capture_unavailable)
                )
            )
            ClientDiagnosticsReporter.report("power_button_assist", "capture_foreground_unavailable", "Microphone foreground promotion failed")
            return
        }
        dictationToken += 1L
        val token = dictationToken
        val sessionGen = openGeneration
        draftState.value = VoiceDraftComposer.onDictationStartRequested(draftState.value)
        var createdRef: VoiceDictationClient? = null
        val callbacks = object : VoiceDictationCallbacks {
            override fun onState(state: DictationState) {
                val active = createdRef
                if (sessionGen != openGeneration || token != dictationToken || active == null || active !== dictationClient) return
                draftState.value = VoiceDraftComposer.onDictationState(draftState.value, state)
                if (!state.isListening) {
                    dictationClient = null
                    active.close()
                    releaseCapture()
                }
            }

            override fun onFinalResult(text: String) {
                val active = createdRef
                if (sessionGen != openGeneration || token != dictationToken || active == null) return
                if (dictationClient === active) {
                    dictationClient = null
                    active.close()
                    releaseCapture()
                }
                val reduction = VoiceDraftComposer.onFinalResult(draftState.value, text)
                draftState.value = reduction.state
                val autoText = reduction.autoSubmitText
                if (autoText != null) {
                    submitTextTurn(overrideText = autoText)
                }
            }
        }
        val client = createDictation?.invoke(callbacks) ?: AndroidVoiceDictationClient(context, callbacks)
        createdRef = client
        dictationClient = client
        try {
            client.startListening()
        } catch (_: Exception) {
            if (dictationClient === client) {
                dictationClient = null
                client.close()
                releaseCapture()
            }
            draftState.value = draftState.value.copy(
                pausePending = false,
                dictation = DictationState(
                    phase = DictationState.Phase.ERROR,
                    message = "Не удалось запустить голосовой ввод."
                )
            )
        }
    }

    override fun onHide() {
        try {
            sessionVisible = false
            resetSessionUiState()
            closeDictation()
        } finally {
            releaseCapture()
            replySpeaker.stop()
            viewLifecycleOwner.hide()
            super.onHide()
        }
    }

    override fun onDestroy() {
        try {
            sessionVisible = false
            resetSessionUiState()
            closeDictation()
        } finally {
            releaseCapture()
            replySpeaker.close()
            detachHostWindowListeners()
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
        dictationToken += 1L
        cancelTextTurn()
        replySpeaker.stop()
        screenshotJob?.cancel()
        screenshotJob = null
        clearScreenshots()
        lastSubmittedPromptState.value = null
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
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

    private fun closeDictation() {
        dictationToken += 1L
        val current = dictationClient
        dictationClient = null
        current?.close()
        releaseCapture()
        val cur = draftState.value
        if (cur.isListening || cur.pausePending || cur.dictation.phase == DictationState.Phase.ERROR) {
            draftState.value = cur.copy(
                voicePrefix = cur.text,
                pausePending = false,
                dictation = DictationState(phase = DictationState.Phase.IDLE)
            )
        }
    }

    private fun releaseCapture() {
        if (!captureClaimed) return
        captureClaimed = false
        try { captureHost?.releaseCapture(this) }
        catch (_: RuntimeException) { ClientDiagnosticsReporter.report("power_button_assist", "capture_foreground_release_failed", "Microphone foreground release failed") }
    }
}

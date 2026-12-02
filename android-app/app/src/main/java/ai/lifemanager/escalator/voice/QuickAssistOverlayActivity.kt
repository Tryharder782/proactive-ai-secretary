package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.assist.AssistOverlayHandoff
import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachmentEncoder
import ai.lifemanager.escalator.assist.AttachmentPickerAction
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ComposerAttachment
import ai.lifemanager.escalator.assist.ReplySpeaker
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.voice.ui.DraggableExpandableSheet
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Interactive fallback ASSIST / VOICE_COMMAND overlay; avoids setup-only loops once configured. */
class QuickAssistOverlayActivity : ComponentActivity() {
    private val settings by lazy { OnboardingSettings(this) }
    private val coreSetupComplete = mutableStateOf(false)

    private val availableScreenshot = mutableStateOf<AttachedImagePayload?>(null)
    private val availableScreenshotPreview = mutableStateOf<Bitmap?>(null)
    private val attachments = mutableStateOf<List<ComposerAttachment>>(emptyList())
    private val attachmentStatus = mutableStateOf<String?>(null)
    private val attachmentStatusIsError = mutableStateOf(false)
    private val textBusy = mutableStateOf(false)
    private val textReply = mutableStateOf<String?>(null)
    private val toolBadge = mutableStateOf<String?>(null)
    private val toolError = mutableStateOf(false)
    private val previousInteractionId = mutableStateOf<String?>(null)
    private val studyTaskId = mutableStateOf<String?>(null)
    private var submitJob: Job? = null
    private var awaitingAttachmentPicker = false
    private var sessionGeneration = 0L
    private val sessionGenerationState = mutableLongStateOf(0L)

    private var dictationClient: VoiceDictationClient? = null
    private val draftState = mutableStateOf(VoiceDraftComposer.State())
    private var dictationToken = 0L
    private val lastSubmittedPrompt = mutableStateOf<String?>(null)
    private val isSpeakingReply = mutableStateOf(false)
    private val replySpeaker by lazy { ReplySpeaker(applicationContext) { isSpeakingReply.value = it } }

    private val pickMedia = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ComposerAttachment.MAX_ATTACHMENTS)
    ) { uris ->
        awaitingAttachmentPicker = false
        if (uris.isEmpty()) {
            attachmentStatus.value = null
            attachmentStatusIsError.value = false
            ClientDiagnosticsReporter.report("quick_assist", "image_picker_cancelled", "Cancelled media picker", level = "info")
        } else {
            attachUris(uris)
        }
    }

    private val pickDocuments = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        awaitingAttachmentPicker = false
        if (uris.isEmpty()) {
            attachmentStatus.value = null
            attachmentStatusIsError.value = false
            ClientDiagnosticsReporter.report("quick_assist", "file_picker_cancelled", "Cancelled file picker", level = "info")
        } else {
            attachUris(uris)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { window.setDecorFitsSystemWindows(false) }
        ClientDiagnosticsReporter.init(applicationContext)
        ClientDiagnosticsReporter.installCrashHandler()
        refreshSetupStatus(intent)
        val handledHandoff = applyHandoffIfPresent(intent)
        if (!handledHandoff && shouldAutoStartDictation(intent)) {
            startDictation()
        }
        setContent {
            val draft = draftState.value
            val dState = draft.dictation
            AssistantTheme {
                DraggableExpandableSheet(
                    resetKey = sessionGenerationState.longValue,
                    onDismiss = ::finishOverlay,
                    headerContent = {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                            color = AssistantPalette.TextPrimary
                        )
                    },
                    bodyContent = { fillExpanded ->
                        if (!coreSetupComplete.value) {
                            Text(
                                text = stringResource(R.string.assist_setup_message),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val currentAttachments = attachments.value
                        val hasScreen = availableScreenshot.value != null
                        AssistantComposerCard(
                            text = draft.text,
                            onTextChange = ::handleUserTextChanged,
                            attachments = currentAttachments,
                            attachmentStatus = attachmentStatus.value,
                            attachmentStatusIsError = attachmentStatusIsError.value,
                            busy = textBusy.value,
                            reply = textReply.value,
                            toolBadge = toolBadge.value,
                            isToolError = toolError.value,
                            hasActiveSession = previousInteractionId.value != null,
                            studyTaskId = studyTaskId.value,
                            primaryAttachLabel = "Прикрепить фото или файл",
                            onFieldFocused = ::pauseDictationForTyping,
                            onPickMedia = ::launchMediaPicker,
                            onPickFiles = ::launchFilePicker,
                            onRemoveAttachment = ::removeAttachment,
                            onAttachmentMenuOpened = ::pauseDictationForTyping,
                            onSubmit = { submitText() },
                            onCancel = ::cancelSubmit,
                            onResetSession = {
                                replySpeaker.stop()
                                previousInteractionId.value = null
                                lastSubmittedPrompt.value = null
                                toolBadge.value = null
                                toolError.value = false
                                textReply.value = null
                                studyTaskId.value = null
                                attachmentStatus.value = null
                                attachmentStatusIsError.value = false
                            },
                            onOpenStudySprint = ::openStudySprint,
                            isListening = draft.isListening,
                            isPaused = draft.isPaused,
                            manualConfirmationRequired = draft.manualConfirmationRequired,
                            dictationStatus = if (draft.isListening) "Слушаю…" else dState.message,
                            dictationError = dState.phase == DictationState.Phase.ERROR,
                            onToggleVoiceInput = ::toggleVoiceInput,
                            isSpeakingReply = isSpeakingReply.value,
                            onToggleSpeakReply = { textReply.value?.let(replySpeaker::toggle) },
                            lastSubmittedPrompt = lastSubmittedPrompt.value,
                            screenChipLabel = if (hasScreen && currentAttachments.none { it.source == ComposerAttachment.Source.SCREENSHOT }) {
                                "Спросить об экране"
                            } else {
                                null
                            },
                            screenChipPreview = availableScreenshotPreview.value,
                            onAttachScreenChip = if (hasScreen) ::attachCapturedScreenshot else null,
                            modifier = Modifier.weight(1f, fill = fillExpanded),
                            fillAvailableHeight = fillExpanded
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(onClick = ::openMainActivity, modifier = Modifier.weight(1f)) {
                                Text(if (coreSetupComplete.value) "Открыть приложение" else stringResource(R.string.assist_open_settings))
                            }
                            TextButton(onClick = ::finishOverlay) {
                                Text(stringResource(R.string.assist_close))
                            }
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        resetOverlayState()
        closeDictation()
        setIntent(intent)
        refreshSetupStatus(intent)
        val handledHandoff = applyHandoffIfPresent(intent)
        if (!handledHandoff && shouldAutoStartDictation(intent)) {
            startDictation()
        }
    }

    override fun onResume() {
        super.onResume()
        coreSetupComplete.value = settings.isCoreSetupComplete()
    }

    override fun onPause() {
        closeDictation()
        replySpeaker.stop()
        super.onPause()
    }

    override fun onStop() {
        if (!awaitingAttachmentPicker && !isChangingConfigurations) {
            resetOverlayState()
        }
        super.onStop()
    }

    override fun onDestroy() {
        sessionGeneration += 1L
        sessionGenerationState.longValue = sessionGeneration
        submitJob?.cancel()
        closeDictation()
        replySpeaker.close()
        clearAttachments()
        clearAvailableScreenshot()
        super.onDestroy()
    }

    private fun finishOverlay() {
        resetOverlayState()
        closeDictation()
        finish()
    }

    private fun resetOverlayState() {
        sessionGeneration += 1L
        sessionGenerationState.longValue = sessionGeneration
        dictationToken += 1L
        submitJob?.cancel()
        submitJob = null
        replySpeaker.stop()
        textBusy.value = false
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
        lastSubmittedPrompt.value = null
        clearAttachments()
        clearAvailableScreenshot()
        textReply.value = null
        toolBadge.value = null
        toolError.value = false
        previousInteractionId.value = null
        studyTaskId.value = null
    }

    private fun refreshSetupStatus(incoming: Intent?) {
        val ready = settings.isCoreSetupComplete()
        coreSetupComplete.value = ready
        ClientDiagnosticsReporter.report(
            source = "quick_assist",
            code = "quick_assist_opened",
            message = "QuickAssistOverlayActivity opened",
            details = buildJsonObject {
                put("action", incoming?.action ?: "unknown")
                put("core_ready", ready)
                put("mic_granted", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            }.toString(),
            level = "info"
        )
    }

    private fun applyHandoffIfPresent(incoming: Intent?): Boolean {
        if (incoming?.action != ACTION_HANDOFF_ATTACH) return false
        val handoff = AssistOverlayHandoff.consume(incoming.getStringExtra(EXTRA_HANDOFF_ID))
        if (handoff == null) {
            ClientDiagnosticsReporter.report("quick_assist", "handoff_missing_or_expired", "Attachment handoff missing or expired", level = "info")
            return false
        }
        if (handoff.draftText.isNotBlank()) {
            draftState.value = VoiceDraftComposer.onUserTextChanged(VoiceDraftComposer.State(), handoff.draftText)
        }
        availableScreenshot.value = handoff.availableScreenshot
        availableScreenshotPreview.value = handoff.availableScreenshotPreview
        attachments.value = handoff.attachments
        previousInteractionId.value = handoff.previousInteractionId
        lastSubmittedPrompt.value = handoff.lastSubmittedPrompt
        textReply.value = handoff.textReply
        toolBadge.value = handoff.textToolBadge
        toolError.value = handoff.textToolFailed
        awaitingAttachmentPicker = true
        window.decorView.post {
            when (handoff.pickerAction) {
                AttachmentPickerAction.MEDIA -> launchMediaPicker()
                AttachmentPickerAction.FILE -> launchFilePicker()
            }
        }
        return true
    }

    private fun launchMediaPicker() {
        if (textBusy.value) {
            awaitingAttachmentPicker = false
            return
        }
        if (attachments.value.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            awaitingAttachmentPicker = false
            attachmentStatus.value = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
            attachmentStatusIsError.value = true
            return
        }
        closeDictation()
        try {
            awaitingAttachmentPicker = true
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            awaitingAttachmentPicker = false
            attachmentStatus.value = "На устройстве не найден системный выбор изображений."
            attachmentStatusIsError.value = true
            ClientDiagnosticsReporter.report("quick_assist", "image_picker_unavailable", "No photo picker", level = "warning")
        }
    }

    private fun launchFilePicker() {
        if (textBusy.value) {
            awaitingAttachmentPicker = false
            return
        }
        if (attachments.value.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            awaitingAttachmentPicker = false
            attachmentStatus.value = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
            attachmentStatusIsError.value = true
            return
        }
        closeDictation()
        try {
            awaitingAttachmentPicker = true
            pickDocuments.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            awaitingAttachmentPicker = false
            attachmentStatus.value = "На устройстве не найден системный выбор файлов."
            attachmentStatusIsError.value = true
            ClientDiagnosticsReporter.report("quick_assist", "file_picker_unavailable", "No document picker", level = "warning")
        }
    }

    private fun attachUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        textBusy.value = true
        attachmentStatus.value = "Подготовка вложений…"
        attachmentStatusIsError.value = false
        val existing = attachments.value
        val requestGen = sessionGeneration
        lifecycleScope.launch {
            try {
                val batch = withContext(Dispatchers.Default) {
                    AttachmentEncoder.encodeBatch(applicationContext, uris, existing, "quick_assist")
                }
                if (requestGen != sessionGeneration) {
                    batch.added.forEach { item ->
                        item.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                    }
                    return@launch
                }
                if (batch.added.isNotEmpty()) {
                    attachments.value = attachments.value + batch.added
                }
                attachmentStatus.value = batch.firstError
                attachmentStatusIsError.value = batch.firstError != null
            } finally {
                if (requestGen == sessionGeneration) {
                    textBusy.value = false
                }
            }
        }
    }

    private fun attachCapturedScreenshot() {
        val payload = availableScreenshot.value ?: return
        val preview = availableScreenshotPreview.value ?: return
        if (attachments.value.any { it.source == ComposerAttachment.Source.SCREENSHOT }) return
        AttachmentEncoder.checkCanAdd(attachments.value, payload.byteCount)?.let { err ->
            attachmentStatus.value = err
            attachmentStatusIsError.value = true
            return
        }
        val copy = preview.takeUnless { it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)
        attachments.value = attachments.value + ComposerAttachment.fromScreenshot(payload, copy)
        attachmentStatus.value = null
        attachmentStatusIsError.value = false
    }

    private fun removeAttachment(id: String) {
        val current = attachments.value
        val removed = current.firstOrNull { it.id == id } ?: return
        removed.previewBitmap?.let {
            if (!it.isRecycled && it !== availableScreenshotPreview.value) it.recycle()
        }
        attachments.value = current.filterNot { it.id == id }
        attachmentStatus.value = null
        attachmentStatusIsError.value = false
    }

    private fun clearAttachments() {
        attachments.value.forEach { item ->
            item.previewBitmap?.let {
                if (!it.isRecycled && it !== availableScreenshotPreview.value) it.recycle()
            }
        }
        attachments.value = emptyList()
        attachmentStatus.value = null
        attachmentStatusIsError.value = false
    }

    private fun clearAvailableScreenshot() {
        availableScreenshotPreview.value?.let { if (!it.isRecycled) it.recycle() }
        availableScreenshotPreview.value = null
        availableScreenshot.value = null
    }

    private fun submitText(overrideText: String? = null) {
        if (textBusy.value) return
        val currentAttachments = attachments.value
        val query = (overrideText ?: draftState.value.text).trim()
        if (query.isEmpty() && currentAttachments.isEmpty()) return
        closeDictation()
        replySpeaker.stop()
        lastSubmittedPrompt.value = query.ifEmpty { AttachmentEncoder.defaultPromptForAttachments(currentAttachments) }
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
        textBusy.value = true
        toolBadge.value = null
        toolError.value = false
        val restClient = MainActivity.restClientFactory?.invoke()
            ?: BackendOrchestratorRestClient.adaptive(AppConfig.deviceApiToken)
        val requestGen = sessionGeneration
        val job = lifecycleScope.launch {
            try {
                val outcome = AssistantTurnCoordinator.submit(
                    context = applicationContext,
                    restClient = restClient,
                    text = query,
                    attachments = currentAttachments,
                    triggerSource = TriggerSource.ASSIST_OVERLAY,
                    previousInteractionId = previousInteractionId.value,
                    entrySource = "quick_assist"
                )
                if (requestGen != sessionGeneration) return@launch
                when (outcome) {
                    is AssistantTurnOutcome.Answer -> {
                        textReply.value = outcome.reply
                        previousInteractionId.value = outcome.interactionId ?: previousInteractionId.value
                        toolBadge.value = outcome.toolBadge
                        toolError.value = outcome.warningMessage != null
                        if (outcome.studyTaskId != null) studyTaskId.value = outcome.studyTaskId
                        clearAttachments()
                    }
                    is AssistantTurnOutcome.Cancelled -> textReply.value = "Запрос отменён."
                    is AssistantTurnOutcome.Failed -> {
                        if (outcome.clearSession) {
                            previousInteractionId.value = null
                        }
                        toolError.value = true
                        toolBadge.value = outcome.message
                    }
                }
            } catch (_: CancellationException) {
                if (requestGen == sessionGeneration) {
                    textReply.value = "Запрос отменён."
                }
            } finally {
                if (requestGen == sessionGeneration) {
                    textBusy.value = false
                    submitJob = null
                }
            }
        }
        submitJob = job
    }

    private fun cancelSubmit() {
        submitJob?.cancel()
        submitJob = null
        textBusy.value = false
    }

    private fun shouldAutoStartDictation(incoming: Intent?): Boolean {
        val action = incoming?.action
        return (action == Intent.ACTION_ASSIST || action == Intent.ACTION_VOICE_COMMAND) &&
            coreSetupComplete.value &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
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
        if (!draftState.value.isListening && dictationClient == null) return
        dictationToken += 1L
        val current = dictationClient
        dictationClient = null
        current?.close()
        draftState.value = VoiceDraftComposer.onPauseRequested(draftState.value, immediateForTyping = true)
    }

    private fun handleUserTextChanged(newText: String) {
        if (dictationClient != null) {
            dictationToken += 1L
            val current = dictationClient
            dictationClient = null
            current?.close()
        }
        draftState.value = VoiceDraftComposer.onUserTextChanged(draftState.value, newText)
    }

    private fun startDictation() {
        if (dictationClient != null || textBusy.value) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ClientDiagnosticsReporter.report("quick_assist", "voice_mic_permission_missing", "RECORD_AUDIO denied", level = "warning")
            Toast.makeText(this, R.string.alarm_microphone_permission_needed, Toast.LENGTH_LONG).show()
            openMainActivity()
            return
        }
        dictationToken += 1L
        val token = dictationToken
        val requestGen = sessionGeneration
        draftState.value = VoiceDraftComposer.onDictationStartRequested(draftState.value)
        var createdRef: VoiceDictationClient? = null
        val client = AndroidVoiceDictationClient(
            applicationContext,
            object : VoiceDictationCallbacks {
                override fun onState(state: DictationState) {
                    val active = createdRef
                    if (requestGen != sessionGeneration || token != dictationToken || active == null || active !== dictationClient) return
                    draftState.value = VoiceDraftComposer.onDictationState(draftState.value, state)
                    if (!state.isListening) {
                        dictationClient = null
                        active.close()
                    }
                }

                override fun onFinalResult(text: String) {
                    val active = createdRef
                    if (requestGen != sessionGeneration || token != dictationToken || active == null) return
                    if (dictationClient === active) {
                        dictationClient = null
                        active.close()
                    }
                    val reduction = VoiceDraftComposer.onFinalResult(draftState.value, text)
                    draftState.value = reduction.state
                    val autoText = reduction.autoSubmitText
                    if (autoText != null) {
                        submitText(overrideText = autoText)
                    }
                }
            }
        )
        createdRef = client
        dictationClient = client
        ClientDiagnosticsReporter.report("quick_assist", "quick_assist_dictation_started", "Started voice dictation in fallback overlay", level = "info")
        client.startListening()
    }

    private fun closeDictation() {
        dictationToken += 1L
        val current = dictationClient
        dictationClient = null
        current?.close()
        val cur = draftState.value
        if (cur.isListening || cur.pausePending || cur.dictation.phase == DictationState.Phase.ERROR) {
            draftState.value = cur.copy(
                voicePrefix = cur.text,
                pausePending = false,
                dictation = DictationState(phase = DictationState.Phase.IDLE)
            )
        }
    }

    private fun openStudySprint(taskId: String) {
        closeDictation()
        replySpeaker.stop()
        finish()
        startActivity(
            Intent(this, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, taskId)
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
        )
    }

    private fun openMainActivity() {
        try {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.assist_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val ACTION_HANDOFF_ATTACH = "ai.lifemanager.escalator.ACTION_HANDOFF_ATTACH"
        const val EXTRA_HANDOFF_ID = "extra_handoff_id"
    }
}

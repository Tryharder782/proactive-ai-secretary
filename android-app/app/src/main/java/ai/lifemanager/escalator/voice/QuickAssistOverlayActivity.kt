package ai.lifemanager.escalator.voice

import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ImageAttachmentResult
import ai.lifemanager.escalator.assist.ImageEncoder
import ai.lifemanager.escalator.assist.ReplySpeaker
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

    private val attachedImage = mutableStateOf<AttachedImagePayload?>(null)
    private val previewBitmap = mutableStateOf<Bitmap?>(null)
    private val attachmentStatus = mutableStateOf<String?>(null)
    private val textBusy = mutableStateOf(false)
    private val textReply = mutableStateOf<String?>(null)
    private val toolBadge = mutableStateOf<String?>(null)
    private val toolError = mutableStateOf(false)
    private val previousInteractionId = mutableStateOf<String?>(null)
    private val studyTaskId = mutableStateOf<String?>(null)
    private var submitJob: Job? = null
    private var awaitingImagePicker = false
    private var sessionGeneration = 0L
    private val sessionGenerationState = mutableLongStateOf(0L)

    private var dictationClient: VoiceDictationClient? = null
    private val draftState = mutableStateOf(VoiceDraftComposer.State())
    private var dictationToken = 0L
    private val lastSubmittedPrompt = mutableStateOf<String?>(null)
    private val isSpeakingReply = mutableStateOf(false)
    private val replySpeaker by lazy { ReplySpeaker(applicationContext) { isSpeakingReply.value = it } }

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        awaitingImagePicker = false
        if (uri == null) {
            attachmentStatus.value = "Выбор изображения отменён."
            ClientDiagnosticsReporter.report("quick_assist", "image_picker_cancelled", "Cancelled picker", level = "info")
        } else {
            attachUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { window.setDecorFitsSystemWindows(false) }
        ClientDiagnosticsReporter.init(applicationContext)
        ClientDiagnosticsReporter.installCrashHandler()
        refreshSetupStatus(intent)
        if (shouldAutoStartDictation(intent)) {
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
                        AssistantComposerCard(
                            text = draft.text,
                            onTextChange = ::handleUserTextChanged,
                            attachedImage = attachedImage.value,
                            previewBitmap = previewBitmap.value,
                            attachmentStatus = attachmentStatus.value,
                            busy = textBusy.value,
                            reply = textReply.value,
                            toolBadge = toolBadge.value,
                            isToolError = toolError.value,
                            hasActiveSession = previousInteractionId.value != null,
                            studyTaskId = studyTaskId.value,
                            primaryAttachLabel = "Фото / скриншот",
                            onFieldFocused = ::pauseDictationForTyping,
                            onAttachAction = ::launchPicker,
                            onClearAttachment = ::clearAttachment,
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
        if (shouldAutoStartDictation(intent)) {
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
        if (!awaitingImagePicker && !isChangingConfigurations) {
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
        clearAttachment()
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
        clearAttachment()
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

    private fun launchPicker() {
        if (textBusy.value) return
        try {
            awaitingImagePicker = true
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            awaitingImagePicker = false
            attachmentStatus.value = "На устройстве не найден системный выбор изображений."
            ClientDiagnosticsReporter.report("quick_assist", "image_picker_unavailable", "No photo picker", level = "warning")
        }
    }

    private fun attachUri(uri: Uri) {
        textBusy.value = true
        attachmentStatus.value = "Подготовка изображения..."
        lifecycleScope.launch {
            try {
                when (
                    val result = withContext(Dispatchers.Default) {
                        ImageEncoder.decodeUriAndEncode(applicationContext, uri, "quick_assist")
                    }
                ) {
                    is ImageAttachmentResult.Ready -> {
                        clearAttachment()
                        attachedImage.value = result.payload
                        previewBitmap.value = result.preview
                        attachmentStatus.value = null
                    }
                    is ImageAttachmentResult.Failed -> attachmentStatus.value = result.message
                }
            } finally {
                textBusy.value = false
            }
        }
    }

    private fun clearAttachment() {
        previewBitmap.value?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap.value = null
        attachedImage.value = null
        attachmentStatus.value = null
    }

    private fun submitText(overrideText: String? = null) {
        if (textBusy.value) return
        val image = attachedImage.value
        val query = (overrideText ?: draftState.value.text).trim()
        if (query.isEmpty() && image == null) return
        closeDictation()
        replySpeaker.stop()
        lastSubmittedPrompt.value = query.ifEmpty { "Вопрос по изображению" }
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
        textBusy.value = true
        toolBadge.value = null
        toolError.value = false
        val restClient = MainActivity.restClientFactory?.invoke() ?: BackendOrchestratorRestClient(
            baseUrl = AppConfig.backendBaseUrl,
            deviceToken = AppConfig.deviceApiToken
        )
        val requestGen = sessionGeneration
        val job = lifecycleScope.launch {
            try {
                val outcome = AssistantTurnCoordinator.submit(
                    context = applicationContext,
                    restClient = restClient,
                    text = query,
                    image = image,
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
                        clearAttachment()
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
}

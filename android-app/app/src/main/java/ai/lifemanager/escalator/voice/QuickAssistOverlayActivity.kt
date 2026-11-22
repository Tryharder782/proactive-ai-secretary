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
import ai.lifemanager.escalator.assist.LiveActionFormatter
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.onboarding.OnboardingSettings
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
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

    private val textInput = mutableStateOf("")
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

    private var liveConnection: LiveConnection? = null
    private val voiceState = mutableStateOf(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой режим не запущен"))
    private val voiceTranscript = mutableStateOf("")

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
        ClientDiagnosticsReporter.installCrashHandler()
        refreshSetupStatus(intent)
        setContent {
            AssistantTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .imePadding(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(20.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                            if (!coreSetupComplete.value) {
                                Text(
                                    stringResource(R.string.assist_setup_message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            AssistantComposerCard(
                                text = textInput.value,
                                onTextChange = { textInput.value = it },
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
                                onFieldFocused = { if (voiceState.value.isRunning) stopVoice() },
                                onAttachAction = ::launchPicker,
                                onClearAttachment = ::clearAttachment,
                                onSubmit = ::submitText,
                                onCancel = ::cancelSubmit,
                                onResetSession = {
                                    previousInteractionId.value = null
                                    toolBadge.value = null
                                    toolError.value = false
                                    textReply.value = null
                                    studyTaskId.value = null
                                    attachmentStatus.value = null
                                },
                                onOpenStudySprint = ::openStudySprint
                            )
                            if (voiceState.value.isRunning || voiceTranscript.value.isNotBlank()) {
                                Text(
                                    voiceTranscript.value.ifBlank { voiceState.value.message },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val micRunning = voiceState.value.isRunning
                                val micEnabled = micRunning && !voiceState.value.inputPaused
                                Button(
                                    onClick = {
                                        val active = liveConnection
                                        if (!micRunning || active == null) startVoice()
                                        else active.setMicrophoneEnabled(voiceState.value.inputPaused)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (micEnabled) "Выкл. микрофон" else "Вкл. микрофон")
                                }
                                OutlinedButton(onClick = ::openMainActivity, modifier = Modifier.weight(1f)) {
                                    Text(if (coreSetupComplete.value) "Открыть приложение" else stringResource(R.string.assist_open_settings))
                                }
                            }
                            TextButton(onClick = ::finishOverlay, modifier = Modifier.align(Alignment.End)) {
                                Text(stringResource(R.string.assist_close))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        resetOverlayState()
        stopVoice()
        setIntent(intent)
        refreshSetupStatus(intent)
    }

    override fun onResume() {
        super.onResume()
        coreSetupComplete.value = settings.isCoreSetupComplete()
    }

    override fun onPause() {
        stopVoice()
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
        submitJob?.cancel()
        stopVoice()
        clearAttachment()
        super.onDestroy()
    }

    private fun finishOverlay() {
        resetOverlayState()
        stopVoice()
        finish()
    }

    private fun resetOverlayState() {
        sessionGeneration += 1L
        submitJob?.cancel()
        submitJob = null
        textBusy.value = false
        textInput.value = ""
        clearAttachment()
        textReply.value = null
        toolBadge.value = null
        toolError.value = false
        previousInteractionId.value = null
        studyTaskId.value = null
        voiceTranscript.value = ""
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
                        attachmentStatus.value = if (liveConnection != null) "Изображение прикреплено (голос и текст)" else null
                        liveConnection?.setAttachedImage(result.payload)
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
        liveConnection?.setAttachedImage(null)
    }

    private fun submitText() {
        if (textBusy.value) return
        val image = attachedImage.value
        val query = textInput.value
        if (query.isBlank() && image == null) return
        if (voiceState.value.isRunning) stopVoice()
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
                        textInput.value = ""
                        clearAttachment()
                    }
                    is AssistantTurnOutcome.Cancelled -> textReply.value = "Запрос отменён."
                    is AssistantTurnOutcome.Failed -> {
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

    private fun startVoice() {
        if (liveConnection != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ClientDiagnosticsReporter.report("quick_assist", "voice_mic_permission_missing", "RECORD_AUDIO denied", level = "warning")
            Toast.makeText(this, R.string.alarm_microphone_permission_needed, Toast.LENGTH_LONG).show()
            openMainActivity()
            return
        }
        val allowed = {
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }
        voiceTranscript.value = ""
        val connection = LiveConversation(
            context = this,
            lockedTaskId = null,
            kickScript = "Помоги с текущим запросом.",
            recordingAllowed = allowed,
            onTranscript = { voiceTranscript.value = it },
            onState = { state ->
                voiceState.value = state
                if (state.phase in setOf(
                        LiveConnectionState.Phase.ERROR,
                        LiveConnectionState.Phase.ENDED,
                        LiveConnectionState.Phase.STOPPED
                    )
                ) {
                    liveConnection = null
                }
            },
            onAction = { action ->
                toolError.value = action is LiveToolAction.Rejected
                if (action is LiveToolAction.StudyStarted) studyTaskId.value = action.session.taskId
                if (action is LiveToolAction.QuestionAnswered) textReply.value = action.answer
                toolBadge.value = LiveActionFormatter.formatBadge(action)
            },
            createConnection = { callbacks -> LiveClientProvider.create(this, callbacks, allowed) }
        )
        liveConnection = connection
        ClientDiagnosticsReporter.report("quick_assist", "quick_assist_voice_started", "Started Live voice in fallback overlay", level = "info")
        try {
            connection.start()
            attachedImage.value?.let(connection::setAttachedImage)
        } catch (_: Exception) {
            stopVoice()
            voiceState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, "Не удалось включить голос.")
        }
    }

    private fun stopVoice() {
        val current = liveConnection
        liveConnection = null
        current?.close()
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой режим не запущен")
    }

    private fun openStudySprint(taskId: String) {
        stopVoice()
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

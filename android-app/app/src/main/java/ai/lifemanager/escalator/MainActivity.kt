package ai.lifemanager.escalator

import ai.lifemanager.escalator.assist.AssistantHomeScreen
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ImageAttachmentResult
import ai.lifemanager.escalator.assist.ImageEncoder
import ai.lifemanager.escalator.assist.LiveActionFormatter
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.escalation.TodayTaskAlarmSync
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.materials.SharedStudyMaterialDraft
import ai.lifemanager.escalator.materials.StudyMaterialsScreen
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TodayTasksResponse
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.onboarding.SetupScreen
import ai.lifemanager.escalator.tasks.TodayTasksScreen
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MainActivity : ComponentActivity() {
    private val settings by lazy { OnboardingSettings(this) }
    private val requestedPermissions by lazy { getSharedPreferences("setup_permissions", MODE_PRIVATE) }
    private val items = mutableStateOf<List<SetupItem>>(emptyList())
    private val busy = mutableStateOf(false)
    private val message = mutableStateOf<String?>(null)
    private val rationale = mutableStateOf<SetupCapability?>(null)
    private val serverStatus = mutableStateOf("Сервер ещё не проверен")

    private val showSetup = mutableStateOf(false)
    private val userOpenedSetup = mutableStateOf(false)
    private val showMaterials = mutableStateOf(false)
    private val showTodayTasks = mutableStateOf(false)
    private val todayTasks = mutableStateOf<TodayTasksResponse?>(null)
    private val scheduleBriefing = mutableStateOf<ai.lifemanager.escalator.net.dto.ScheduleBriefingResponse?>(null)
    private val activeDraftTaskId = mutableStateOf<String?>(null)
    private val activeDraftTaskTitle = mutableStateOf<String?>(null)
    private val activeDraftMarkdown = mutableStateOf<String?>(null)
    private val materialSubject = mutableStateOf("")
    private val materialTitle = mutableStateOf("")
    private val materialContent = mutableStateOf("")
    private val materials = mutableStateOf<List<StudyMaterialResponse>>(emptyList())

    private val assistantTextInput = mutableStateOf("")
    private val attachedImage = mutableStateOf<AttachedImagePayload?>(null)
    private val attachedPreview = mutableStateOf<Bitmap?>(null)
    private val attachmentStatus = mutableStateOf<String?>(null)
    private val textBusy = mutableStateOf(false)
    private val textReply = mutableStateOf<String?>(null)
    private val textToolBadge = mutableStateOf<String?>(null)
    private val textToolError = mutableStateOf(false)
    private val previousInteractionId = mutableStateOf<String?>(null)
    private val activeStudyTaskId = mutableStateOf<String?>(null)
    private var textJob: Job? = null

    private var liveConnection: LiveConnection? = null
    private val voiceState = mutableStateOf(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Нажмите, чтобы говорить"))
    private val voiceTranscript = mutableStateOf("")
    private val voiceRecognizedPhrase = mutableStateOf<String?>(null)
    private val voiceToolBadge = mutableStateOf<String?>(null)
    private val voiceToolFailed = mutableStateOf(false)
    private val voiceStudyTaskId = mutableStateOf<String?>(null)

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        busy.value = false
        refresh()
        message.value = getString(if (granted) R.string.setup_permission_granted else R.string.setup_permission_denied)
    }
    private val settingsRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            attachmentStatus.value = "Выбор изображения отменён."
            ClientDiagnosticsReporter.report("main_home", "image_picker_cancelled", "User cancelled image selection", level = "info")
        } else {
            attachSelectedUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClientDiagnosticsReporter.installCrashHandler()
        refresh()
        val coreComplete = settings.isCoreSetupComplete(items.value)
        val enteredHomeBefore = requestedPermissions.getBoolean(KEY_ENTERED_HOME, false)
        showSetup.value = !(coreComplete || enteredHomeBefore)
        if (savedInstanceState != null) {
            showSetup.value = savedInstanceState.getBoolean(KEY_SHOW_SETUP, showSetup.value)
            userOpenedSetup.value = savedInstanceState.getBoolean(KEY_USER_OPENED_SETUP, false)
            showMaterials.value = savedInstanceState.getBoolean(KEY_SHOW_MATERIALS, false)
            showTodayTasks.value = savedInstanceState.getBoolean(KEY_SHOW_TODAY_TASKS, false)
            materialSubject.value = savedInstanceState.getString(KEY_MATERIAL_SUBJECT).orEmpty()
            materialTitle.value = savedInstanceState.getString(KEY_MATERIAL_TITLE).orEmpty()
            materialContent.value = savedInstanceState.getString(KEY_MATERIAL_CONTENT).orEmpty()
            assistantTextInput.value = savedInstanceState.getString(KEY_ASSISTANT_TEXT).orEmpty()
            textReply.value = savedInstanceState.getString(KEY_ASSISTANT_REPLY)
            previousInteractionId.value = savedInstanceState.getString(KEY_PREVIOUS_INTERACTION_ID)
            if (showMaterials.value) refreshMaterials()
            if (showTodayTasks.value) refreshTodayTasks()
        } else {
            consumeShareIntent(intent)
        }
        ClientDiagnosticsReporter.report(
            source = "main_home",
            code = "main_opened",
            message = "MainActivity launched",
            details = buildJsonObject {
                put("start_screen", if (showSetup.value) "setup" else "assistant_home")
                put("core_setup_complete", coreComplete)
                put("entered_home_before", enteredHomeBefore)
                put("granted_count", items.value.count { it.status == SetupItem.Status.GRANTED })
                put("total_count", items.value.size)
            }.toString(),
            level = "info"
        )
        setContent {
            if (showMaterials.value) {
                StudyMaterialsScreen(
                    subjectTag = materialSubject.value,
                    title = materialTitle.value,
                    content = materialContent.value,
                    items = materials.value,
                    busy = busy.value,
                    message = message.value,
                    onSubjectTagChange = { materialSubject.value = it },
                    onTitleChange = { materialTitle.value = it },
                    onContentChange = { materialContent.value = it },
                    onSave = ::saveMaterial,
                    onRefresh = ::refreshMaterials,
                    onBack = {
                        message.value = null
                        showMaterials.value = false
                    }
                )
            } else if (showTodayTasks.value) {
                TodayTasksScreen(
                    state = todayTasks.value,
                    briefing = scheduleBriefing.value,
                    busy = busy.value,
                    message = message.value,
                    activeDraftTaskTitle = activeDraftTaskTitle.value,
                    activeDraftMarkdown = activeDraftMarkdown.value,
                    onRefresh = ::refreshTodayTasks,
                    onOpenHomeworkDraft = ::openHomeworkDraft,
                    onMarkHomeworkReviewed = ::markHomeworkReviewed,
                    onCloseHomeworkDraft = ::closeHomeworkDraft,
                    onStartTask = ::startTodayTask,
                    onCompleteTask = ::completeTodayTask,
                    onCancelTask = ::cancelTodayTask,
                    onBack = {
                        message.value = null
                        closeHomeworkDraft()
                        showTodayTasks.value = false
                    }
                )
            } else if (showSetup.value) {
                SetupScreen(
                    items = items.value,
                    busy = busy.value,
                    message = message.value,
                    rationale = rationale.value,
                    onAction = ::configure,
                    onRefresh = ::refresh,
                    onConfirmRationale = {
                        val capability = rationale.value
                        rationale.value = null
                        capability?.let { settings.runtimePermission(it)?.let(::requestPermission) }
                    },
                    onDismissRationale = { rationale.value = null },
                    onOpenTodayTasks = {
                        message.value = null
                        showMaterials.value = false
                        showTodayTasks.value = true
                        refreshTodayTasks()
                    },
                    onOpenAssistantHome = ::enterAssistantHome,
                    buildDescription = "APK ${BuildConfig.VERSION_NAME} / ${BuildConfig.BUILD_TYPE}\n" +
                        "${BuildConfig.SOURCE_REVISION}" +
                        (if (BuildConfig.SOURCE_DIRTY) " (с локальными изменениями)" else "") +
                        "\n${AppConfig.backendBaseUrl}\n${serverStatus.value}",
                    onCheckServer = ::checkServer
                )
            } else {
                AssistantHomeScreen(
                    setupItems = items.value,
                    coreSetupComplete = settings.isCoreSetupComplete(items.value),
                    textInput = assistantTextInput.value,
                    onTextInputChange = { assistantTextInput.value = it },
                    attachedImage = attachedImage.value,
                    previewBitmap = attachedPreview.value,
                    attachmentStatus = attachmentStatus.value,
                    textBusy = textBusy.value,
                    textReply = textReply.value,
                    textToolBadge = textToolBadge.value,
                    textToolError = textToolError.value,
                    hasActiveTextSession = previousInteractionId.value != null,
                    activeStudyTaskId = activeStudyTaskId.value,
                    voiceState = voiceState.value,
                    voiceTranscript = voiceTranscript.value,
                    voiceRecognizedPhrase = voiceRecognizedPhrase.value,
                    voiceToolBadge = voiceToolBadge.value,
                    voiceToolFailed = voiceToolFailed.value,
                    voiceStudyTaskId = voiceStudyTaskId.value,
                    snackbarMessage = message.value,
                    onAttachImage = ::launchImagePicker,
                    onClearImage = ::clearAttachedImage,
                    onSubmitText = ::submitAssistantText,
                    onCancelText = ::cancelAssistantText,
                    onResetTextSession = {
                        previousInteractionId.value = null
                        textToolBadge.value = null
                        textToolError.value = false
                        activeStudyTaskId.value = null
                        textReply.value = null
                        attachmentStatus.value = null
                    },
                    onStartVoice = ::startVoiceConversation,
                    onStopVoice = ::stopVoiceConversation,
                    onToggleMicrophone = {
                        val active = liveConnection
                        if (active == null) startVoiceConversation()
                        else active.setMicrophoneEnabled(voiceState.value.inputPaused)
                    },
                    onOpenStudySprint = ::openStudySprint,
                    onOpenTodayTasks = {
                        message.value = null
                        showMaterials.value = false
                        showTodayTasks.value = true
                        refreshTodayTasks()
                    },
                    onOpenMaterials = {
                        message.value = null
                        showTodayTasks.value = false
                        showMaterials.value = true
                        refreshMaterials()
                    },
                    onOpenSetup = {
                        stopVoiceConversation()
                        message.value = null
                        userOpenedSetup.value = true
                        showSetup.value = true
                    },
                    onSnackbarConsumed = { message.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeShareIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHOW_SETUP, showSetup.value)
        outState.putBoolean(KEY_USER_OPENED_SETUP, userOpenedSetup.value)
        outState.putBoolean(KEY_SHOW_MATERIALS, showMaterials.value)
        outState.putBoolean(KEY_SHOW_TODAY_TASKS, showTodayTasks.value)
        outState.putString(KEY_MATERIAL_SUBJECT, materialSubject.value)
        outState.putString(KEY_MATERIAL_TITLE, materialTitle.value)
        outState.putString(KEY_MATERIAL_CONTENT, materialContent.value)
        outState.putString(KEY_ASSISTANT_TEXT, assistantTextInput.value)
        outState.putString(KEY_ASSISTANT_REPLY, textReply.value)
        outState.putString(KEY_PREVIOUS_INTERACTION_ID, previousInteractionId.value)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (showSetup.value && !userOpenedSetup.value && settings.isCoreSetupComplete(items.value)) {
            enterAssistantHome()
        }
        lifecycleScope.launch {
            try {
                EscalationAlarmScheduler.restore(applicationContext)
                if (!showSetup.value && settings.isCoreSetupComplete(items.value)) {
                    when (val res = restClient().fetchTodayTasks()) {
                        is BackendResult.Success -> {
                            todayTasks.value = res.value
                            TodayTaskAlarmSync.sync(applicationContext, res.value.tasks)
                        }
                        is BackendResult.Failure -> Unit
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message.value = getString(R.string.setup_alarm_recovery_failed)
            }
        }
    }

    override fun onPause() {
        stopVoiceConversation()
        super.onPause()
    }

    override fun onDestroy() {
        textJob?.cancel()
        stopVoiceConversation()
        clearAttachedImage()
        super.onDestroy()
    }

    private fun enterAssistantHome() {
        requestedPermissions.edit().putBoolean(KEY_ENTERED_HOME, true).apply()
        userOpenedSetup.value = false
        showSetup.value = false
    }

    private fun launchImagePicker() {
        if (textBusy.value) return
        try {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            attachmentStatus.value = "На устройстве не найден системный выбор изображений."
            ClientDiagnosticsReporter.report("main_home", "image_picker_unavailable", "No photo picker activity", level = "warning")
        }
    }

    private fun attachSelectedUri(uri: Uri) {
        if (textBusy.value) return
        textBusy.value = true
        attachmentStatus.value = "Подготовка изображения..."
        lifecycleScope.launch {
            try {
                val encoded = withContext(Dispatchers.Default) {
                    ImageEncoder.decodeUriAndEncode(applicationContext, uri, "main_home")
                }
                when (encoded) {
                    is ImageAttachmentResult.Ready -> {
                        clearAttachedImage()
                        attachedImage.value = encoded.payload
                        attachedPreview.value = encoded.preview
                        attachmentStatus.value = if (liveConnection != null) "Изображение прикреплено (голос и текст)" else null
                        liveConnection?.setAttachedImage(encoded.payload)
                    }
                    is ImageAttachmentResult.Failed -> {
                        attachmentStatus.value = encoded.message
                    }
                }
            } finally {
                textBusy.value = false
            }
        }
    }

    private fun clearAttachedImage() {
        attachedPreview.value?.let { if (!it.isRecycled) it.recycle() }
        attachedPreview.value = null
        attachedImage.value = null
        attachmentStatus.value = null
        liveConnection?.setAttachedImage(null)
    }

    private fun submitAssistantText() {
        if (textBusy.value) return
        val currentImage = attachedImage.value
        val currentText = assistantTextInput.value
        if (currentText.isBlank() && currentImage == null) {
            message.value = "Введите вопрос или прикрепите скриншот."
            return
        }
        if (voiceState.value.isRunning) {
            stopVoiceConversation()
        }
        textBusy.value = true
        textToolBadge.value = null
        textToolError.value = false
        message.value = null
        val job = lifecycleScope.launch {
            try {
                when (
                    val outcome = AssistantTurnCoordinator.submit(
                        context = applicationContext,
                        restClient = restClient(),
                        text = currentText,
                        image = currentImage,
                        triggerSource = TriggerSource.TEXT_INPUT,
                        previousInteractionId = previousInteractionId.value,
                        entrySource = "main_home"
                    )
                ) {
                    is AssistantTurnOutcome.Answer -> {
                        textReply.value = outcome.reply
                        previousInteractionId.value = outcome.interactionId ?: previousInteractionId.value
                        textToolBadge.value = outcome.toolBadge
                        textToolError.value = outcome.warningMessage != null
                        if (outcome.studyTaskId != null) activeStudyTaskId.value = outcome.studyTaskId
                        assistantTextInput.value = ""
                        clearAttachedImage()
                    }
                    is AssistantTurnOutcome.Cancelled -> {
                        textReply.value = "Запрос отменён."
                    }
                    is AssistantTurnOutcome.Failed -> {
                        textToolError.value = true
                        textToolBadge.value = outcome.message
                    }
                }
            } catch (_: CancellationException) {
                textReply.value = "Запрос отменён."
            } finally {
                textBusy.value = false
                textJob = null
            }
        }
        textJob = job
    }

    private fun cancelAssistantText() {
        textJob?.cancel()
        textJob = null
        textBusy.value = false
    }

    private fun startVoiceConversation() {
        if (liveConnection != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ClientDiagnosticsReporter.report("main_home", "voice_mic_permission_missing", "RECORD_AUDIO denied", level = "warning")
            message.value = getString(R.string.alarm_microphone_permission_needed)
            userOpenedSetup.value = true
            showSetup.value = true
            return
        }
        val allowed = {
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }
        voiceRecognizedPhrase.value = null
        voiceTranscript.value = ""
        val connection = LiveConversation(
            context = this,
            lockedTaskId = null,
            kickScript = "Помоги с текущим запросом.",
            recordingAllowed = allowed,
            onTranscript = {
                if (it.startsWith("Вы: ")) voiceRecognizedPhrase.value = it.removePrefix("Вы: ").take(2048)
                voiceTranscript.value = it
            },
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
                voiceToolFailed.value = action is LiveToolAction.Rejected
                if (action is LiveToolAction.StudyStarted) voiceStudyTaskId.value = action.session.taskId
                if (action is LiveToolAction.QuestionAnswered) textReply.value = action.answer
                voiceToolBadge.value = LiveActionFormatter.formatBadge(action)
            },
            createConnection = { callbacks -> LiveClientProvider.create(this, callbacks, allowed) }
        )
        liveConnection = connection
        ClientDiagnosticsReporter.report("main_home", "home_voice_started", "Started Live voice from assistant home", level = "info")
        try {
            connection.start()
            attachedImage.value?.let(connection::setAttachedImage)
        } catch (_: Exception) {
            stopVoiceConversation()
            voiceState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, "Не удалось запустить голосовой режим.")
        }
    }

    private fun stopVoiceConversation() {
        val current = liveConnection
        liveConnection = null
        current?.close()
        voiceTranscript.value = ""
        voiceRecognizedPhrase.value = null
        voiceToolBadge.value = null
        voiceToolFailed.value = false
        voiceStudyTaskId.value = null
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Нажмите, чтобы говорить")
    }

    private fun openStudySprint(taskId: String) {
        stopVoiceConversation()
        startActivity(
            Intent(this, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, taskId)
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
        )
    }

    private fun consumeShareIntent(incoming: Intent?) {
        val draft = SharedStudyMaterialDraft.fromIntent(this, incoming) ?: return
        materialSubject.value = draft.subjectTag
        materialTitle.value = draft.title
        materialContent.value = draft.content
        message.value = null
        showMaterials.value = true
        refreshMaterials()
    }

    private fun restClient(): BackendOrchestratorRestClient =
        restClientFactory?.invoke() ?: BackendOrchestratorRestClient(
            baseUrl = AppConfig.backendBaseUrl,
            deviceToken = AppConfig.deviceApiToken
        )

    private fun refreshMaterials() {
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                when (val res = restClient().fetchStudyMaterials()) {
                    is BackendResult.Success -> materials.value = res.value.items
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun checkServer() {
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                serverStatus.value = when (val result = restClient().fetchSystemStatus()) {
                    is BackendResult.Failure -> result.message
                    is BackendResult.Success -> {
                        val build = result.value.build
                        "Сервер ${build.apiVersion}\n${build.revision}\n" +
                            "SDK ${build.googleGenaiVersion}\nGemini этим запросом не проверялся"
                    }
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun refreshTodayTasks() {
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                when (val res = restClient().fetchTodayTasks()) {
                    is BackendResult.Success -> {
                        todayTasks.value = res.value
                        TodayTaskAlarmSync.sync(applicationContext, res.value.tasks)
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
                val briefingRes = restClient().fetchScheduleBriefing()
                if (briefingRes is BackendResult.Success) {
                    scheduleBriefing.value = briefingRes.value
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun openHomeworkDraft(task: TodayTaskItem) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().fetchHomeworkArtifact(task.id)) {
                    is BackendResult.Success -> {
                        activeDraftTaskId.value = task.id
                        activeDraftTaskTitle.value = task.title
                        activeDraftMarkdown.value = res.value
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun markHomeworkReviewed() {
        val taskId = activeDraftTaskId.value ?: return
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().markHomeworkReviewed(taskId)) {
                    is BackendResult.Success -> {
                        runCatching { EscalationAlarmScheduler.cancelForTask(applicationContext, taskId) }
                        removeTodayTask(taskId)
                        message.value = "Черновик проверен, задача завершена."
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun closeHomeworkDraft() {
        activeDraftTaskId.value = null
        activeDraftTaskTitle.value = null
        activeDraftMarkdown.value = null
    }

    private fun startTodayTask(task: TodayTaskItem) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().startTask(task.id)) {
                    is BackendResult.Success -> {
                        res.value.alarmDirective?.let { EscalationAlarmScheduler.scheduleFromDirective(applicationContext, it) }
                        refreshTodayTasks()
                        message.value = "В работе: ${task.title} (напомню проверить)"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun completeTodayTask(task: TodayTaskItem, completionNote: String? = null) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().completeTask(task.id, completionNote = completionNote)) {
                    is BackendResult.Success -> {
                        runCatching { EscalationAlarmScheduler.cancelForTask(applicationContext, task.id) }
                        removeTodayTask(task.id)
                        message.value = "Выполнено: ${task.title}"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun cancelTodayTask(task: TodayTaskItem) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().cancelTask(task.id)) {
                    is BackendResult.Success -> {
                        runCatching { EscalationAlarmScheduler.cancelForTask(applicationContext, task.id) }
                        removeTodayTask(task.id)
                        message.value = "Отменено: ${task.title}"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun removeTodayTask(taskId: String) {
        todayTasks.value = todayTasks.value?.let { current ->
            current.copy(tasks = current.tasks.filterNot { it.id == taskId })
        }
        if (activeDraftTaskId.value == taskId) {
            closeHomeworkDraft()
        }
    }

    private fun saveMaterial() {
        if (busy.value) return
        val subject = SharedStudyMaterialDraft.normalizeHeader(materialSubject.value)
        val title = SharedStudyMaterialDraft.normalizeHeader(materialTitle.value)
        val content = SharedStudyMaterialDraft.normalizeContent(materialContent.value)
        if (subject.isEmpty() || title.isEmpty() || content.isEmpty()) {
            message.value = "Заполните предмет, название и текст конспекта."
            return
        }
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                val res = restClient().uploadStudyMaterial(
                    StudyMaterialUpsertRequest(
                        subjectTag = subject,
                        title = title,
                        content = content
                    )
                )
                when (res) {
                    is BackendResult.Success -> {
                        val saved = res.value
                        materials.value = listOf(saved) + materials.value.filterNot { it.id == saved.id }
                        message.value = "Конспект «${saved.title}» сохранён (~${saved.tokenEstimate} токенов)."
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun refresh() { items.value = settings.read() }

    private fun configure(capability: SetupCapability) {
        if (busy.value) return
        message.value = null
        val current = settings.read().firstOrNull { it.capability == capability } ?: return
        if (current.status == SetupItem.Status.UNAVAILABLE) return
        val permission = settings.runtimePermission(capability)
        if (permission == null || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            openSettings(settings.settingsIntent(capability))
        } else if (shouldShowRequestPermissionRationale(permission)) {
            rationale.value = capability
        } else if (requestedPermissions.getBoolean(permission, false)) {
            // A previous request no longer offers a dialog; only an explicit tap opens app settings.
            openSettings(settings.appDetailsIntent())
        } else {
            requestPermission(permission)
        }
    }

    private fun requestPermission(permission: String) {
        requestedPermissions.edit().putBoolean(permission, true).apply()
        busy.value = true
        try {
            permissionRequest.launch(permission)
        } catch (_: ActivityNotFoundException) {
            busy.value = false
            message.value = getString(R.string.setup_settings_unavailable)
        } catch (_: SecurityException) {
            busy.value = false
            message.value = getString(R.string.setup_settings_unavailable)
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            settingsRequest.launch(intent)
        } catch (_: ActivityNotFoundException) {
            openFallbackSettings()
        } catch (_: SecurityException) {
            openFallbackSettings()
        }
    }

    private fun openFallbackSettings() {
        try {
            settingsRequest.launch(settings.appDetailsIntent())
        } catch (_: ActivityNotFoundException) {
            message.value = getString(R.string.setup_settings_unavailable)
        } catch (_: SecurityException) {
            message.value = getString(R.string.setup_settings_unavailable)
        }
    }

    companion object {
        private const val KEY_ENTERED_HOME = "entered_home"
        private const val KEY_SHOW_SETUP = "show_setup"
        private const val KEY_USER_OPENED_SETUP = "user_opened_setup"
        private const val KEY_SHOW_MATERIALS = "show_materials"
        private const val KEY_SHOW_TODAY_TASKS = "show_today_tasks"
        private const val KEY_MATERIAL_SUBJECT = "material_subject"
        private const val KEY_MATERIAL_TITLE = "material_title"
        private const val KEY_MATERIAL_CONTENT = "material_content"
        private const val KEY_ASSISTANT_TEXT = "assistant_text"
        private const val KEY_ASSISTANT_REPLY = "assistant_reply"
        private const val KEY_PREVIOUS_INTERACTION_ID = "previous_interaction_id"

        @Volatile
        var restClientFactory: (() -> BackendOrchestratorRestClient)? = null
    }
}

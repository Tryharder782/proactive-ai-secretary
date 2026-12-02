package ai.lifemanager.escalator

import ai.lifemanager.escalator.assist.AssistantHomeScreen
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ImageAttachmentResult
import ai.lifemanager.escalator.assist.ImageEncoder
import ai.lifemanager.escalator.assist.ReplySpeaker
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.escalation.TodayTaskAlarmSync
import ai.lifemanager.escalator.ideas.IdeasScreen
import ai.lifemanager.escalator.materials.SharedStudyMaterialDraft
import ai.lifemanager.escalator.materials.StudyMaterialsScreen
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.IdeaCreateRequest
import ai.lifemanager.escalator.net.dto.IdeaItem
import ai.lifemanager.escalator.net.dto.IdeaUpdateRequest
import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.onboarding.SetupScreen
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer
import ai.lifemanager.escalator.tasks.TodayTasksScreen
import ai.lifemanager.escalator.ui.theme.AppUiStyleStore
import ai.lifemanager.escalator.voice.AndroidVoiceDictationClient
import ai.lifemanager.escalator.voice.DictationState
import ai.lifemanager.escalator.voice.VoiceDictationCallbacks
import ai.lifemanager.escalator.voice.VoiceDictationClient
import ai.lifemanager.escalator.voice.VoiceDraftComposer
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    private val showIdeas = mutableStateOf(false)
    private val tasksOverview = mutableStateOf<TasksOverviewResponse?>(null)
    private val ideas = mutableStateOf<List<IdeaItem>>(emptyList())
    private val ideasBusy = mutableStateOf(false)
    private val materialSubject = mutableStateOf("")
    private val materialTitle = mutableStateOf("")
    private val materialContent = mutableStateOf("")
    private val materials = mutableStateOf<List<StudyMaterialResponse>>(emptyList())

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

    private var dictationClient: VoiceDictationClient? = null
    private val draftState = mutableStateOf(VoiceDraftComposer.State())
    private var dictationToken = 0L
    private val lastSubmittedPrompt = mutableStateOf<String?>(null)
    private val isSpeakingReply = mutableStateOf(false)
    private val replySpeaker by lazy { ReplySpeaker(applicationContext) { isSpeakingReply.value = it } }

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
        runCatching {
            val maxRefreshRate = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
            if (maxRefreshRate > 60f) {
                window.attributes = window.attributes.apply {
                    preferredRefreshRate = maxRefreshRate
                }
            }
        }
        ClientDiagnosticsReporter.installCrashHandler()
        AppUiStyleStore.init(applicationContext)
        refresh()
        val coreComplete = settings.isCoreSetupComplete(items.value)
        val enteredHomeBefore = requestedPermissions.getBoolean(KEY_ENTERED_HOME, false)
        showSetup.value = !(coreComplete || enteredHomeBefore)
        if (savedInstanceState != null) {
            showSetup.value = savedInstanceState.getBoolean(KEY_SHOW_SETUP, showSetup.value)
            userOpenedSetup.value = savedInstanceState.getBoolean(KEY_USER_OPENED_SETUP, false)
            showMaterials.value = savedInstanceState.getBoolean(KEY_SHOW_MATERIALS, false)
            showTodayTasks.value = savedInstanceState.getBoolean(KEY_SHOW_TODAY_TASKS, false)
            showIdeas.value = savedInstanceState.getBoolean(KEY_SHOW_IDEAS, false)
            materialSubject.value = savedInstanceState.getString(KEY_MATERIAL_SUBJECT).orEmpty()
            materialTitle.value = savedInstanceState.getString(KEY_MATERIAL_TITLE).orEmpty()
            materialContent.value = savedInstanceState.getString(KEY_MATERIAL_CONTENT).orEmpty()
            val restoredDraft = savedInstanceState.getString(KEY_ASSISTANT_TEXT).orEmpty()
            draftState.value = VoiceDraftComposer.onUserTextChanged(VoiceDraftComposer.State(), restoredDraft)
            textReply.value = savedInstanceState.getString(KEY_ASSISTANT_REPLY)
            previousInteractionId.value = savedInstanceState.getString(KEY_PREVIOUS_INTERACTION_ID)
            if (showMaterials.value) refreshMaterials()
            if (showTodayTasks.value) refreshTodayTasks()
            if (showIdeas.value) refreshIdeas()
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
            BackHandler(
                enabled = showMaterials.value ||
                    showTodayTasks.value ||
                    showIdeas.value ||
                    (showSetup.value && userOpenedSetup.value)
            ) {
                message.value = null
                when {
                    showMaterials.value -> showMaterials.value = false
                    showTodayTasks.value -> showTodayTasks.value = false
                    showIdeas.value -> showIdeas.value = false
                    showSetup.value && userOpenedSetup.value -> enterAssistantHome()
                }
            }
            val coreCompleteNow = settings.isCoreSetupComplete(items.value)
            val activeTasksCount = remember(tasksOverview.value) {
                tasksOverview.value?.let { TaskOverviewOrganizer.organize(it).nonRoutinePlanCount } ?: 0
            }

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
                    overview = tasksOverview.value,
                    busy = busy.value,
                    message = message.value,
                    onRefresh = ::refreshTodayTasks,
                    onStartTask = ::startTodayTask,
                    onCompleteTask = ::completeTodayTask,
                    onUpdateTask = ::updateTodayTask,
                    onCancelTask = ::cancelTodayTask,
                    onBack = {
                        message.value = null
                        showTodayTasks.value = false
                    },
                    onOpenIdeas = ::openIdeasFromNav,
                    onOpenSetup = ::openSetupFromNav,
                    setupNeedsAttention = !coreCompleteNow
                )
            } else if (showIdeas.value) {
                IdeasScreen(
                    ideas = ideas.value,
                    busy = ideasBusy.value,
                    message = message.value,
                    activeTaskCount = activeTasksCount,
                    onRefresh = ::refreshIdeas,
                    onCreateIdea = ::createIdea,
                    onUpdateIdea = ::updateIdea,
                    onTogglePin = ::togglePinIdea,
                    onToggleArchive = ::toggleArchiveIdea,
                    onDeleteIdea = ::deleteIdea,
                    onBack = {
                        message.value = null
                        showIdeas.value = false
                    },
                    onOpenTodayTasks = ::openTasksFromNav,
                    onOpenSetup = ::openSetupFromNav,
                    setupNeedsAttention = !coreCompleteNow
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
                    onOpenTodayTasks = ::openTasksFromNav,
                    onOpenIdeas = ::openIdeasFromNav,
                    onOpenAssistantHome = ::enterAssistantHome,
                    buildDescription = "APK ${BuildConfig.VERSION_NAME} / ${BuildConfig.BUILD_TYPE}\n" +
                        "${BuildConfig.SOURCE_REVISION}" +
                        (if (BuildConfig.SOURCE_DIRTY) " (с локальными изменениями)" else "") +
                        "\n${AppConfig.backendBaseUrl}\n${serverStatus.value}",
                    onCheckServer = ::checkServer,
                    activeTaskCount = activeTasksCount
                )
            } else {
                val homeDraft = draftState.value
                AssistantHomeScreen(
                    setupItems = items.value,
                    coreSetupComplete = coreCompleteNow,
                    textInput = homeDraft.text,
                    onTextInputChange = ::handleAssistantTextChanged,
                    attachedImage = attachedImage.value,
                    previewBitmap = attachedPreview.value,
                    attachmentStatus = attachmentStatus.value,
                    textBusy = textBusy.value,
                    textReply = textReply.value,
                    textToolBadge = textToolBadge.value,
                    textToolError = textToolError.value,
                    hasActiveTextSession = previousInteractionId.value != null,
                    activeStudyTaskId = activeStudyTaskId.value,
                    dictationState = homeDraft.dictation,
                    manualConfirmationRequired = homeDraft.manualConfirmationRequired,
                    lastSubmittedPrompt = lastSubmittedPrompt.value,
                    isSpeakingReply = isSpeakingReply.value,
                    snackbarMessage = message.value,
                    onAttachImage = ::launchImagePicker,
                    onClearImage = ::clearAttachedImage,
                    onSubmitText = { submitAssistantText() },
                    onCancelText = ::cancelAssistantText,
                    onResetTextSession = {
                        replySpeaker.stop()
                        previousInteractionId.value = null
                        lastSubmittedPrompt.value = null
                        textToolBadge.value = null
                        textToolError.value = false
                        activeStudyTaskId.value = null
                        textReply.value = null
                        attachmentStatus.value = null
                    },
                    onToggleVoiceInput = ::toggleVoiceInput,
                    onStopDictation = ::pauseDictationForTyping,
                    onToggleSpeakReply = { textReply.value?.let(replySpeaker::toggle) },
                    onOpenStudySprint = ::openStudySprint,
                    onOpenTodayTasks = ::openTasksFromNav,
                    onOpenIdeas = ::openIdeasFromNav,
                    onOpenSetup = ::openSetupFromNav,
                    onSnackbarConsumed = { message.value = null },
                    tasksOverview = tasksOverview.value,
                    taskActionBusy = busy.value,
                    onStartTask = ::startTodayTask,
                    onCompleteTask = ::completeTodayTask,
                    onUpdateTask = ::updateTodayTask,
                    onCancelTask = ::cancelTodayTask,
                    onQuickPrompt = { submitAssistantText(overrideText = it) }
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
        outState.putBoolean(KEY_SHOW_IDEAS, showIdeas.value)
        outState.putString(KEY_MATERIAL_SUBJECT, materialSubject.value)
        outState.putString(KEY_MATERIAL_TITLE, materialTitle.value)
        outState.putString(KEY_MATERIAL_CONTENT, materialContent.value)
        outState.putString(KEY_ASSISTANT_TEXT, draftState.value.text)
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
                    reloadTasksOverview(reportError = false)
                    if (showIdeas.value) reloadIdeas(reportError = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message.value = getString(R.string.setup_alarm_recovery_failed)
            }
        }
    }

    override fun onPause() {
        closeDictation()
        replySpeaker.stop()
        super.onPause()
    }

    override fun onDestroy() {
        textJob?.cancel()
        closeDictation()
        replySpeaker.close()
        clearAttachedImage()
        super.onDestroy()
    }

    private fun enterAssistantHome() {
        requestedPermissions.edit().putBoolean(KEY_ENTERED_HOME, true).apply()
        userOpenedSetup.value = false
        showSetup.value = false
        showIdeas.value = false
    }

    private fun openTasksFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showIdeas.value = false
        userOpenedSetup.value = false
        showSetup.value = false
        showTodayTasks.value = true
        refreshTodayTasks()
    }

    private fun openIdeasFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showTodayTasks.value = false
        userOpenedSetup.value = false
        showSetup.value = false
        showIdeas.value = true
        refreshIdeas()
    }

    private fun openSetupFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showTodayTasks.value = false
        showIdeas.value = false
        userOpenedSetup.value = true
        showSetup.value = true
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
                        attachmentStatus.value = null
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
    }

    private fun submitAssistantText(overrideText: String? = null) {
        if (textBusy.value) return
        val currentImage = attachedImage.value
        val currentText = (overrideText ?: draftState.value.text).trim()
        if (currentText.isEmpty() && currentImage == null) {
            message.value = "Введите вопрос или прикрепите скриншот."
            return
        }
        closeDictation()
        replySpeaker.stop()
        lastSubmittedPrompt.value = currentText.ifEmpty { "Вопрос по изображению" }
        draftState.value = VoiceDraftComposer.onSubmittedOrReset()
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
                        clearAttachedImage()
                        if (outcome.toolBadge == "Идея сохранена") {
                            lifecycleScope.launch { reloadIdeas(reportError = false) }
                        } else if (outcome.toolBadge != null) {
                            lifecycleScope.launch { reloadTasksOverview(reportError = false) }
                        }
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

    private fun pauseDictationForTyping() {
        if (!draftState.value.isListening && dictationClient == null) return
        dictationToken += 1L
        val current = dictationClient
        dictationClient = null
        current?.close()
        draftState.value = VoiceDraftComposer.onPauseRequested(draftState.value, immediateForTyping = true)
    }

    private fun handleAssistantTextChanged(newText: String) {
        if (dictationClient != null) {
            dictationToken += 1L
            val current = dictationClient
            dictationClient = null
            current?.close()
        }
        draftState.value = VoiceDraftComposer.onUserTextChanged(draftState.value, newText)
    }

    private fun toggleVoiceInput() {
        val current = dictationClient
        if (draftState.value.isListening && current != null) {
            draftState.value = VoiceDraftComposer.onPauseRequested(draftState.value, immediateForTyping = false)
            current.stopListening()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ClientDiagnosticsReporter.report("main_home", "voice_mic_permission_missing", "RECORD_AUDIO denied", level = "warning")
            message.value = getString(R.string.alarm_microphone_permission_needed)
            permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (dictationClient != null || textBusy.value) return
        replySpeaker.stop()
        dictationToken += 1L
        val token = dictationToken
        draftState.value = VoiceDraftComposer.onDictationStartRequested(draftState.value)
        var createdRef: VoiceDictationClient? = null
        val client = AndroidVoiceDictationClient(
            applicationContext,
            object : VoiceDictationCallbacks {
                override fun onState(state: DictationState) {
                    val active = createdRef
                    if (token != dictationToken || active == null || active !== dictationClient) return
                    draftState.value = VoiceDraftComposer.onDictationState(draftState.value, state)
                    if (!state.isListening) {
                        dictationClient = null
                        active.close()
                    }
                }

                override fun onFinalResult(text: String) {
                    val active = createdRef ?: return
                    if (token != dictationToken) return
                    if (dictationClient === active) {
                        dictationClient = null
                        active.close()
                    }
                    val reduction = VoiceDraftComposer.onFinalResult(draftState.value, text)
                    draftState.value = reduction.state
                    val autoText = reduction.autoSubmitText
                    if (autoText != null) {
                        submitAssistantText(overrideText = autoText)
                    }
                }
            }
        )
        createdRef = client
        dictationClient = client
        ClientDiagnosticsReporter.report("main_home", "home_dictation_started", "Started voice dictation from assistant home", level = "info")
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
        showIdeas.value = false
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

    private suspend fun reloadTasksOverview(reportError: Boolean = true): Boolean {
        return when (val res = restClient().fetchTasksOverview()) {
            is BackendResult.Success -> {
                tasksOverview.value = res.value
                TodayTaskAlarmSync.sync(applicationContext, res.value.tasks)
                true
            }
            is BackendResult.Failure -> {
                if (reportError) message.value = res.message
                false
            }
        }
    }

    private fun refreshTodayTasks() {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                reloadTasksOverview(reportError = true)
            } finally {
                busy.value = false
            }
        }
    }

    private suspend fun reloadIdeas(reportError: Boolean = true): Boolean {
        return when (val res = restClient().fetchIdeas(includeArchived = true)) {
            is BackendResult.Success -> {
                ideas.value = res.value.items
                true
            }
            is BackendResult.Failure -> {
                if (reportError) message.value = res.message
                false
            }
        }
    }

    private fun refreshIdeas() {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                reloadIdeas(reportError = true)
            } finally {
                ideasBusy.value = false
            }
        }
    }

    private fun createIdea(title: String, body: String, tag: String?, pinned: Boolean) {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().createIdea(IdeaCreateRequest(title = title, body = body, tag = tag, pinned = pinned))) {
                    is BackendResult.Success -> {
                        val saved = res.value
                        ideas.value = listOf(saved) + ideas.value.filterNot { it.id == saved.id }
                        message.value = "Идея сохранена"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                ideasBusy.value = false
            }
        }
    }

    private fun updateIdea(idea: IdeaItem, title: String, body: String, tag: String?, pinned: Boolean) {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        val clearTag = tag == null && !idea.tag.isNullOrBlank()
        val req = IdeaUpdateRequest(
            title = title,
            body = body,
            tag = tag,
            clearTag = clearTag,
            pinned = pinned
        )
        lifecycleScope.launch {
            try {
                when (val res = restClient().updateIdea(idea.id, req)) {
                    is BackendResult.Success -> {
                        val updated = res.value
                        ideas.value = listOf(updated) + ideas.value.filterNot { it.id == updated.id }
                        message.value = "Идея обновлена"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                ideasBusy.value = false
            }
        }
    }

    private fun togglePinIdea(idea: IdeaItem) {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().updateIdea(idea.id, IdeaUpdateRequest(pinned = !idea.pinned))) {
                    is BackendResult.Success -> {
                        val updated = res.value
                        ideas.value = listOf(updated) + ideas.value.filterNot { it.id == updated.id }
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                ideasBusy.value = false
            }
        }
    }

    private fun toggleArchiveIdea(idea: IdeaItem) {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        val targetArchived = !idea.archived
        lifecycleScope.launch {
            try {
                when (val res = restClient().updateIdea(idea.id, IdeaUpdateRequest(archived = targetArchived))) {
                    is BackendResult.Success -> {
                        val updated = res.value
                        ideas.value = listOf(updated) + ideas.value.filterNot { it.id == updated.id }
                        message.value = if (targetArchived) "Идея убрана в архив" else "Идея возвращена из архива"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                ideasBusy.value = false
            }
        }
    }

    private fun deleteIdea(idea: IdeaItem) {
        if (ideasBusy.value) return
        ideasBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().deleteIdea(idea.id)) {
                    is BackendResult.Success -> {
                        ideas.value = ideas.value.filterNot { it.id == idea.id }
                        message.value = "Идея удалена"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                ideasBusy.value = false
            }
        }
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
                        reloadTasksOverview(reportError = false)
                        val timeText = res.value.checkInAtIso?.let(TaskOverviewOrganizer::formatTimeOnly)
                        message.value = if (!timeText.isNullOrBlank()) {
                            "В работе: ${task.title} · проверю в $timeText"
                        } else {
                            "В работе: ${task.title} (напомню проверить)"
                        }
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
                        if (!reloadTasksOverview(reportError = false)) {
                            tasksOverview.value = tasksOverview.value?.let { cur ->
                                cur.copy(
                                    tasks = cur.tasks.map { item ->
                                        if (item.id == task.id) {
                                            val localCompleted = res.value.completedAtIso?.let { raw ->
                                                runCatching {
                                                    java.time.OffsetDateTime.parse(raw)
                                                        .atZoneSameInstant(java.time.ZoneId.of(cur.timezone))
                                                        .toOffsetDateTime()
                                                        .toString()
                                                }.getOrNull()
                                            }
                                            item.copy(
                                                status = "completed",
                                                completedAtLocalIso = localCompleted ?: item.scheduledAtLocalIso
                                            )
                                        } else {
                                            item
                                        }
                                    }
                                )
                            }
                        }
                        message.value = "Выполнено: ${task.title}"
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun updateTodayTask(task: TodayTaskItem, request: TaskUpdateRequest) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().updateTask(task.id, request)) {
                    is BackendResult.Success -> {
                        res.value.alarmDirective?.let {
                            EscalationAlarmScheduler.scheduleFromDirective(applicationContext, it)
                        }
                        reloadTasksOverview(reportError = false)
                        message.value = if (request.scheduledAtIso != null) {
                            "Перенесено: ${res.value.title}"
                        } else {
                            "Обновлено: ${res.value.title}"
                        }
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun cancelTodayTask(task: TodayTaskItem, cancelSeries: Boolean = false) {
        if (busy.value) return
        busy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().cancelTask(task.id, cancelSeries = cancelSeries)) {
                    is BackendResult.Success -> {
                        runCatching { EscalationAlarmScheduler.cancelForTask(applicationContext, task.id) }
                        if (!reloadTasksOverview(reportError = false)) {
                            tasksOverview.value = tasksOverview.value?.let { cur ->
                                cur.copy(tasks = cur.tasks.filterNot { it.id == task.id })
                            }
                        }
                        message.value = if (res.value.seriesCancelled) {
                            "Серия отменена: ${task.title}"
                        } else {
                            "Отменено: ${task.title}"
                        }
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                busy.value = false
            }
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
        private const val KEY_SHOW_IDEAS = "show_ideas"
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

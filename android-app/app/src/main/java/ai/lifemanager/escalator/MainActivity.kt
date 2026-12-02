package ai.lifemanager.escalator

import ai.lifemanager.escalator.analytics.UsageAnalyticsScreen
import ai.lifemanager.escalator.analytics.UsageRangeOption
import ai.lifemanager.escalator.appusage.AndroidAppUsageCollector
import ai.lifemanager.escalator.appusage.AppUsageConsentStore
import ai.lifemanager.escalator.appusage.AppUsageRangeOption
import ai.lifemanager.escalator.appusage.AppUsageScreen
import ai.lifemanager.escalator.appusage.AppUsageSyncPolicy
import ai.lifemanager.escalator.assist.AssistantHomeScreen
import ai.lifemanager.escalator.assist.AssistantTurnCoordinator
import ai.lifemanager.escalator.assist.AssistantTurnOutcome
import ai.lifemanager.escalator.assist.AttachmentEncoder
import ai.lifemanager.escalator.assist.ComposerAttachment
import ai.lifemanager.escalator.assist.ReplySpeaker
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.escalation.TodayTaskAlarmSync
import ai.lifemanager.escalator.finance.FinanceWalletScreen
import ai.lifemanager.escalator.ideas.IdeasScreen
import ai.lifemanager.escalator.materials.SharedStudyMaterialDraft
import ai.lifemanager.escalator.materials.StudyMaterialsScreen
import ai.lifemanager.escalator.net.AdaptiveBackendRouter
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.PcProbeResult
import ai.lifemanager.escalator.net.RoutingMode
import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import ai.lifemanager.escalator.net.dto.AppUsageSummaryResponse
import ai.lifemanager.escalator.net.dto.AppUsageSyncRequest
import ai.lifemanager.escalator.net.dto.FinanceOverviewResponse
import ai.lifemanager.escalator.net.dto.FinanceSettingsUpdateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionCreateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
import ai.lifemanager.escalator.net.dto.FinanceTransactionUpdateRequest
import ai.lifemanager.escalator.net.dto.IdeaCreateRequest
import ai.lifemanager.escalator.net.dto.IdeaItem
import ai.lifemanager.escalator.net.dto.IdeaUpdateRequest
import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.UsageAnalyticsSummaryResponse
import ai.lifemanager.escalator.net.dto.UsageTurnsResponse
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.onboarding.SetupScreen
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer
import ai.lifemanager.escalator.tasks.TodayTasksScreen
import ai.lifemanager.escalator.ui.theme.AppUiStyleStore
import ai.lifemanager.escalator.updates.AppUpdateInstaller
import ai.lifemanager.escalator.updates.AppUpdatePolicy
import ai.lifemanager.escalator.updates.InstallLaunchResult
import ai.lifemanager.escalator.voice.AndroidVoiceDictationClient
import ai.lifemanager.escalator.voice.DictationState
import ai.lifemanager.escalator.voice.VoiceDictationCallbacks
import ai.lifemanager.escalator.voice.VoiceDictationClient
import ai.lifemanager.escalator.voice.VoiceDraftComposer
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    private val pcProbeBusy = mutableStateOf(false)
    private val appUpdateStatus = mutableStateOf<String?>(null)
    private val appUpdateAvailable = mutableStateOf<AppUpdateInfoResponse?>(null)
    private val appUpdateBusy = mutableStateOf(false)
    private val appUpdateProgress = mutableStateOf<Float?>(null)
    private var pendingUpdateApkFile: java.io.File? = null

    private val showSetup = mutableStateOf(false)
    private val userOpenedSetup = mutableStateOf(false)
    private val showMaterials = mutableStateOf(false)
    private val showTodayTasks = mutableStateOf(false)
    private val showWallet = mutableStateOf(false)
    private val showIdeas = mutableStateOf(false)
    private val showAnalytics = mutableStateOf(false)
    private val tasksOverview = mutableStateOf<TasksOverviewResponse?>(null)
    private val financeOverview = mutableStateOf<FinanceOverviewResponse?>(null)
    private val financeRange = mutableStateOf("month")
    private val financeBusy = mutableStateOf(false)
    private val ideas = mutableStateOf<List<IdeaItem>>(emptyList())
    private val ideasBusy = mutableStateOf(false)
    private val analyticsSummary = mutableStateOf<UsageAnalyticsSummaryResponse?>(null)
    private val analyticsTurns = mutableStateOf<UsageTurnsResponse?>(null)
    private val analyticsRange = mutableStateOf(UsageRangeOption.H24)
    private val analyticsCustomStartIso = mutableStateOf<String?>(null)
    private val analyticsCustomEndIso = mutableStateOf<String?>(null)
    private val analyticsModelFilter = mutableStateOf<String?>(null)
    private val analyticsPurposeFilter = mutableStateOf<String?>(null)
    private val analyticsBusy = mutableStateOf(false)
    private val analyticsLoadingMore = mutableStateOf(false)
    private val analyticsError = mutableStateOf<String?>(null)
    private val appUsageConsentStore by lazy { AppUsageConsentStore(this) }
    private val showAppUsage = mutableStateOf(false)
    private val appUsageConsentEnabled = mutableStateOf(false)
    private val appUsageOsGranted = mutableStateOf(false)
    private val appUsageSummary = mutableStateOf<AppUsageSummaryResponse?>(null)
    private val appUsageRange = mutableStateOf(AppUsageRangeOption.TODAY)
    private val appUsageCustomStartIso = mutableStateOf<String?>(null)
    private val appUsageCustomEndIso = mutableStateOf<String?>(null)
    private val appUsagePackageFilter = mutableStateOf<String?>(null)
    private val appUsageCategoryFilter = mutableStateOf<String?>(null)
    private val appUsageBusy = mutableStateOf(false)
    private val appUsageStatus = mutableStateOf<String?>(null)
    private val appUsageError = mutableStateOf<String?>(null)
    private val materialSubject = mutableStateOf("")
    private val materialTitle = mutableStateOf("")
    private val materialContent = mutableStateOf("")
    private val materials = mutableStateOf<List<StudyMaterialResponse>>(emptyList())

    private val attachments = mutableStateOf<List<ComposerAttachment>>(emptyList())
    private val attachmentStatus = mutableStateOf<String?>(null)
    private val attachmentStatusIsError = mutableStateOf(false)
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
    private val pickMedia = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(ComposerAttachment.MAX_ATTACHMENTS)
    ) { uris ->
        if (uris.isEmpty()) {
            attachmentStatus.value = null
            attachmentStatusIsError.value = false
            ClientDiagnosticsReporter.report("main_home", "image_picker_cancelled", "User cancelled image selection", level = "info")
        } else {
            attachSelectedUris(uris)
        }
    }
    private val pickDocuments = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) {
            attachmentStatus.value = null
            attachmentStatusIsError.value = false
            ClientDiagnosticsReporter.report("main_home", "file_picker_cancelled", "User cancelled document selection", level = "info")
        } else {
            attachSelectedUris(uris)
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
        ClientDiagnosticsReporter.init(applicationContext)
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
            showWallet.value = savedInstanceState.getBoolean(KEY_SHOW_WALLET, false)
            financeRange.value = savedInstanceState.getString(KEY_FINANCE_RANGE) ?: "month"
            showIdeas.value = savedInstanceState.getBoolean(KEY_SHOW_IDEAS, false)
            showAnalytics.value = savedInstanceState.getBoolean(KEY_SHOW_ANALYTICS, false)
            showAppUsage.value = savedInstanceState.getBoolean(KEY_SHOW_APP_USAGE, false)
            materialSubject.value = savedInstanceState.getString(KEY_MATERIAL_SUBJECT).orEmpty()
            materialTitle.value = savedInstanceState.getString(KEY_MATERIAL_TITLE).orEmpty()
            materialContent.value = savedInstanceState.getString(KEY_MATERIAL_CONTENT).orEmpty()
            val restoredDraft = savedInstanceState.getString(KEY_ASSISTANT_TEXT).orEmpty()
            draftState.value = VoiceDraftComposer.onUserTextChanged(VoiceDraftComposer.State(), restoredDraft)
            textReply.value = savedInstanceState.getString(KEY_ASSISTANT_REPLY)
            previousInteractionId.value = savedInstanceState.getString(KEY_PREVIOUS_INTERACTION_ID)
            if (showMaterials.value) refreshMaterials()
            if (showTodayTasks.value) refreshTodayTasks()
            if (showWallet.value) refreshFinanceOverview()
            if (showIdeas.value) refreshIdeas()
            if (showAnalytics.value) refreshAnalytics()
            if (showAppUsage.value) refreshAppUsage(forceSync = false)
        } else {
            consumeShareIntent(intent)
        }
        refreshAppUsagePrivacyState()
        lifecycleScope.launch {
            AdaptiveBackendRouter.probePcHealth(force = false)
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
                enabled = showAnalytics.value ||
                    showAppUsage.value ||
                    showMaterials.value ||
                    showTodayTasks.value ||
                    showWallet.value ||
                    showIdeas.value ||
                    (showSetup.value && userOpenedSetup.value)
            ) {
                message.value = null
                when {
                    showAnalytics.value -> {
                        analyticsError.value = null
                        showAnalytics.value = false
                    }
                    showAppUsage.value -> {
                        appUsageError.value = null
                        appUsageStatus.value = null
                        showAppUsage.value = false
                    }
                    showMaterials.value -> showMaterials.value = false
                    showTodayTasks.value -> showTodayTasks.value = false
                    showWallet.value -> showWallet.value = false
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
                    onOpenWallet = ::openWalletFromNav,
                    onOpenIdeas = ::openIdeasFromNav,
                    onOpenSetup = ::openSetupFromNav,
                    setupNeedsAttention = !coreCompleteNow
                )
            } else if (showWallet.value) {
                FinanceWalletScreen(
                    overview = financeOverview.value,
                    selectedRange = financeRange.value,
                    busy = financeBusy.value,
                    message = message.value,
                    activeTaskCount = activeTasksCount,
                    onSelectRange = ::selectFinanceRange,
                    onRefresh = ::refreshFinanceOverview,
                    onCreateTransaction = ::createFinanceTx,
                    onUpdateTransaction = ::updateFinanceTx,
                    onDeleteTransaction = ::deleteFinanceTx,
                    onUpdateSettings = ::saveFinanceSettings,
                    onQuickVoiceLog = ::openQuickFinanceVoice,
                    onBack = {
                        message.value = null
                        showWallet.value = false
                    },
                    onOpenTodayTasks = ::openTasksFromNav,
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
                    onOpenWallet = ::openWalletFromNav,
                    onOpenSetup = ::openSetupFromNav,
                    setupNeedsAttention = !coreCompleteNow
                )
            } else if (showAnalytics.value) {
                UsageAnalyticsScreen(
                    summary = analyticsSummary.value,
                    turns = analyticsTurns.value,
                    selectedRange = analyticsRange.value,
                    customStartIso = analyticsCustomStartIso.value,
                    customEndIso = analyticsCustomEndIso.value,
                    selectedModel = analyticsModelFilter.value,
                    selectedPurpose = analyticsPurposeFilter.value,
                    busy = analyticsBusy.value,
                    loadingMore = analyticsLoadingMore.value,
                    errorMessage = analyticsError.value,
                    onSelectRange = ::selectAnalyticsRange,
                    onSelectCustomRange = ::selectAnalyticsCustomRange,
                    onSelectModel = ::selectAnalyticsModel,
                    onSelectPurpose = ::selectAnalyticsPurpose,
                    onRefresh = ::refreshAnalytics,
                    onLoadMoreTurns = ::loadMoreAnalyticsTurns,
                    onBack = {
                        analyticsError.value = null
                        showAnalytics.value = false
                    }
                )
            } else if (showAppUsage.value) {
                AppUsageScreen(
                    summary = appUsageSummary.value,
                    consentEnabled = appUsageConsentEnabled.value,
                    osPermissionGranted = appUsageOsGranted.value,
                    selectedRange = appUsageRange.value,
                    customStartIso = appUsageCustomStartIso.value,
                    customEndIso = appUsageCustomEndIso.value,
                    selectedPackage = appUsagePackageFilter.value,
                    selectedCategory = appUsageCategoryFilter.value,
                    busy = appUsageBusy.value,
                    statusMessage = appUsageStatus.value,
                    errorMessage = appUsageError.value,
                    onToggleConsent = ::toggleAppUsageConsent,
                    onOpenUsageSettings = ::openAppUsageSettings,
                    onEraseAllData = ::eraseAllAppUsage,
                    onSelectRange = ::selectAppUsageRange,
                    onSelectCustomRange = ::selectAppUsageCustomRange,
                    onSelectPackage = ::selectAppUsagePackage,
                    onSelectCategory = ::selectAppUsageCategory,
                    onRefresh = { refreshAppUsage(forceSync = true) },
                    onBack = {
                        appUsageError.value = null
                        appUsageStatus.value = null
                        showAppUsage.value = false
                    }
                )
            } else if (showSetup.value) {
                val routerSnap = AdaptiveBackendRouter.state.collectAsState().value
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
                    onOpenWallet = ::openWalletFromNav,
                    onOpenIdeas = ::openIdeasFromNav,
                    onOpenAnalytics = ::openAnalyticsFromSetup,
                    onOpenAppUsage = ::openAppUsageFromSetup,
                    onOpenAssistantHome = ::enterAssistantHome,
                    buildDescription = "APK ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) / ${BuildConfig.BUILD_TYPE}\n" +
                        "${BuildConfig.SOURCE_REVISION}" +
                        (if (BuildConfig.SOURCE_DIRTY) " (с локальными изменениями)" else "") +
                        "\n${AppConfig.backendBaseUrl}\n${serverStatus.value}",
                    onCheckServer = ::checkServer,
                    activeTaskCount = activeTasksCount,
                    appUpdateStatus = appUpdateStatus.value,
                    appUpdateAvailable = appUpdateAvailable.value,
                    appUpdateBusy = appUpdateBusy.value,
                    appUpdateProgress = appUpdateProgress.value,
                    onCheckAppUpdate = ::checkAppUpdate,
                    onDownloadAndInstallUpdate = ::downloadAndInstallAppUpdate,
                    routerSnapshot = routerSnap,
                    pcProbeBusy = pcProbeBusy.value,
                    onSelectRoutingMode = { mode ->
                        AdaptiveBackendRouter.setMode(mode)
                        if (mode != RoutingMode.GCP_ONLY) {
                            probePcServer(showSnackbar = false)
                        }
                    },
                    onSavePcUrl = ::savePcBaseUrl,
                    onProbePcServer = { probePcServer(showSnackbar = true) }
                )
            } else {
                val homeDraft = draftState.value
                AssistantHomeScreen(
                    setupItems = items.value,
                    coreSetupComplete = coreCompleteNow,
                    textInput = homeDraft.text,
                    onTextInputChange = ::handleAssistantTextChanged,
                    attachments = attachments.value,
                    attachmentStatus = attachmentStatus.value,
                    attachmentStatusIsError = attachmentStatusIsError.value,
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
                    onPickMedia = ::launchMediaPicker,
                    onPickFiles = ::launchFilePicker,
                    onRemoveAttachment = ::removeAttachment,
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
                        attachmentStatusIsError.value = false
                    },
                    onToggleVoiceInput = ::toggleVoiceInput,
                    onStopDictation = ::pauseDictationForTyping,
                    onToggleSpeakReply = { textReply.value?.let(replySpeaker::toggle) },
                    onOpenStudySprint = ::openStudySprint,
                    onOpenTodayTasks = ::openTasksFromNav,
                    onOpenWallet = ::openWalletFromNav,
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
        outState.putBoolean(KEY_SHOW_WALLET, showWallet.value)
        outState.putString(KEY_FINANCE_RANGE, financeRange.value)
        outState.putBoolean(KEY_SHOW_IDEAS, showIdeas.value)
        outState.putBoolean(KEY_SHOW_ANALYTICS, showAnalytics.value)
        outState.putBoolean(KEY_SHOW_APP_USAGE, showAppUsage.value)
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
        refreshAppUsagePrivacyState()
        pendingUpdateApkFile?.let { pending ->
            if (packageManager.canRequestPackageInstalls()) {
                pendingUpdateApkFile = null
                when (val launch = AppUpdateInstaller.launchInstall(this, pending)) {
                    is InstallLaunchResult.Launched ->
                        appUpdateStatus.value = "Открыт системный установщик Android. Подтвердите обновление."
                    is InstallLaunchResult.Failed ->
                        appUpdateStatus.value = launch.message
                    is InstallLaunchResult.PermissionRequired -> Unit
                }
            }
        }
        if (showSetup.value && !userOpenedSetup.value && settings.isCoreSetupComplete(items.value)) {
            enterAssistantHome()
        }
        lifecycleScope.launch {
            try {
                EscalationAlarmScheduler.restore(applicationContext)
                if (!showSetup.value && settings.isCoreSetupComplete(items.value)) {
                    reloadTasksOverview(reportError = false)
                    if (showWallet.value) reloadFinanceOverview(reportError = false)
                    if (showIdeas.value) reloadIdeas(reportError = false)
                }
                if (showAnalytics.value && !analyticsBusy.value) {
                    reloadAnalytics(reportError = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message.value = getString(R.string.setup_alarm_recovery_failed)
            }
            if (showAppUsage.value && !appUsageBusy.value) {
                refreshAppUsage(forceSync = true)
            } else if (!appUsageBusy.value && shouldAutoSyncAppUsage()) {
                runCatching { syncAppUsageBucketsIfEligible() }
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
        clearAttachments()
        super.onDestroy()
    }

    private fun enterAssistantHome() {
        requestedPermissions.edit().putBoolean(KEY_ENTERED_HOME, true).apply()
        userOpenedSetup.value = false
        showSetup.value = false
        showWallet.value = false
        showIdeas.value = false
        showAnalytics.value = false
        showAppUsage.value = false
    }

    private fun openTasksFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showWallet.value = false
        showIdeas.value = false
        showAnalytics.value = false
        showAppUsage.value = false
        userOpenedSetup.value = false
        showSetup.value = false
        showTodayTasks.value = true
        refreshTodayTasks()
    }

    private fun openWalletFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showTodayTasks.value = false
        showIdeas.value = false
        showAnalytics.value = false
        showAppUsage.value = false
        userOpenedSetup.value = false
        showSetup.value = false
        showWallet.value = true
        refreshFinanceOverview()
    }

    private fun openQuickFinanceVoice() {
        message.value = null
        showMaterials.value = false
        showTodayTasks.value = false
        showWallet.value = false
        showIdeas.value = false
        showAnalytics.value = false
        showAppUsage.value = false
        userOpenedSetup.value = false
        showSetup.value = false
        enterAssistantHome()
        toggleVoiceInput()
    }

    private fun openIdeasFromNav() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        showMaterials.value = false
        showTodayTasks.value = false
        showWallet.value = false
        showAnalytics.value = false
        showAppUsage.value = false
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
        showWallet.value = false
        showIdeas.value = false
        showAnalytics.value = false
        showAppUsage.value = false
        userOpenedSetup.value = true
        showSetup.value = true
    }

    private fun openAnalyticsFromSetup() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        analyticsError.value = null
        showAppUsage.value = false
        showAnalytics.value = true
        refreshAnalytics()
    }

    private fun openAppUsageFromSetup() {
        closeDictation()
        replySpeaker.stop()
        message.value = null
        appUsageError.value = null
        appUsageStatus.value = null
        showAnalytics.value = false
        showAppUsage.value = true
        refreshAppUsagePrivacyState()
        refreshAppUsage(forceSync = true)
    }

    private fun launchMediaPicker() {
        if (textBusy.value) return
        if (attachments.value.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            attachmentStatus.value = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
            attachmentStatusIsError.value = true
            return
        }
        closeDictation()
        try {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            attachmentStatus.value = "На устройстве не найден системный выбор изображений."
            attachmentStatusIsError.value = true
            ClientDiagnosticsReporter.report("main_home", "image_picker_unavailable", "No photo picker activity", level = "warning")
        }
    }

    private fun launchFilePicker() {
        if (textBusy.value) return
        if (attachments.value.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            attachmentStatus.value = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
            attachmentStatusIsError.value = true
            return
        }
        closeDictation()
        try {
            pickDocuments.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            attachmentStatus.value = "На устройстве не найден системный выбор файлов."
            attachmentStatusIsError.value = true
            ClientDiagnosticsReporter.report("main_home", "file_picker_unavailable", "No document picker activity", level = "warning")
        }
    }

    private fun attachSelectedUris(uris: List<Uri>) {
        if (textBusy.value || uris.isEmpty()) return
        textBusy.value = true
        attachmentStatus.value = "Подготовка вложений…"
        attachmentStatusIsError.value = false
        val existing = attachments.value
        lifecycleScope.launch {
            try {
                val batch = withContext(Dispatchers.Default) {
                    AttachmentEncoder.encodeBatch(applicationContext, uris, existing, "main_home")
                }
                if (batch.added.isNotEmpty()) {
                    attachments.value = attachments.value + batch.added
                }
                attachmentStatus.value = batch.firstError
                attachmentStatusIsError.value = batch.firstError != null
            } finally {
                textBusy.value = false
            }
        }
    }

    private fun removeAttachment(id: String) {
        val current = attachments.value
        val removed = current.firstOrNull { it.id == id } ?: return
        removed.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        attachments.value = current.filterNot { it.id == id }
        attachmentStatus.value = null
        attachmentStatusIsError.value = false
    }

    private fun clearAttachments() {
        attachments.value.forEach { item ->
            item.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
        attachments.value = emptyList()
        attachmentStatus.value = null
        attachmentStatusIsError.value = false
    }

    private fun submitAssistantText(overrideText: String? = null) {
        if (textBusy.value) return
        val currentAttachments = attachments.value
        val currentText = (overrideText ?: draftState.value.text).trim()
        if (currentText.isEmpty() && currentAttachments.isEmpty()) {
            message.value = "Введите вопрос или прикрепите вложение."
            return
        }
        closeDictation()
        replySpeaker.stop()
        lastSubmittedPrompt.value = currentText.ifEmpty { AttachmentEncoder.defaultPromptForAttachments(currentAttachments) }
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
                        attachments = currentAttachments,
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
                        clearAttachments()
                        if (outcome.toolBadge == "Идея сохранена") {
                            lifecycleScope.launch { reloadIdeas(reportError = false) }
                        } else if (outcome.toolBadge?.contains("бюджет", ignoreCase = true) == true) {
                            lifecycleScope.launch { reloadFinanceOverview(reportError = false) }
                        } else if (outcome.toolBadge != null) {
                            lifecycleScope.launch { reloadTasksOverview(reportError = false) }
                        }
                    }
                    is AssistantTurnOutcome.Cancelled -> {
                        textReply.value = "Запрос отменён."
                    }
                    is AssistantTurnOutcome.Failed -> {
                        if (outcome.clearSession) {
                            previousInteractionId.value = null
                        }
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
        showWallet.value = false
        showIdeas.value = false
        showMaterials.value = true
        refreshMaterials()
    }

    private fun restClient(): BackendOrchestratorRestClient =
        restClientFactory?.invoke() ?: BackendOrchestratorRestClient.adaptive(AppConfig.deviceApiToken)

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
                        val nodeLabel = result.value.node ?: "gcp"
                        "Узел: $nodeLabel · Сервер ${build.apiVersion}\n${build.revision}\n" +
                            "SDK ${build.googleGenaiVersion}\nGemini этим запросом не проверялся"
                    }
                }
            } finally {
                busy.value = false
            }
        }
    }

    private fun savePcBaseUrl(rawUrl: String) {
        if (AdaptiveBackendRouter.setPcBaseUrlOverride(rawUrl)) {
            message.value = "Адрес ПК сохранён"
            probePcServer(showSnackbar = true)
        } else {
            message.value = "Укажите корректный http(s):// адрес ПК"
        }
    }

    private fun probePcServer(showSnackbar: Boolean = true) {
        if (pcProbeBusy.value) return
        pcProbeBusy.value = true
        lifecycleScope.launch {
            try {
                val res = AdaptiveBackendRouter.probePcHealth(force = true)
                if (showSnackbar) {
                    message.value = when (res) {
                        is PcProbeResult.Healthy -> "ПК доступен (${res.latencyMs} мс)"
                        is PcProbeResult.Unreachable -> "ПК недоступен (${res.reason}). Резерв: GCP."
                        is PcProbeResult.NotConfigured -> "Адрес ПК не настроен"
                    }
                }
            } finally {
                pcProbeBusy.value = false
            }
        }
    }

    private fun checkAppUpdate() {
        if (appUpdateBusy.value) return
        appUpdateBusy.value = true
        appUpdateProgress.value = null
        appUpdateStatus.value = "Проверяю обновление на сервере…"
        lifecycleScope.launch {
            try {
                when (val res = restClient().getAppUpdateInfo()) {
                    is BackendResult.Failure -> {
                        appUpdateAvailable.value = null
                        appUpdateStatus.value = res.message
                    }
                    is BackendResult.Success -> {
                        val remote = res.value
                        if (
                            AppUpdatePolicy.isUpdateAvailable(
                                localVersionCode = BuildConfig.VERSION_CODE,
                                localRevision = BuildConfig.SOURCE_REVISION,
                                localDirty = BuildConfig.SOURCE_DIRTY,
                                remote = remote
                            )
                        ) {
                            appUpdateAvailable.value = remote
                            val revShort = remote.revision?.take(7).orEmpty()
                            val sizeLabel = AppUpdatePolicy.formatSizeMb(remote.sizeBytes)
                            appUpdateStatus.value = buildString {
                                append("Доступна версия ${remote.versionName ?: "?"} ($revShort)")
                                if (sizeLabel.isNotEmpty()) append(" • $sizeLabel")
                            }
                        } else {
                            appUpdateAvailable.value = null
                            appUpdateStatus.value = if (remote.available) {
                                "Установлена актуальная сборка (${BuildConfig.SOURCE_REVISION.take(7)})."
                            } else {
                                "На сервере пока нет опубликованного обновления APK."
                            }
                        }
                    }
                }
            } finally {
                appUpdateBusy.value = false
            }
        }
    }

    private fun downloadAndInstallAppUpdate() {
        val remote = appUpdateAvailable.value ?: return
        if (appUpdateBusy.value) return
        appUpdateBusy.value = true
        appUpdateProgress.value = 0f
        appUpdateStatus.value = "Скачиваю обновление APK…"
        lifecycleScope.launch {
            try {
                val downloaded = AppUpdateInstaller.downloadVerifiedApk(
                    context = applicationContext,
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken,
                    remote = remote,
                    onProgress = { progress -> appUpdateProgress.value = progress }
                )
                downloaded.onSuccess { file ->
                    when (val launch = AppUpdateInstaller.launchInstall(this@MainActivity, file)) {
                        is InstallLaunchResult.Launched -> {
                            pendingUpdateApkFile = null
                            appUpdateStatus.value = "Открыт системный установщик Android. Подтвердите обновление."
                        }
                        is InstallLaunchResult.PermissionRequired -> {
                            pendingUpdateApkFile = file
                            appUpdateStatus.value = "Разрешите установку из этого источника в настройках Android и вернитесь — установка продолжится автоматически."
                        }
                        is InstallLaunchResult.Failed -> {
                            pendingUpdateApkFile = null
                            appUpdateStatus.value = launch.message
                        }
                    }
                }.onFailure { err ->
                    appUpdateStatus.value = err.message ?: "Не удалось скачать обновление."
                }
            } finally {
                appUpdateProgress.value = null
                appUpdateBusy.value = false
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

    private fun selectAnalyticsRange(option: UsageRangeOption) {
        if (analyticsRange.value == option && option != UsageRangeOption.CUSTOM) return
        analyticsRange.value = option
        if (option != UsageRangeOption.CUSTOM) {
            analyticsCustomStartIso.value = null
            analyticsCustomEndIso.value = null
        }
        refreshAnalytics()
    }

    private fun selectAnalyticsCustomRange(startIso: String, endIso: String) {
        analyticsRange.value = UsageRangeOption.CUSTOM
        analyticsCustomStartIso.value = startIso
        analyticsCustomEndIso.value = endIso
        refreshAnalytics()
    }

    private fun selectAnalyticsModel(model: String?) {
        analyticsModelFilter.value = model?.trim()?.takeIf { it.isNotEmpty() }
        refreshAnalytics()
    }

    private fun selectAnalyticsPurpose(purpose: String?) {
        analyticsPurposeFilter.value = purpose?.trim()?.takeIf { it.isNotEmpty() }
        refreshAnalytics()
    }

    private fun refreshAnalytics() {
        if (analyticsBusy.value) return
        analyticsBusy.value = true
        analyticsError.value = null
        lifecycleScope.launch {
            try {
                reloadAnalytics(reportError = true)
            } finally {
                analyticsBusy.value = false
            }
        }
    }

    private suspend fun reloadAnalytics(reportError: Boolean = true) {
        val range = analyticsRange.value.apiValue
        val startIso = analyticsCustomStartIso.value
        val endIso = analyticsCustomEndIso.value
        val model = analyticsModelFilter.value
        val purpose = analyticsPurposeFilter.value
        if (analyticsRange.value == UsageRangeOption.CUSTOM && (startIso.isNullOrBlank() || endIso.isNullOrBlank())) {
            return
        }
        val (sumRes, turnsRes) = coroutineScope {
            val sumDef = async {
                restClient().getUsageAnalyticsSummary(
                    range = range,
                    startIso = startIso,
                    endIso = endIso,
                    model = model,
                    purpose = purpose
                )
            }
            val turnsDef = async {
                restClient().getUsageAnalyticsTurns(
                    range = range,
                    startIso = startIso,
                    endIso = endIso,
                    model = model,
                    purpose = purpose,
                    limit = 20,
                    offset = 0
                )
            }
            sumDef.await() to turnsDef.await()
        }
        var failureMsg: String? = null
        when (sumRes) {
            is BackendResult.Success -> analyticsSummary.value = sumRes.value
            is BackendResult.Failure -> failureMsg = sumRes.message
        }
        when (turnsRes) {
            is BackendResult.Success -> analyticsTurns.value = turnsRes.value
            is BackendResult.Failure -> if (failureMsg == null) failureMsg = turnsRes.message
        }
        if (failureMsg != null && reportError) {
            analyticsError.value = failureMsg
        }
    }

    private fun loadMoreAnalyticsTurns() {
        val current = analyticsTurns.value ?: return
        if (!current.hasMore || analyticsBusy.value || analyticsLoadingMore.value) return
        analyticsLoadingMore.value = true
        analyticsError.value = null
        lifecycleScope.launch {
            try {
                val res = restClient().getUsageAnalyticsTurns(
                    range = analyticsRange.value.apiValue,
                    startIso = analyticsCustomStartIso.value,
                    endIso = analyticsCustomEndIso.value,
                    model = analyticsModelFilter.value,
                    purpose = analyticsPurposeFilter.value,
                    limit = current.limit.coerceIn(1, 100),
                    offset = current.items.size
                )
                when (res) {
                    is BackendResult.Success -> {
                        val seen = HashSet<String>(current.items.size + res.value.items.size)
                        val merged = buildList {
                            current.items.forEach { if (seen.add(it.turnId)) add(it) }
                            res.value.items.forEach { if (seen.add(it.turnId)) add(it) }
                        }
                        analyticsTurns.value = res.value.copy(items = merged)
                    }
                    is BackendResult.Failure -> analyticsError.value = res.message
                }
            } finally {
                analyticsLoadingMore.value = false
            }
        }
    }

    private fun refreshAppUsagePrivacyState() {
        val osGranted = AndroidAppUsageCollector.hasUsageStatsPermission(this)
        appUsageConsentStore.ensureConsentIfOsGranted(osGranted)
        appUsageConsentEnabled.value = appUsageConsentStore.isConsentEnabled()
        appUsageOsGranted.value = osGranted
    }

    private fun shouldAutoSyncAppUsage(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!appUsageConsentEnabled.value || !appUsageOsGranted.value) return false
        val lastSynced = appUsageConsentStore.lastSyncedAtMs()
        return nowMs - lastSynced >= APP_USAGE_AUTO_SYNC_INTERVAL_MS
    }

    private fun toggleAppUsageConsent(enabled: Boolean) {
        val nowMs = System.currentTimeMillis()
        appUsageConsentStore.setConsentEnabled(enabled, nowMs = nowMs)
        refreshAppUsagePrivacyState()
        appUsageError.value = null
        appUsageStatus.value = when {
            enabled && !appUsageOsGranted.value ->
                "Согласие включено. Выдайте доступ к статистике использования в настройках Android."
            enabled ->
                "Сбор экранного времени включён (только время и длительность в приложениях)."
            else ->
                "Сбор остановлен. Ранее сохранённую историю можно удалить кнопкой ниже."
        }
        if (enabled && appUsageOsGranted.value) {
            refreshAppUsage(forceSync = true)
        }
    }

    private fun openAppUsageSettings() {
        appUsageError.value = null
        if (!appUsageOsGranted.value && !appUsageConsentStore.isConsentEnabled()) {
            appUsageConsentStore.setConsentEnabled(true)
            refreshAppUsagePrivacyState()
            appUsageStatus.value = "После выдачи доступа вернитесь в приложение — статистика синхронизируется автоматически."
        }
        if (!AndroidAppUsageCollector.openUsageAccessSettings(this)) {
            appUsageError.value = "Не удалось открыть системный экран доступа к статистике использования."
        }
    }

    private fun eraseAllAppUsage() {
        if (appUsageBusy.value) return
        appUsageBusy.value = true
        appUsageError.value = null
        appUsageStatus.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().deleteAllAppUsage()) {
                    is BackendResult.Success -> {
                        appUsageConsentStore.markErasedAndDisable()
                        refreshAppUsagePrivacyState()
                        appUsagePackageFilter.value = null
                        appUsageCategoryFilter.value = null
                        appUsageSummary.value = null
                        appUsageStatus.value =
                            "Удалено записей на сервере: ${res.value.deletedRows}. Локальный сбор отключён."
                        reloadAppUsage(forceSync = false, reportError = false)
                    }
                    is BackendResult.Failure -> appUsageError.value = res.message
                }
            } finally {
                appUsageBusy.value = false
            }
        }
    }

    private fun selectAppUsageRange(option: AppUsageRangeOption) {
        if (appUsageRange.value == option && option != AppUsageRangeOption.CUSTOM) return
        appUsageRange.value = option
        if (option != AppUsageRangeOption.CUSTOM) {
            appUsageCustomStartIso.value = null
            appUsageCustomEndIso.value = null
        }
        refreshAppUsage(forceSync = false)
    }

    private fun selectAppUsageCustomRange(startIso: String, endIso: String) {
        appUsageRange.value = AppUsageRangeOption.CUSTOM
        appUsageCustomStartIso.value = startIso
        appUsageCustomEndIso.value = endIso
        refreshAppUsage(forceSync = false)
    }

    private fun selectAppUsagePackage(packageName: String?) {
        val clean = packageName?.trim()?.takeIf { it.isNotEmpty() }
        appUsagePackageFilter.value = if (appUsagePackageFilter.value == clean) null else clean
        refreshAppUsage(forceSync = false)
    }

    private fun selectAppUsageCategory(category: String?) {
        val clean = category?.trim()?.takeIf { it.isNotEmpty() }
        appUsageCategoryFilter.value = if (appUsageCategoryFilter.value == clean) null else clean
        refreshAppUsage(forceSync = false)
    }

    private fun refreshAppUsage(forceSync: Boolean = true) {
        if (appUsageBusy.value) return
        appUsageBusy.value = true
        appUsageError.value = null
        lifecycleScope.launch {
            try {
                reloadAppUsage(forceSync = forceSync, reportError = true)
            } finally {
                appUsageBusy.value = false
            }
        }
    }

    private suspend fun syncAppUsageBucketsIfEligible(nowMs: Long = System.currentTimeMillis()): String? {
        if (!appUsageConsentStore.isConsentEnabled()) return null
        if (!AndroidAppUsageCollector.hasUsageStatsPermission(applicationContext)) return null
        val floorMs = appUsageConsentStore.collectionFloorMs()
        val lastSyncMs = appUsageConsentStore.lastSyncedAtMs()
        val sinceMs = AppUsageSyncPolicy.computeSyncWindowStartMs(
            nowMs = nowMs,
            collectionFloorMs = floorMs,
            lastSyncedAtMs = lastSyncMs
        )
        val buckets = try {
            AndroidAppUsageCollector.collectHourlyBuckets(
                context = applicationContext,
                sinceMs = sinceMs,
                untilMs = nowMs
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val detail = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
            ClientDiagnosticsReporter.report("app_usage", "collect_failed", detail, level = "error")
            return "Не удалось прочитать статистику использования Android: $detail"
        }
        if (buckets.isNotEmpty()) {
            for (chunk in buckets.chunked(500)) {
                when (val syncRes = restClient().syncAppUsage(AppUsageSyncRequest(buckets = chunk))) {
                    is BackendResult.Success -> Unit
                    is BackendResult.Failure -> {
                        ClientDiagnosticsReporter.report("app_usage", "sync_failed", syncRes.message, level = "error")
                        return syncRes.message
                    }
                }
            }
        }
        if (AppUsageSyncPolicy.shouldAdvanceLastSynced(buckets.size, lastSyncMs)) {
            appUsageConsentStore.markSynced(nowMs)
        }
        return null
    }

    private suspend fun reloadAppUsage(forceSync: Boolean, reportError: Boolean) {
        refreshAppUsagePrivacyState()
        val range = appUsageRange.value.apiValue
        val startIso = appUsageCustomStartIso.value
        val endIso = appUsageCustomEndIso.value
        if (appUsageRange.value == AppUsageRangeOption.CUSTOM && (startIso.isNullOrBlank() || endIso.isNullOrBlank())) {
            return
        }
        var syncFailure: String? = null
        if (forceSync) {
            syncFailure = syncAppUsageBucketsIfEligible()
        }
        when (
            val res = restClient().getAppUsageSummary(
                range = range,
                startIso = startIso,
                endIso = endIso,
                packageName = appUsagePackageFilter.value,
                category = appUsageCategoryFilter.value
            )
        ) {
            is BackendResult.Success -> {
                appUsageSummary.value = res.value
                if (syncFailure != null && reportError) {
                    appUsageError.value = syncFailure
                }
            }
            is BackendResult.Failure -> {
                if (reportError) {
                    appUsageError.value = syncFailure ?: res.message
                }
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

    private suspend fun reloadFinanceOverview(reportError: Boolean = true): Boolean {
        return when (val res = restClient().fetchFinanceOverview(financeRange.value)) {
            is BackendResult.Success -> {
                financeOverview.value = res.value
                true
            }
            is BackendResult.Failure -> {
                if (reportError) message.value = res.message
                false
            }
        }
    }

    private fun refreshFinanceOverview() {
        if (financeBusy.value) return
        financeBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                reloadFinanceOverview(reportError = true)
            } finally {
                financeBusy.value = false
            }
        }
    }

    private fun selectFinanceRange(range: String) {
        if (financeRange.value == range) return
        financeRange.value = range
        refreshFinanceOverview()
    }

    private fun createFinanceTx(
        kind: String,
        category: String,
        title: String,
        amount: Double,
        currency: String,
        note: String
    ) {
        if (financeBusy.value) return
        financeBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                val req = FinanceTransactionCreateRequest(
                    kind = kind,
                    category = category,
                    title = title,
                    amount = amount,
                    currency = currency,
                    note = note.takeIf { it.isNotBlank() }
                )
                when (val res = restClient().createFinanceTransaction(req)) {
                    is BackendResult.Success -> {
                        message.value = if (kind == "credit") "Доход записан" else "Трата записана"
                        reloadFinanceOverview(reportError = false)
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                financeBusy.value = false
            }
        }
    }

    private fun updateFinanceTx(
        tx: FinanceTransactionItem,
        kind: String,
        category: String,
        title: String,
        amount: Double,
        currency: String,
        note: String
    ) {
        if (financeBusy.value) return
        financeBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                val req = FinanceTransactionUpdateRequest(
                    kind = kind,
                    category = category,
                    title = title,
                    amount = amount,
                    currency = currency,
                    note = note
                )
                when (val res = restClient().updateFinanceTransaction(tx.id, req)) {
                    is BackendResult.Success -> {
                        message.value = "Операция обновлена"
                        reloadFinanceOverview(reportError = false)
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                financeBusy.value = false
            }
        }
    }

    private fun deleteFinanceTx(tx: FinanceTransactionItem) {
        if (financeBusy.value) return
        financeBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                when (val res = restClient().deleteFinanceTransaction(tx.id)) {
                    is BackendResult.Success -> {
                        message.value = "Операция удалена"
                        reloadFinanceOverview(reportError = false)
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                financeBusy.value = false
            }
        }
    }

    private fun saveFinanceSettings(
        baseCurrency: String,
        monthlyLimit: Double?,
        clearLimit: Boolean,
        nightlyAdviceEnabled: Boolean
    ) {
        if (financeBusy.value) return
        financeBusy.value = true
        message.value = null
        lifecycleScope.launch {
            try {
                val req = FinanceSettingsUpdateRequest(
                    baseCurrency = baseCurrency,
                    monthlySpendingLimit = monthlyLimit,
                    clearMonthlyLimit = clearLimit,
                    nightlyAdviceEnabled = nightlyAdviceEnabled
                )
                when (val res = restClient().updateFinanceSettings(req)) {
                    is BackendResult.Success -> {
                        message.value = "Настройки кошелька сохранены"
                        reloadFinanceOverview(reportError = false)
                    }
                    is BackendResult.Failure -> message.value = res.message
                }
            } finally {
                financeBusy.value = false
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
        private const val KEY_SHOW_WALLET = "show_wallet"
        private const val KEY_FINANCE_RANGE = "finance_range"
        private const val KEY_SHOW_IDEAS = "show_ideas"
        private const val KEY_SHOW_ANALYTICS = "show_analytics"
        private const val KEY_SHOW_APP_USAGE = "show_app_usage"
        private const val APP_USAGE_AUTO_SYNC_INTERVAL_MS = 15 * 60_000L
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

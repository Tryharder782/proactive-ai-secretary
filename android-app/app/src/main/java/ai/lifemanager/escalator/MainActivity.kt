package ai.lifemanager.escalator

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.materials.SharedStudyMaterialDraft
import ai.lifemanager.escalator.materials.StudyMaterialsScreen
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TodayTasksResponse
import ai.lifemanager.escalator.onboarding.OnboardingSettings
import ai.lifemanager.escalator.onboarding.SetupCapability
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.onboarding.SetupScreen
import ai.lifemanager.escalator.tasks.TodayTasksScreen
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val settings by lazy { OnboardingSettings(this) }
    private val requestedPermissions by lazy { getSharedPreferences("setup_permissions", MODE_PRIVATE) }
    private val items = mutableStateOf<List<SetupItem>>(emptyList())
    private val busy = mutableStateOf(false)
    private val message = mutableStateOf<String?>(null)
    private val rationale = mutableStateOf<SetupCapability?>(null)
    private val serverStatus = mutableStateOf("Сервер ещё не проверен")

    private val showMaterials = mutableStateOf(false)
    private val showTodayTasks = mutableStateOf(false)
    private val todayTasks = mutableStateOf<TodayTasksResponse?>(null)
    private val activeDraftTaskId = mutableStateOf<String?>(null)
    private val activeDraftTaskTitle = mutableStateOf<String?>(null)
    private val activeDraftMarkdown = mutableStateOf<String?>(null)
    private val materialSubject = mutableStateOf("")
    private val materialTitle = mutableStateOf("")
    private val materialContent = mutableStateOf("")
    private val materials = mutableStateOf<List<StudyMaterialResponse>>(emptyList())

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        busy.value = false
        refresh()
        message.value = getString(if (granted) R.string.setup_permission_granted else R.string.setup_permission_denied)
    }
    private val settingsRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClientDiagnosticsReporter.installCrashHandler()
        refresh()
        if (savedInstanceState != null) {
            showMaterials.value = savedInstanceState.getBoolean(KEY_SHOW_MATERIALS, false)
            showTodayTasks.value = savedInstanceState.getBoolean(KEY_SHOW_TODAY_TASKS, false)
            materialSubject.value = savedInstanceState.getString(KEY_MATERIAL_SUBJECT).orEmpty()
            materialTitle.value = savedInstanceState.getString(KEY_MATERIAL_TITLE).orEmpty()
            materialContent.value = savedInstanceState.getString(KEY_MATERIAL_CONTENT).orEmpty()
            if (showMaterials.value) refreshMaterials()
            if (showTodayTasks.value) refreshTodayTasks()
        } else {
            consumeShareIntent(intent)
        }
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
                    busy = busy.value,
                    message = message.value,
                    activeDraftTaskTitle = activeDraftTaskTitle.value,
                    activeDraftMarkdown = activeDraftMarkdown.value,
                    onRefresh = ::refreshTodayTasks,
                    onOpenHomeworkDraft = ::openHomeworkDraft,
                    onMarkHomeworkReviewed = ::markHomeworkReviewed,
                    onCloseHomeworkDraft = ::closeHomeworkDraft,
                    onBack = {
                        message.value = null
                        closeHomeworkDraft()
                        showTodayTasks.value = false
                    }
                )
            } else {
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
                    onOpenMaterials = {
                        message.value = null
                        showTodayTasks.value = false
                        showMaterials.value = true
                        refreshMaterials()
                    },
                    onOpenTodayTasks = {
                        message.value = null
                        showMaterials.value = false
                        showTodayTasks.value = true
                        refreshTodayTasks()
                    },
                    buildDescription = "APK ${BuildConfig.VERSION_NAME} / ${BuildConfig.BUILD_TYPE}\n" +
                        "${BuildConfig.SOURCE_REVISION}" +
                        (if (BuildConfig.SOURCE_DIRTY) " (с локальными изменениями)" else "") +
                        "\n${AppConfig.backendBaseUrl}\n${serverStatus.value}",
                    onCheckServer = ::checkServer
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
        outState.putBoolean(KEY_SHOW_MATERIALS, showMaterials.value)
        outState.putBoolean(KEY_SHOW_TODAY_TASKS, showTodayTasks.value)
        outState.putString(KEY_MATERIAL_SUBJECT, materialSubject.value)
        outState.putString(KEY_MATERIAL_TITLE, materialTitle.value)
        outState.putString(KEY_MATERIAL_CONTENT, materialContent.value)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        lifecycleScope.launch {
            try {
                EscalationAlarmScheduler.restore(applicationContext)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message.value = getString(R.string.setup_alarm_recovery_failed)
            }
        }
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
                    is BackendResult.Success -> todayTasks.value = res.value
                    is BackendResult.Failure -> message.value = res.message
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
                        todayTasks.value = todayTasks.value?.let { current ->
                            current.copy(tasks = current.tasks.filterNot { it.id == taskId })
                        }
                        closeHomeworkDraft()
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
        private const val KEY_SHOW_MATERIALS = "show_materials"
        private const val KEY_SHOW_TODAY_TASKS = "show_today_tasks"
        private const val KEY_MATERIAL_SUBJECT = "material_subject"
        private const val KEY_MATERIAL_TITLE = "material_title"
        private const val KEY_MATERIAL_CONTENT = "material_content"

        @Volatile
        var restClientFactory: (() -> BackendOrchestratorRestClient)? = null
    }
}

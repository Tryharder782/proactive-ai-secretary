package ai.lifemanager.escalator.study

import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.dto.TriggerSource
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.*

class StudySprintViewModel(context: Context, restored: StudySprintState) : ViewModel() {
    private val appContext = context.applicationContext
    private var client = StudyClientProvider.createClient()
    private var workJob = SupervisorJob()
    private var work = CoroutineScope(workJob + Dispatchers.Main.immediate)
    val sprint = StudySprintController(
        { request -> client.sendStudyTurn(request) },
        SystemClock::elapsedRealtime,
        System::currentTimeMillis,
        { Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1) },
        restored,
        { taskId -> client.fetchStudySession(taskId) }
    )
    private var initialRestoredPending = sprint.restoredFromSavedState

    fun consumeInitialRestoreNeeded(): Boolean {
        val needed = initialRestoredPending
        initialRestoredPending = false
        return needed
    }

    fun start(taskId: String, mode: String, minutes: Int, expectedGeneration: String? = null) {
        work.launch {
            sprint.start(taskId) {
                when (val result = AndroidVoiceTurnClient.send(
                    appContext,
                    client,
                    "Начинаем подготовку по задаче $taskId, режим $mode на $minutes минут.",
                    TriggerSource.ALARM_NEGOTIATION,
                    expectedTaskId = taskId,
                    expectedGeneration = expectedGeneration
                )) {
                    is BackendResult.Failure -> result
                    is BackendResult.Success -> result.value.subagentSession?.let { BackendResult.Success(it, result.warning) }
                        ?: BackendResult.Failure(BackendResult.Kind.INVALID_RESPONSE,
                            "Сервер не подтвердил учебную сессию. Блокировка остаётся.")
                }
            }
        }
    }

    fun recover(taskId: String? = null, silentIfAbsent: Boolean = false) {
        work.launch { sprint.recover(taskId, silentIfAbsent) }
    }

    suspend fun recoverAndAwait(taskId: String? = null, silentIfAbsent: Boolean = true): Boolean =
        sprint.recover(taskId, silentIfAbsent)

    fun reset(newState: StudySprintState = StudySprintState()) {
        workJob.cancel()
        workJob = SupervisorJob()
        work = CoroutineScope(workJob + Dispatchers.Main.immediate)
        client = StudyClientProvider.createClient()
        initialRestoredPending = newState.session != null || newState.busy
        sprint.reset(newState)
    }

    fun submit(finish: Boolean = false) { work.launch { sprint.submit(finish) } }
    override fun onCleared() { workJob.cancel() }
}

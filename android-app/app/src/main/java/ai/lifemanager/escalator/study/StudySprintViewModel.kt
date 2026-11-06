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
    private val client = StudyClientProvider.createClient()
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val sprint = StudySprintController(client::sendStudyTurn, SystemClock::elapsedRealtime, System::currentTimeMillis,
        { Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1) }, restored)

    fun start(taskId: String, mode: String, minutes: Int) {
        work.launch {
            sprint.start(taskId) {
                when (val result = AndroidVoiceTurnClient.send(appContext, client,
                    "Начинаем подготовку по задаче $taskId, режим $mode на $minutes минут.", TriggerSource.ALARM_NEGOTIATION)) {
                    is BackendResult.Failure -> result
                    is BackendResult.Success -> result.value.subagentSession?.let { BackendResult.Success(it, result.warning) }
                        ?: BackendResult.Failure(BackendResult.Kind.INVALID_RESPONSE,
                            "Сервер не подтвердил учебную сессию. Блокировка остаётся.")
                }
            }
        }
    }

    fun submit(finish: Boolean = false) { work.launch { sprint.submit(finish) } }
    override fun onCleared() { work.cancel() }
}

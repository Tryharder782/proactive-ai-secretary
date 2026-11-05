package ai.lifemanager.escalator.mcp

import ai.lifemanager.escalator.BuildConfig
import ai.lifemanager.escalator.voice.BackendOrchestratorRestClient
import androidx.appfunctions.AppFunctionContext
import androidx.appfunctions.service.AppFunction

// =============================================================================
// 3. PATH B: ANDROID 17 NATIVE MCP & APPFUNCTIONS INTEGRATION
//    Exposes on-device MCP tools to the Android 17 OS System Agent
// =============================================================================

class ProactiveMcpAppFunctionService {

    private val backendRestClient = BackendOrchestratorRestClient(
        baseUrl = "https://api.lifemanager.ai",
        deviceToken = BuildConfig.DEVICE_API_TOKEN
    )

    /** Schedules a smart task or exam sprint with Pareto 20/80 filtering and Escalation Engine. */
    @AppFunction(isEnabled = true)
    suspend fun schedule_smart_task(
        appFunctionContext: AppFunctionContext,
        title: String,
        category: String,
        scheduledAtIso: String,
        durationMin: Int = 45
    ): String {
        val voicePrompt = "Поставь задачу '$title' (категория $category) на $scheduledAtIso длительностью $durationMin мин."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Задача поставлена.")
    }

    /** Reschedules an active task via freeform excuse, raising escalation level and locking in a fallback action. */
    @AppFunction(isEnabled = true)
    suspend fun reschedule_freeform(
        appFunctionContext: AppFunctionContext,
        freeformVoiceExcuse: String
    ): String {
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = freeformVoiceExcuse,
            triggerSource = "alarm_negotiation"
        )
        return response.optString("spoken_reply", "Перенос зафиксирован под жесткий контроль.")
    }

    /** Delegates routine homework to the background AI worker so the user only spends 5 minutes reviewing. */
    @AppFunction(isEnabled = true)
    suspend fun delegate_homework(
        appFunctionContext: AppFunctionContext,
        subject: String,
        assignmentDetails: String,
        readyByIso: String
    ): String {
        val voicePrompt = "Сделай в фоне домашку по предмету '$subject': $assignmentDetails. К $readyByIso должен быть черновик."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Фоновый воркер запущен.")
    }

    /** Spawns an isolated zero-context study subagent for live exam preparation. */
    @AppFunction(isEnabled = true)
    suspend fun start_exam_prep(
        appFunctionContext: AppFunctionContext,
        taskId: String,
        topic: String,
        timeLimitMin: Int = 45
    ): String {
        val voicePrompt = "Запускай спринт подготовки к экзамену по теме '$topic' (task_id=$taskId) на $timeLimitMin минут."
        val response = backendRestClient.sendVoiceTurn(
            context = appFunctionContext.context,
            transcript = voicePrompt,
            triggerSource = "power_button"
        )
        return response.optString("spoken_reply", "Субагент gemini-4-argon инициализирован.")
    }
}

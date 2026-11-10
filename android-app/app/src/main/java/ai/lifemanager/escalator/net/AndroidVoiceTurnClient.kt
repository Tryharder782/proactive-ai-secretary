package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import android.content.Context
import kotlinx.coroutines.CancellationException

/** Applies local alarm effects only for server-confirmed responses, fenced to pre-request generations. */
object AndroidVoiceTurnClient {
    suspend fun send(
        context: Context,
        client: BackendOrchestratorRestClient,
        transcript: String,
        triggerSource: TriggerSource,
        previousInteractionId: String? = null,
        expectedTaskId: String? = null,
        expectedGeneration: String? = null
    ): BackendResult<VoiceTurnResponse> {
        val snapshot = try {
            EscalationAlarmScheduler.snapshotGenerations(context)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, "Не удалось прочитать сохранённые напоминания. Откройте приложение и повторите попытку.")
        }
        val result = client.sendVoiceTurn(transcript, triggerSource, previousInteractionId) { directive ->
            require(expectedTaskId == null || directive.taskId == expectedTaskId)
            EscalationAlarmScheduler.scheduleFromDirective(context, directive)
        }
        if (result is BackendResult.Success) {
            val session = result.value.subagentSession
            val taskMatches = session != null && (expectedTaskId == null || session.taskId == expectedTaskId)
            val generation = if (!taskMatches) {
                null
            } else if (expectedGeneration != null) {
                expectedGeneration
            } else {
                session?.taskId?.let { snapshot[it] }
            }
            if (session != null && generation != null) {
                try {
                    EscalationAlarmScheduler.cancel(context, session.taskId, generation)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    val message = listOfNotNull(result.warning?.message,
                        "Спринт подтверждён сервером, но старое напоминание не удалось отменить.").joinToString("\n")
                    return result.copy(warning = BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, message))
                }
            }
        }
        if (result is BackendResult.Success) {
            val timers = result.value.alarmDirectives.ifEmpty { listOfNotNull(result.value.alarmDirective) }
                .filter { it.timerSeconds != null }.distinctBy { it.taskId }
            if (timers.isEmpty()) return result
            val text = if (result.warning == null && timers.size == 1) "Таймер сохранён на этом телефоне: ${timers.single().timerSeconds} с."
                else if (result.warning == null) "На этом телефоне сохранено таймеров: ${timers.size}."
                else "Таймер записан на сервере, но запуск на телефоне не подтверждён."
            return result.copy(value = result.value.copy(spokenReply = text, ttsAudioBase64 = null))
        }
        return result
    }
}

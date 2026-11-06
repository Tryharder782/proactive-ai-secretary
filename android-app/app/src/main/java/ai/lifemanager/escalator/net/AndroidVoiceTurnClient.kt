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
        previousInteractionId: String? = null
    ): BackendResult<VoiceTurnResponse> {
        val snapshot = try {
            EscalationAlarmScheduler.snapshotGenerations(context)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, "Не удалось прочитать сохранённые напоминания. Откройте приложение и повторите попытку.")
        }
        val result = client.sendVoiceTurn(transcript, triggerSource, previousInteractionId) {
            EscalationAlarmScheduler.scheduleFromDirective(context, it)
        }
        if (result is BackendResult.Success) {
            val session = result.value.subagentSession
            val generation = session?.taskId?.let { snapshot[it] }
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
        return result
    }
}

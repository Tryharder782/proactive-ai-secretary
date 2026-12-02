package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.TurnAttachmentRequest
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Applies local alarm effects only for server-confirmed responses, fenced to pre-request generations. */
object AndroidVoiceTurnClient {
    suspend fun send(
        context: Context,
        client: BackendOrchestratorRestClient,
        transcript: String,
        triggerSource: TriggerSource,
        previousInteractionId: String? = null,
        expectedTaskId: String? = null,
        expectedGeneration: String? = null,
        imageBase64: String? = null,
        imageMimeType: String? = null,
        attachments: List<TurnAttachmentRequest>? = null,
        synthesizeReplyAudio: Boolean? = null
    ): BackendResult<VoiceTurnResponse> {
        val snapshot = try {
            EscalationAlarmScheduler.snapshotGenerations(context)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, "Не удалось прочитать сохранённые напоминания. Откройте приложение и повторите попытку.")
        }
        val result = client.sendVoiceTurn(
            transcript = transcript,
            triggerSource = triggerSource,
            previousInteractionId = previousInteractionId,
            imageBase64 = imageBase64,
            imageMimeType = imageMimeType,
            attachments = attachments,
            synthesizeReplyAudio = synthesizeReplyAudio
        ) { directive ->
            require(expectedTaskId == null || directive.taskId == expectedTaskId)
            EscalationAlarmScheduler.scheduleFromDirective(context, directive)
        }
        var cancellationMessage: String? = null
        var cancellationWarning: BackendResult.Failure? = null
        if (result is BackendResult.Success && result.value.timerCancellations.isNotEmpty()) {
            var failed = result.warning != null
            for (cancellation in result.value.timerCancellations.distinctBy { it.taskId }) {
                try {
                    require(cancellation.taskId != expectedTaskId)
                    check(EscalationAlarmScheduler.applyTimerCancellation(context, cancellation.taskId))
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { failed = true }
            }
            cancellationMessage = if (failed) "Сервер обработал отмену, но остановка всех сигналов на этом телефоне не подтверждена."
                else "Таймеры из запроса остановлены на сервере и на этом телефоне."
            if (failed) cancellationWarning = BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, cancellationMessage)
        }
        if (result is BackendResult.Success) {
            for (entry in result.value.executedActions) {
                val toolName = (entry["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (toolName in setOf("complete_task", "cancel_task")) {
                    val payloadObj = entry["result"] as? JsonObject
                    val closedTaskId = (payloadObj?.get("task_id") as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                    if (closedTaskId != null && closedTaskId != expectedTaskId) {
                        try { EscalationAlarmScheduler.cancelForTask(context, closedTaskId) }
                        catch (error: CancellationException) { throw error }
                        catch (_: Exception) { }
                    }
                }
            }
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
            if (cancellationMessage != null) {
                val text = cancellationMessage + if (timers.isNotEmpty()) " Новых таймеров в запросе: ${timers.size}." else ""
                return result.copy(value = result.value.copy(spokenReply = text, ttsAudioBase64 = null), warning = cancellationWarning)
            }
            if (timers.isEmpty()) return result
            val text = if (result.warning == null && timers.size == 1) "Таймер сохранён на этом телефоне: ${timers.single().timerSeconds} с."
                else if (result.warning == null) "На этом телефоне сохранено таймеров: ${timers.size}."
                else "Таймер записан на сервере, но запуск на телефоне не подтверждён."
            return result.copy(value = result.value.copy(spokenReply = text, ttsAudioBase64 = null))
        }
        return result
    }
}

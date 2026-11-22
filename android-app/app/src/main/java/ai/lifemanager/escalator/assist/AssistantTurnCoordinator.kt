package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object AssistantTurnCoordinator {
    suspend fun submit(
        context: Context,
        restClient: BackendOrchestratorRestClient,
        text: String,
        image: AttachedImagePayload?,
        triggerSource: TriggerSource,
        previousInteractionId: String?,
        entrySource: String
    ): AssistantTurnOutcome {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && image == null) {
            return AssistantTurnOutcome.Failed("Введите вопрос или прикрепите изображение.")
        }
        val startedMs = System.currentTimeMillis()
        ClientDiagnosticsReporter.report(
            source = entrySource,
            code = "assistant_submit_started",
            message = "Submitted assistant text/screenshot turn",
            details = buildJsonObject {
                put("trigger_source", triggerSource.name.lowercase())
                put("text_len", trimmed.length)
                put("has_image", image != null)
                put("image_bytes", image?.byteCount ?: 0)
                put("has_session_id", previousInteractionId != null)
            }.toString(),
            level = "info"
        )
        return try {
            if (previousInteractionId == null) {
                when (val qRes = restClient.answerQuestion(trimmed, image?.base64, image?.mimeType)) {
                    is BackendResult.Failure -> {
                        reportFailure(entrySource, "question_failed", qRes.kind.name, startedMs)
                        AssistantTurnOutcome.Failed(qRes.message)
                    }
                    is BackendResult.Success -> {
                        if (qRes.value.route == "answer") {
                            reportSuccess(entrySource, "answer", startedMs, image != null, 0, false)
                            AssistantTurnOutcome.Answer(reply = qRes.value.answer)
                        } else {
                            submitOrchestratorTurn(
                                context = context,
                                restClient = restClient,
                                transcript = trimmed,
                                image = image,
                                triggerSource = triggerSource,
                                previousInteractionId = null,
                                entrySource = entrySource,
                                startedMs = startedMs
                            )
                        }
                    }
                }
            } else {
                submitOrchestratorTurn(
                    context = context,
                    restClient = restClient,
                    transcript = trimmed,
                    image = image,
                    triggerSource = triggerSource,
                    previousInteractionId = previousInteractionId,
                    entrySource = entrySource,
                    startedMs = startedMs
                )
            }
        } catch (cancelled: CancellationException) {
            ClientDiagnosticsReporter.report(
                source = entrySource,
                code = "assistant_submit_cancelled",
                message = "In-flight assistant request cancelled by user or lifecycle",
                details = buildJsonObject {
                    put("elapsed_ms", System.currentTimeMillis() - startedMs)
                    put("has_image", image != null)
                }.toString(),
                level = "info"
            )
            throw cancelled
        }
    }

    private suspend fun submitOrchestratorTurn(
        context: Context,
        restClient: BackendOrchestratorRestClient,
        transcript: String,
        image: AttachedImagePayload?,
        triggerSource: TriggerSource,
        previousInteractionId: String?,
        entrySource: String,
        startedMs: Long
    ): AssistantTurnOutcome {
        return when (
            val turn = AndroidVoiceTurnClient.send(
                context = context,
                client = restClient,
                transcript = transcript,
                triggerSource = triggerSource,
                previousInteractionId = previousInteractionId,
                imageBase64 = image?.base64,
                imageMimeType = image?.mimeType,
                synthesizeReplyAudio = false
            )
        ) {
            is BackendResult.Failure -> {
                reportFailure(entrySource, "orchestrator_failed", turn.kind.name, startedMs)
                AssistantTurnOutcome.Failed(turn.message)
            }
            is BackendResult.Success -> {
                val badge = formatToolBadge(turn.value, turn.warning)
                val alarmCount = turn.value.alarmDirectives.size.coerceAtLeast(if (turn.value.alarmDirective != null) 1 else 0)
                reportSuccess(
                    entrySource = entrySource,
                    route = "orchestrator",
                    startedMs = startedMs,
                    hasImage = image != null,
                    alarmCount = alarmCount,
                    hasWarning = turn.warning != null
                )
                AssistantTurnOutcome.Answer(
                    reply = turn.value.spokenReply,
                    interactionId = turn.value.interactionId,
                    toolBadge = badge,
                    studyTaskId = turn.value.subagentSession?.taskId,
                    warningMessage = turn.warning?.message
                )
            }
        }
    }

    private fun formatToolBadge(response: VoiceTurnResponse, warning: BackendResult.Failure?): String? {
        if (warning != null) return warning.message
        if (response.timerCancellations.isNotEmpty()) {
            return "Таймеров остановлено: ${response.timerCancellations.size}"
        }
        val timers = response.alarmDirectives.ifEmpty { listOfNotNull(response.alarmDirective) }
            .filter { it.timerSeconds != null }
        if (timers.isNotEmpty()) {
            return if (timers.size == 1) "Таймер сохранён на телефоне" else "Сохранено таймеров: ${timers.size}"
        }
        val toolNames = response.executedActions.mapNotNull { entry ->
            (entry["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        }.toSet()
        if ("reschedule_task" in toolNames && (response.alarmDirective != null || response.alarmDirectives.isNotEmpty())) {
            return "Задача перенесена и будильник обновлён"
        }
        if (response.alarmDirective != null || response.alarmDirectives.isNotEmpty()) {
            return "Напоминание / будильник сохранён на телефоне"
        }
        if (response.subagentSession != null) {
            return "Подготовлен учебный спринт"
        }
        if (response.executedActions.isNotEmpty()) {
            return "Действие подтверждено сервером"
        }
        return null
    }

    private fun reportSuccess(
        entrySource: String,
        route: String,
        startedMs: Long,
        hasImage: Boolean,
        alarmCount: Int,
        hasWarning: Boolean
    ) {
        ClientDiagnosticsReporter.report(
            source = entrySource,
            code = "assistant_submit_succeeded",
            message = "Assistant request completed",
            details = buildJsonObject {
                put("route", route)
                put("elapsed_ms", System.currentTimeMillis() - startedMs)
                put("has_image", hasImage)
                put("alarm_count", alarmCount)
                put("has_warning", hasWarning)
            }.toString(),
            level = "info"
        )
    }

    private fun reportFailure(entrySource: String, code: String, errorKind: String, startedMs: Long) {
        ClientDiagnosticsReporter.report(
            source = entrySource,
            code = code,
            message = "Assistant request failed ($errorKind)",
            details = buildJsonObject {
                put("error_kind", errorKind)
                put("elapsed_ms", System.currentTimeMillis() - startedMs)
            }.toString(),
            level = "warning"
        )
    }
}

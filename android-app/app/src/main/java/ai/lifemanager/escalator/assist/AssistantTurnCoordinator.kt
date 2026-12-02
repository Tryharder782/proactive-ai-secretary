package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object AssistantTurnCoordinator {
    suspend fun submit(
        context: Context,
        restClient: BackendOrchestratorRestClient,
        text: String,
        attachments: List<ComposerAttachment> = emptyList(),
        triggerSource: TriggerSource,
        previousInteractionId: String?,
        entrySource: String
    ): AssistantTurnOutcome {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) {
            return AssistantTurnOutcome.Failed("Введите вопрос или прикрепите вложение.")
        }
        val startedMs = System.currentTimeMillis()
        val hasImage = attachments.any { it.isImage() }
        val totalBytes = attachments.sumOf { it.byteCount }
        ClientDiagnosticsReporter.report(
            source = entrySource,
            code = "assistant_submit_started",
            message = "Submitted assistant multimodal turn",
            details = buildJsonObject {
                put("trigger_source", triggerSource.name.lowercase())
                put("text_len", trimmed.length)
                put("has_image", hasImage)
                put("attachment_count", attachments.size)
                put("attachment_bytes", totalBytes)
                put("has_session_id", previousInteractionId != null)
            }.toString(),
            level = "info"
        )
        return try {
            submitOrchestratorTurn(
                context = context,
                restClient = restClient,
                transcript = trimmed,
                attachments = attachments,
                triggerSource = triggerSource,
                previousInteractionId = previousInteractionId,
                entrySource = entrySource,
                startedMs = startedMs
            )
        } catch (cancelled: CancellationException) {
            ClientDiagnosticsReporter.report(
                source = entrySource,
                code = "assistant_submit_cancelled",
                message = "In-flight assistant request cancelled by user or lifecycle",
                details = buildJsonObject {
                    put("elapsed_ms", System.currentTimeMillis() - startedMs)
                    put("has_image", hasImage)
                    put("attachment_count", attachments.size)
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
        attachments: List<ComposerAttachment>,
        triggerSource: TriggerSource,
        previousInteractionId: String?,
        entrySource: String,
        startedMs: Long
    ): AssistantTurnOutcome {
        val dtos = attachments.map { it.toRequestDto() }.takeIf { it.isNotEmpty() }
        val hasImage = attachments.any { it.isImage() }
        val firstAttempt = AndroidVoiceTurnClient.send(
            context = context,
            client = restClient,
            transcript = transcript,
            triggerSource = triggerSource,
            previousInteractionId = previousInteractionId,
            attachments = dtos,
            synthesizeReplyAudio = false
        )
        val turn = if (
            previousInteractionId != null &&
            firstAttempt is BackendResult.Failure &&
            firstAttempt.kind == BackendResult.Kind.HTTP &&
            firstAttempt.httpStatus == 403
        ) {
            ClientDiagnosticsReporter.report(
                source = entrySource,
                code = "session_expired_retry",
                message = "Expired interaction_id returned HTTP 403; retrying in a fresh session",
                level = "info"
            )
            AndroidVoiceTurnClient.send(
                context = context,
                client = restClient,
                transcript = transcript,
                triggerSource = triggerSource,
                previousInteractionId = null,
                attachments = dtos,
                synthesizeReplyAudio = false
            )
        } else {
            firstAttempt
        }
        return when (turn) {
            is BackendResult.Failure -> {
                reportFailure(entrySource, "orchestrator_failed", turn.kind.name, startedMs)
                AssistantTurnOutcome.Failed(
                    message = turn.message,
                    clearSession = turn.kind == BackendResult.Kind.HTTP && turn.httpStatus == 403
                )
            }
            is BackendResult.Success -> {
                val badge = formatToolBadge(turn.value, turn.warning)
                val alarmCount = turn.value.alarmDirectives.size.coerceAtLeast(if (turn.value.alarmDirective != null) 1 else 0)
                reportSuccess(
                    entrySource = entrySource,
                    route = "orchestrator",
                    startedMs = startedMs,
                    hasImage = hasImage,
                    attachmentCount = attachments.size,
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
        val ideaSaved = response.executedActions.any { entry ->
            val toolName = (entry["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val status = ((entry["result"] as? JsonObject)?.get("status") as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
            toolName == "save_idea" || (toolName == "manage_ideas" && status == "idea_saved")
        }
        if (ideaSaved && toolNames.size == 1) {
            return "Идея сохранена"
        }
        val financeStatus = response.executedActions.firstNotNullOfOrNull { entry ->
            val toolName = (entry["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (toolName == "manage_finance") {
                ((entry["result"] as? JsonObject)?.get("status") as? JsonPrimitive)?.takeIf { it.isString }?.content
            } else null
        }
        if (financeStatus != null && toolNames.size == 1) {
            return when (financeStatus) {
                "finance_logged" -> "Записано в бюджет"
                "finance_updated" -> "Запись бюджета обновлена"
                "finance_deleted" -> "Удалено из бюджета"
                "finance_settings_updated" -> "Настройки бюджета обновлены"
                else -> "Сводка бюджета готова"
            }
        }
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
        attachmentCount: Int,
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
                put("attachment_count", attachmentCount)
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

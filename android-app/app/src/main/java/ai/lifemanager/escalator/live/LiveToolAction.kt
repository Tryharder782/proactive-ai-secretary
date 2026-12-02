package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.ActiveSubagentSession
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TimerCancellation
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime

sealed interface LiveToolAction {
    data class TaskCreated(
        val taskId: String,
        val title: String,
        val directive: AndroidAlarmDirective?,
        val timerSeconds: Int? = null,
        val generation: String? = null,
        val clockStatus: ClockTimerRequestStatus = ClockTimerRequestStatus.NOT_REQUESTED
    ) : LiveToolAction
    data class TaskCompleted(val taskId: String, val title: String, val nextOccurrenceId: String? = null) : LiveToolAction
    data class TaskCancelled(val taskId: String, val title: String) : LiveToolAction
    data class TaskUpdated(
        val taskId: String,
        val title: String,
        val directive: AndroidAlarmDirective? = null,
        val generation: String? = null
    ) : LiveToolAction
    data class Rescheduled(val confirmation: RescheduleConfirmation) : LiveToolAction
    data class TaskShifted(val confirmation: RescheduleConfirmation) : LiveToolAction
    data class AlarmSynced(val directive: AndroidAlarmDirective, val generation: String? = null) : LiveToolAction
    data class TimerCancelled(val cancellation: TimerCancellation) : LiveToolAction
    data class StudyStarted(val session: ActiveSubagentSession) : LiveToolAction
    data class IdeaSaved(val ideaId: String, val title: String) : LiveToolAction
    data class FinanceUpdated(val summary: String) : LiveToolAction
    data class QuestionAnswered(val answer: String, val hasImage: Boolean = false) : LiveToolAction
    data object ReadOnlyCancelled : LiveToolAction
    data class Other(val name: String) : LiveToolAction
    data class Rejected(val message: String) : LiveToolAction

    companion object {
        fun fromCancellation(event: LiveEvent.ToolCancelled): LiveToolAction =
            if (event.calls.isNotEmpty() && event.calls.all { it.callId in event.readonlyAbortedIds || it.readonlyAborted || it.name == "answer_question" }) {
                ReadOnlyCancelled
            } else {
                Rejected("Запрошена отмена команды. Уже выполненные действия не отменяются; ожидаю результат сервера.")
            }
        fun parse(event: LiveEvent.ToolResult, lockedTaskId: String?): LiveToolAction {
            if (!event.ok) return Rejected("Команда не выполнена сервером. Попробуйте ещё раз.")
            return try {
                when (event.name) {
                    "cancel_timer" -> {
                        strings(event.result, "status", "task_id", "end_reason")
                        require(event.result["status"]?.jsonPrimitive?.content == "server_stopped")
                        val cancellation = BackendJson.format.decodeFromJsonElement<TimerCancellation>(event.result.getValue("timer_cancellation"))
                        require(cancellation.taskId == event.result["task_id"]?.jsonPrimitive?.content)
                        require(cancellation.endReason == event.result["end_reason"]?.jsonPrimitive?.content)
                        require(cancellation.taskId != lockedTaskId)
                        TimerCancelled(cancellation)
                    }
                    "create_task" -> {
                        strings(event.result, "status", "task_id")
                        require(event.result["status"]?.jsonPrimitive?.content == "created")
                        val taskId = event.result.getValue("task_id").jsonPrimitive.content
                        require(taskId.isNotBlank())
                        val delegated = event.result["delegated"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                        val title = (event.result["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: "Задача"
                        val scheduledAt = (event.result["scheduled_at"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val levelRaw = (event.result["escalation_level"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "soft_push"
                        val category = (event.result["category"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val timerSeconds = (event.result["timer_seconds"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()?.takeIf { it > 0 }
                        val suppliedDirective = event.result["alarm_directive"]?.let {
                            BackendJson.format.decodeFromJsonElement<AndroidAlarmDirective>(it)
                        }
                        require(suppliedDirective == null || (!delegated && suppliedDirective.taskId == taskId))
                        val kind = event.result["kind"]?.jsonPrimitive?.content
                        require(kind == null || kind in setOf("task", "timer"))
                        if (kind == "timer") {
                            require(timerSeconds != null && suppliedDirective?.timerSeconds == timerSeconds)
                        } else require(suppliedDirective?.timerSeconds == null)
                        val directive = suppliedDirective?.let {
                            if (it.category != null || category == null) it else it.copy(category = category)
                        } ?: if (!delegated && scheduledAt != null) {
                            val triggerAtEpochMs = OffsetDateTime.parse(scheduledAt).toInstant().toEpochMilli()
                            require(triggerAtEpochMs > 0)
                            val level = BackendJson.format.decodeFromString<EscalationLevel>("\"$levelRaw\"")
                            AndroidAlarmDirective(
                                taskId = taskId,
                                triggerAtEpochMs = triggerAtEpochMs,
                                escalationLevel = level,
                                ttsKickScript = "Время пришло: $title",
                                autoOpenLiveMic = true,
                                category = category
                            )
                        } else null
                        TaskCreated(taskId = taskId, title = title, directive = directive, timerSeconds = timerSeconds)
                    }
                    "complete_task" -> {
                        strings(event.result, "status", "task_id")
                        require(event.result["status"]?.jsonPrimitive?.content == "completed")
                        val taskId = event.result.getValue("task_id").jsonPrimitive.content
                        require(taskId.isNotBlank())
                        val title = (event.result["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: "Задача"
                        val nextId = (event.result["next_occurrence_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        TaskCompleted(taskId = taskId, title = title, nextOccurrenceId = nextId)
                    }
                    "cancel_task" -> {
                        strings(event.result, "status", "task_id")
                        require(event.result["status"]?.jsonPrimitive?.content == "cancelled")
                        val taskId = event.result.getValue("task_id").jsonPrimitive.content
                        require(taskId.isNotBlank())
                        val title = (event.result["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: "Задача"
                        TaskCancelled(taskId = taskId, title = title)
                    }
                    "update_task" -> {
                        strings(event.result, "task_id")
                        val taskId = event.result.getValue("task_id").jsonPrimitive.content
                        require(taskId.isNotBlank())
                        val title = (event.result["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: "Задача"
                        val suppliedDirective = event.result["alarm_directive"]?.let {
                            BackendJson.format.decodeFromJsonElement<AndroidAlarmDirective>(it)
                        }
                        require(suppliedDirective == null || suppliedDirective.taskId == taskId)
                        val category = (event.result["category"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val directive = suppliedDirective?.let {
                            if (it.category != null || category == null) it else it.copy(category = category)
                        }
                        TaskUpdated(taskId = taskId, title = title, directive = directive)
                    }
                    "reschedule_task" -> {
                        strings(event.result, "status", "task_id", "new_scheduled_at", "next_escalation_level")
                        optionalStringOrNull(event.result, "fallback_action")
                        require((event.result["snooze_count"] as? JsonPrimitive)?.isString == false)
                        val confirmation = BackendJson.format.decodeFromJsonElement<RescheduleConfirmation>(event.result)
                        require(lockedTaskId == null || confirmation.taskId == lockedTaskId)
                        if (confirmation.isShift) {
                            require(lockedTaskId == null)
                            TaskShifted(confirmation)
                        } else {
                            require(!confirmation.fallbackAction.isNullOrBlank())
                            Rescheduled(confirmation)
                        }
                    }
                    "sync_android_alarm_state" -> {
                        strings(event.result, "status")
                        require(event.result["status"]?.jsonPrimitive?.content == "alarm_synced_to_device")
                        val directive = BackendJson.format.decodeFromJsonElement<AndroidAlarmDirective>(event.result.getValue("alarm_directive"))
                        require(lockedTaskId == null || directive.taskId == lockedTaskId)
                        require(event.result["trigger_at_epoch_ms"]?.jsonPrimitive?.content?.toLong() == directive.triggerAtEpochMs)
                        AlarmSynced(directive) // Sync has no fallback_action in the backend contract and cannot unlock.
                    }
                    "spawn_study_subagent" -> {
                        strings(event.result, "status", "subagent_interaction_id", "opening_question")
                        require(event.result["status"]?.jsonPrimitive?.content == "subagent_spawned")
                        val nested = event.result.getValue("subagent_session") as JsonObject
                        strings(nested, "task_id", "subagent_interaction_id", "model", "opening_question")
                        val session = BackendJson.format.decodeFromJsonElement<ActiveSubagentSession>(nested)
                        require(lockedTaskId == null || session.taskId == lockedTaskId)
                        require(event.result["subagent_interaction_id"]?.jsonPrimitive?.content == session.subagentInteractionId)
                        require(event.result["opening_question"]?.jsonPrimitive?.content == session.openingQuestion)
                        StudyStarted(session)
                    }
                    "answer_question" -> {
                        val answer = (event.result["answer"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                        if (!answer.isNullOrEmpty()) {
                            val hasImage = (event.result["has_image"] as? JsonPrimitive)?.booleanOrNull == true
                            QuestionAnswered(answer, hasImage = hasImage)
                        } else {
                            Other(event.name)
                        }
                    }
                    "save_idea", "manage_ideas" -> {
                        val status = (event.result["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        if (event.name == "manage_ideas" && status != "idea_saved") {
                            Other(event.name)
                        } else {
                            strings(event.result, "status", "idea_id", "title")
                            require(status == "idea_saved")
                            val ideaId = event.result.getValue("idea_id").jsonPrimitive.content
                            val title = event.result.getValue("title").jsonPrimitive.content
                            require(ideaId.isNotBlank() && title.isNotBlank())
                            IdeaSaved(ideaId = ideaId, title = title)
                        }
                    }
                    "manage_finance" -> {
                        val status = (event.result["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        val title = (event.result["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        when (status) {
                            "finance_logged" -> FinanceUpdated(
                                if (!title.isNullOrBlank()) "Записано в бюджет: $title" else "Записано в бюджет"
                            )
                            "finance_updated" -> FinanceUpdated(
                                if (!title.isNullOrBlank()) "Обновлено в бюджете: $title" else "Запись бюджета обновлена"
                            )
                            "finance_deleted" -> FinanceUpdated(
                                if (!title.isNullOrBlank()) "Удалено из бюджета: $title" else "Запись бюджета удалена"
                            )
                            "finance_settings_updated" -> FinanceUpdated("Настройки бюджета обновлены")
                            else -> Other(event.name)
                        }
                    }
                    else -> Other(event.name)
                }
            } catch (_: Exception) {
                Rejected("Сервер вернул неполное подтверждение или другую задачу. Блокировка остаётся.")
            }
        }

        private fun strings(json: JsonObject, vararg fields: String) {
            require(fields.all { (json[it] as? JsonPrimitive)?.isString == true })
        }

        private fun optionalStringOrNull(json: JsonObject, field: String) {
            val value = json[field] ?: return
            require(value is JsonNull || (value as? JsonPrimitive)?.isString == true)
        }
    }
}

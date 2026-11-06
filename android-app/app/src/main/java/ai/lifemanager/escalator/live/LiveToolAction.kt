package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.ActiveSubagentSession
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive

sealed interface LiveToolAction {
    data class Rescheduled(val confirmation: RescheduleConfirmation) : LiveToolAction
    data class AlarmSynced(val directive: AndroidAlarmDirective, val generation: String? = null) : LiveToolAction
    data class StudyStarted(val session: ActiveSubagentSession) : LiveToolAction
    data class Other(val name: String) : LiveToolAction
    data class Rejected(val message: String) : LiveToolAction

    companion object {
        fun parse(event: LiveEvent.ToolResult, lockedTaskId: String?): LiveToolAction {
            if (!event.ok) return Rejected("Команда не выполнена сервером. Попробуйте ещё раз.")
            return try {
                when (event.name) {
                    "reschedule_task" -> {
                        strings(event.result, "status", "task_id", "new_scheduled_at", "next_escalation_level", "fallback_action")
                        require((event.result["snooze_count"] as? JsonPrimitive)?.isString == false)
                        val confirmation = BackendJson.format.decodeFromJsonElement<RescheduleConfirmation>(event.result)
                        require(lockedTaskId == null || confirmation.taskId == lockedTaskId)
                        Rescheduled(confirmation)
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
                    else -> Other(event.name)
                }
            } catch (_: Exception) {
                Rejected("Сервер вернул неполное подтверждение или другую задачу. Блокировка остаётся.")
            }
        }

        private fun strings(json: JsonObject, vararg fields: String) {
            require(fields.all { (json[it] as? JsonPrimitive)?.isString == true })
        }
    }
}

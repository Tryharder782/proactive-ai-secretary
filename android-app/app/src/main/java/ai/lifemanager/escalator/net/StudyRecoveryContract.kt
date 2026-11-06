package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.net.dto.StudyMasteryReport
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long

object StudyRecoveryContract {
    fun validate(body: String, expectedTaskId: String? = null) {
        val json = BackendJson.format.parseToJsonElement(body).jsonObject
        val taskId = (json["task_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        require(taskId.isNotEmpty())
        if (expectedTaskId != null) {
            require(taskId == expectedTaskId)
        }
        val status = (json["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val isCompleted = json["is_completed"]?.let {
            val value = it as JsonPrimitive
            require(!value.isString)
            value.boolean
        } ?: false
        val session = json["subagent_session"]
        val report = json["final_report"]
        when (status) {
            "in_progress" -> {
                require(!isCompleted)
                require(report == null || report == JsonNull)
                val sessionObj = session as JsonObject
                for (field in listOf("subagent_interaction_id", "task_id", "opening_question")) {
                    val v = sessionObj[field] as? JsonPrimitive
                    require(v?.isString == true && v.content.isNotBlank())
                }
                require((sessionObj["task_id"] as JsonPrimitive).content == taskId)
                val limit = sessionObj["time_limit_min"] as JsonPrimitive
                require(!limit.isString && limit.int > 0)
                val remaining = json["remaining_seconds"] as JsonPrimitive
                require(!remaining.isString && remaining.int >= 0)
                val deadline = json["deadline_epoch_ms"] as JsonPrimitive
                require(!deadline.isString && deadline.long > 0L)
            }
            "completed" -> {
                require(isCompleted)
                require(session == null || session == JsonNull)
                StudyMasteryReport.parse(report as JsonObject)
            }
            else -> throw IllegalArgumentException("Unsupported recovery status")
        }
    }
}

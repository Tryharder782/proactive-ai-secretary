package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.net.dto.StudyMasteryReport
import kotlinx.serialization.json.*

/** A completed flag alone is never sufficient to release the intervention. */
object StudyTurnContract {
    fun validate(body: String, finishing: Boolean) {
        val json = BackendJson.format.parseToJsonElement(body).jsonObject
        for (field in listOf("subagent_interaction_id", "tutor_reply")) {
            val value = json[field] as? JsonPrimitive
            require(value?.isString == true && value.content.isNotBlank())
        }
        val completed = json["is_completed"]?.let {
            val value = it as JsonPrimitive
            require(!value.isString)
            value.boolean
        } ?: false
        require(completed == finishing)
        val report = json["final_report"]
        if (completed) StudyMasteryReport.parse(report as JsonObject)
        else require(report == null || report == JsonNull)
    }
}

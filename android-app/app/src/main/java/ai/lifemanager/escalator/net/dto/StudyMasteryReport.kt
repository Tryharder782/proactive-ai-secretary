package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class StudyMasteryReport(
    val status: String,
    @SerialName("mastery_score") val masteryScore: Int,
    @SerialName("weak_spots") val weakSpots: List<String>,
    @SerialName("summary_for_orchestrator") val summary: String
) {
    init {
        require(status == "completed" && masteryScore in 0..100 && summary.isNotBlank())
        require(weakSpots.all { it.isNotBlank() })
    }

    companion object {
        fun parse(json: JsonObject): StudyMasteryReport {
            require(json.keys == setOf("status", "mastery_score", "weak_spots", "summary_for_orchestrator"))
            fun string(value: JsonElement?): String {
                val primitive = value as? JsonPrimitive ?: error("Expected string")
                require(primitive.isString)
                return primitive.content
            }
            val score = json["mastery_score"] as? JsonPrimitive ?: error("Missing mastery")
            require(!score.isString)
            return StudyMasteryReport(string(json["status"]), score.int,
                (json["weak_spots"] as JsonArray).map(::string), string(json["summary_for_orchestrator"]))
        }
    }
}

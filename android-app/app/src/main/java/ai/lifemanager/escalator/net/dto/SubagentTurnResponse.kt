package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class SubagentTurnResponse(
    @SerialName("subagent_interaction_id") val subagentInteractionId: String,
    @SerialName("tutor_reply") val tutorReply: String,
    @SerialName("is_completed") val isCompleted: Boolean = false,
    @SerialName("final_report") val finalReport: JsonObject? = null
) {
    init {
        require(subagentInteractionId.isNotBlank() && tutorReply.isNotBlank())
    }
}

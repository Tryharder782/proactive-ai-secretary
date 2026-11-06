package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ActiveSubagentSession(
    @SerialName("subagent_interaction_id") val subagentInteractionId: String,
    @SerialName("task_id") val taskId: String,
    val model: String,
    @SerialName("opening_question") val openingQuestion: String,
    @SerialName("time_limit_min") val timeLimitMin: Int
) {
    init {
        require(subagentInteractionId.isNotBlank() && taskId.isNotBlank())
        require(openingQuestion.isNotBlank() && timeLimitMin > 0)
    }
}

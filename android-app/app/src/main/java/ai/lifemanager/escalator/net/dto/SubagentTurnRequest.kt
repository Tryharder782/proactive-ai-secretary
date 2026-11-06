package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SubagentTurnRequest(
    @SerialName("task_id") val taskId: String,
    @SerialName("subagent_interaction_id") val subagentInteractionId: String,
    @SerialName("user_answer") val userAnswer: String,
    @SerialName("finish_sprint") val finishSprint: Boolean = false
)

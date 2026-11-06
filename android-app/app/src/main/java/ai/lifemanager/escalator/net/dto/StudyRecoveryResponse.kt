package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class StudyRecoveryResponse(
    @SerialName("task_id") val taskId: String,
    val status: String,
    @SerialName("subagent_session") val subagentSession: ActiveSubagentSession? = null,
    @SerialName("last_answer") val lastAnswer: String = "",
    @SerialName("deadline_epoch_ms") val deadlineEpochMs: Long? = null,
    @SerialName("remaining_seconds") val remainingSeconds: Int? = null,
    @SerialName("is_completed") val isCompleted: Boolean = false,
    @SerialName("final_report") val finalReport: JsonObject? = null
) {
    init {
        require(taskId.isNotBlank() && status in setOf("in_progress", "completed"))
    }
}

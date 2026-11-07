package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class HomeworkReviewResponse(
    @SerialName("task_id") val taskId: String,
    val status: String,
    val reviewed: Boolean
) {
    init {
        require(taskId.isNotBlank() && status == "completed" && reviewed)
    }
}

package ai.lifemanager.escalator.net.dto

import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TimerCancellation(@SerialName("task_id") val taskId: String, @SerialName("end_reason") val endReason: String) {
    init { require(UUID.fromString(taskId).toString() == taskId); require(endReason in setOf("cancelled", "elapsed")) }
}

package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DelegationCandidateItem(
    @SerialName("task_id") val taskId: String,
    val title: String,
    @SerialName("due_iso") val dueIso: String
)

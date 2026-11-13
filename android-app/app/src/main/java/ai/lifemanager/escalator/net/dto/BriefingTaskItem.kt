package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BriefingTaskItem(
    @SerialName("task_id") val taskId: String,
    val title: String,
    val category: String,
    val status: String,
    @SerialName("scheduled_at_local_iso") val scheduledAtLocalIso: String,
    @SerialName("ends_at_local_iso") val endsAtLocalIso: String,
    @SerialName("duration_min") val durationMin: Int,
    @SerialName("escalation_level") val escalationLevel: EscalationLevel,
    val criticality: String = "ordinary",
    @SerialName("recurrence_rule") val recurrenceRule: String? = null
)

package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TaskUpdateRequest(
    val title: String? = null,
    val category: String? = null,
    @SerialName("scheduled_at_iso") val scheduledAtIso: String? = null,
    @SerialName("deadline_iso") val deadlineIso: String? = null,
    @SerialName("clear_deadline") val clearDeadline: Boolean = false,
    @SerialName("duration_min") val durationMin: Int? = null,
    @SerialName("escalation_level") val escalationLevel: EscalationLevel? = null,
    @SerialName("fallback_action") val fallbackAction: String? = null,
    @SerialName("clear_fallback_action") val clearFallbackAction: Boolean = false,
    val notes: String? = null,
    @SerialName("clear_notes") val clearNotes: Boolean = false
)

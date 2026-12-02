package ai.lifemanager.escalator.net.dto

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class TodayTaskItem(
    val id: String,
    val title: String,
    val category: String,
    val status: String,
    @SerialName("scheduled_at_local_iso") val scheduledAtLocalIso: String,
    @SerialName("check_in_at_local_iso") val checkInAtLocalIso: String? = null,
    @SerialName("deadline_local_iso") val deadlineLocalIso: String? = null,
    @SerialName("duration_min") val durationMin: Int,
    @SerialName("escalation_level") val escalationLevel: EscalationLevel,
    @SerialName("snooze_count") val snoozeCount: Int = 0,
    @SerialName("excuse_history") val excuseHistory: List<TaskExcuseEntry> = emptyList(),
    @SerialName("fallback_action") val fallbackAction: String? = null,
    @SerialName("delegatable_to_ai") val delegatableToAi: Boolean = false,
    @SerialName("homework_ready") val homeworkReady: Boolean = false,
    @SerialName("recurrence_rule") val recurrenceRule: String? = null,
    @SerialName("completed_at_local_iso") val completedAtLocalIso: String? = null,
    val notes: String? = null,
    @SerialName("agent_notes") val agentNotes: String? = null,
    val location: String? = null,
    @SerialName("created_at_local_iso") val createdAtLocalIso: String? = null,
    @SerialName("completion_note") val completionNote: String? = null,
    @SerialName("actual_duration_min") val actualDurationMin: Int? = null
) {
    init {
        require(id.isNotBlank() && title.isNotBlank() && scheduledAtLocalIso.isNotBlank() && durationMin > 0)
    }
}

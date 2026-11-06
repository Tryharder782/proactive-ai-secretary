package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.net.dto.EscalationLevel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime

@Serializable
data class RescheduleConfirmation(
    val status: String,
    @SerialName("task_id") val taskId: String,
    @SerialName("new_scheduled_at") val newScheduledAt: String,
    @SerialName("snooze_count") val snoozeCount: Int,
    @SerialName("next_escalation_level") val nextEscalationLevel: EscalationLevel,
    @SerialName("fallback_action") val fallbackAction: String
) {
    init {
        require(status == "rescheduled" && taskId.isNotBlank() && fallbackAction.isNotBlank() && snoozeCount >= 1)
        require(OffsetDateTime.parse(newScheduledAt).toInstant().toEpochMilli() > 0)
    }
    val triggerAtEpochMs: Long get() = OffsetDateTime.parse(newScheduledAt).toInstant().toEpochMilli()
}

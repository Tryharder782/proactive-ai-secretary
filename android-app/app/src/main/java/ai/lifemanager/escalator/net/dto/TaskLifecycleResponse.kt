package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TaskLifecycleResponse(
    @SerialName("task_id") val taskId: String,
    val title: String,
    val status: String,
    @SerialName("completed_at_iso") val completedAtIso: String? = null,
    @SerialName("cancelled_at_iso") val cancelledAtIso: String? = null,
    @SerialName("actual_duration_min") val actualDurationMin: Int? = null,
    @SerialName("scheduled_at_iso") val scheduledAtIso: String? = null,
    @SerialName("check_in_at_iso") val checkInAtIso: String? = null,
    @SerialName("recurrence_rule") val recurrenceRule: String? = null,
    @SerialName("series_cancelled") val seriesCancelled: Boolean = false,
    @SerialName("cancelled_count") val cancelledCount: Int? = null,
    @SerialName("already_terminal") val alreadyTerminal: Boolean = false,
    @SerialName("alarm_directive") val alarmDirective: AndroidAlarmDirective? = null
)

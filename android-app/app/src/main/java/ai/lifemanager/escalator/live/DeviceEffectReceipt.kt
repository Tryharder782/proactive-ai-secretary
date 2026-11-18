package ai.lifemanager.escalator.live

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceEffectReceipt(
    @SerialName("call_id") val callId: String,
    @SerialName("reminder_status") val reminderStatus: String,
    @SerialName("clock_status") val clockStatus: String,
    val type: String
) {
    companion object {
        fun from(callId: String, action: LiveToolAction): DeviceEffectReceipt {
            val reminder = when (action) {
                is LiveToolAction.TimerCancelled,
                is LiveToolAction.TaskCompleted,
                is LiveToolAction.TaskCancelled -> "cancelled"
                is LiveToolAction.TaskCreated -> if (action.generation != null) "armed" else "not_requested"
                is LiveToolAction.TaskUpdated -> if (action.generation != null) "armed" else "not_requested"
                is LiveToolAction.AlarmSynced -> if (action.generation != null) "armed" else "failed"
                is LiveToolAction.Rescheduled,
                is LiveToolAction.TaskShifted -> "armed"
                is LiveToolAction.Rejected -> "failed"
                else -> "not_requested"
            }
            val clock = (action as? LiveToolAction.TaskCreated)?.clockStatus?.wireValue ?: "not_requested"
            return DeviceEffectReceipt(callId, reminder, clock, "device_result")
        }
    }
}

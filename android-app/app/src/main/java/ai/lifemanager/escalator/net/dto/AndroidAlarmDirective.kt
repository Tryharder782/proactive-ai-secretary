package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AndroidAlarmDirective(
    @SerialName("task_id") val taskId: String,
    @SerialName("trigger_at_epoch_ms") val triggerAtEpochMs: Long,
    @SerialName("escalation_level") val escalationLevel: EscalationLevel,
    @SerialName("tts_kick_script") val ttsKickScript: String,
    @SerialName("tts_audio_base64") val ttsAudioBase64: String? = null,
    @SerialName("auto_open_live_mic") val autoOpenLiveMic: Boolean = true,
    @SerialName("timer_seconds") val timerSeconds: Int? = null,
    @SerialName("category") val category: String? = null,
    @SerialName("duration_min") val durationMin: Int = 45,
    @SerialName("has_deadline") val hasDeadline: Boolean = false,
    @SerialName("task_status") val taskStatus: String = "pending"
) {
    init {
        require(taskId.isNotBlank())
        require(triggerAtEpochMs > 0)
        require(timerSeconds == null || (timerSeconds in 1..14400 &&
            escalationLevel == EscalationLevel.SOFT_PUSH && !autoOpenLiveMic))
    }
}

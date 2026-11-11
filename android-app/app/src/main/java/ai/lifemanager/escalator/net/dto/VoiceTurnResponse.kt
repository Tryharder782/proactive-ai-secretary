package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class VoiceTurnResponse(
    @SerialName("interaction_id") val interactionId: String,
    @SerialName("spoken_reply") val spokenReply: String,
    @SerialName("tts_audio_base64") val ttsAudioBase64: String? = null,
    @SerialName("executed_actions") val executedActions: List<JsonObject> = emptyList(),
    @SerialName("alarm_directive") val alarmDirective: AndroidAlarmDirective? = null,
    @SerialName("subagent_session") val subagentSession: ActiveSubagentSession? = null,
    @SerialName("alarm_directives") val alarmDirectives: List<AndroidAlarmDirective> = emptyList(),
    @SerialName("timer_cancellations") val timerCancellations: List<TimerCancellation> = emptyList()
) {
    init {
        require(interactionId.isNotBlank() && spokenReply.isNotBlank())
    }
}

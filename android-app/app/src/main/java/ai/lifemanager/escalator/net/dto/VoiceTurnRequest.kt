package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class VoiceTurnRequest(
    @SerialName("voice_transcript") val voiceTranscript: String,
    @SerialName("trigger_source") val triggerSource: TriggerSource = TriggerSource.POWER_BUTTON,
    @SerialName("previous_interaction_id") val previousInteractionId: String? = null,
    @SerialName("force_deep_planning") val forceDeepPlanning: Boolean = false
)

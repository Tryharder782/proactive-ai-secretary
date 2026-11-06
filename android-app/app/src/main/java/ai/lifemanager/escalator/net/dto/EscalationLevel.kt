package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class EscalationLevel {
    @SerialName("soft_push") SOFT_PUSH,
    @SerialName("voice_nag") VOICE_NAG,
    @SerialName("fullscreen_lock") FULLSCREEN_LOCK
}

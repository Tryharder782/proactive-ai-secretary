package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class TriggerSource {
    @SerialName("power_button") POWER_BUTTON,
    @SerialName("alarm_negotiation") ALARM_NEGOTIATION,
    @SerialName("quick_tile") QUICK_TILE,
    @SerialName("text_input") TEXT_INPUT,
    @SerialName("assist_overlay") ASSIST_OVERLAY
}

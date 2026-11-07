package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ClientDiagnosticEventPayload(
    @SerialName("source") val source: String,
    @SerialName("level") val level: String = "error",
    @SerialName("code") val code: String,
    @SerialName("message") val message: String,
    @SerialName("details") val details: String? = null,
    @SerialName("device_info") val deviceInfo: String? = null
)

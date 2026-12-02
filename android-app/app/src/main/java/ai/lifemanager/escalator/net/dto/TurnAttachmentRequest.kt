package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TurnAttachmentRequest(
    @SerialName("data_base64") val dataBase64: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("filename") val filename: String? = null
)

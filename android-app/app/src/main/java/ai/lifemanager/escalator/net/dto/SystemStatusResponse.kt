package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SystemStatusResponse(
    val build: ServerBuildInfo,
    @SerialName("provider_status") val providerStatus: String
)

package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ServerBuildInfo(
    @SerialName("api_version") val apiVersion: String,
    val revision: String,
    @SerialName("google_genai_version") val googleGenaiVersion: String
) {
    init {
        require(revision == "unknown" || revision.matches(Regex("[0-9a-f]{40}")))
        require(apiVersion.isNotBlank() && googleGenaiVersion.isNotBlank())
    }
}

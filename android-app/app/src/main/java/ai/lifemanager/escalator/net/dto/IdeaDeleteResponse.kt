package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class IdeaDeleteResponse(
    val id: String,
    val deleted: Boolean = true
)

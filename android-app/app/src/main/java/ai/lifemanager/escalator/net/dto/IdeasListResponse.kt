package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class IdeasListResponse(
    val items: List<IdeaItem> = emptyList()
)

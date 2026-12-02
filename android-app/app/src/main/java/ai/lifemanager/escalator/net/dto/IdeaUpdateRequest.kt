package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class IdeaUpdateRequest(
    val title: String? = null,
    val body: String? = null,
    val tag: String? = null,
    @SerialName("clear_tag") val clearTag: Boolean = false,
    val pinned: Boolean? = null,
    val archived: Boolean? = null
)

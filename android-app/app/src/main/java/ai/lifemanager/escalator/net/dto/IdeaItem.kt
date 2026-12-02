package ai.lifemanager.escalator.net.dto

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class IdeaItem(
    val id: String,
    val title: String,
    val body: String = "",
    val tag: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    @SerialName("created_at_iso") val createdAtIso: String,
    @SerialName("updated_at_iso") val updatedAtIso: String
)

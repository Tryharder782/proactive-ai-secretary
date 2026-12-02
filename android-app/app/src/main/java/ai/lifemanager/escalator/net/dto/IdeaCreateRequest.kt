package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class IdeaCreateRequest(
    val title: String,
    val body: String = "",
    val tag: String? = null,
    val pinned: Boolean = false
) {
    init {
        require(title.isNotBlank())
    }
}

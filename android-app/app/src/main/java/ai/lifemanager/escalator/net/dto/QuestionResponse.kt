package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class QuestionResponse(
    val route: String,
    val answer: String,
    val kind: String? = null
)

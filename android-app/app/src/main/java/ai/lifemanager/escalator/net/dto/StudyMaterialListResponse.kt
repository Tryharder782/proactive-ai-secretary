package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.Serializable

@Serializable
data class StudyMaterialListResponse(
    val items: List<StudyMaterialResponse> = emptyList()
)

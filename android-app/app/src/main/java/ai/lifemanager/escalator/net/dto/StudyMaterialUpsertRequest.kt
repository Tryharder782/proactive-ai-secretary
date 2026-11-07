package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class StudyMaterialUpsertRequest(
    @SerialName("subject_tag") val subjectTag: String,
    val title: String,
    val content: String
) {
    init {
        require(subjectTag.isNotBlank() && title.isNotBlank() && content.isNotBlank())
    }
}

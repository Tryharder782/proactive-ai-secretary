package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class StudyMaterialResponse(
    val id: String,
    @SerialName("subject_tag") val subjectTag: String,
    val title: String,
    @SerialName("char_count") val charCount: Int,
    @SerialName("token_estimate") val tokenEstimate: Int,
    @SerialName("cache_eligible") val cacheEligible: Boolean,
    @SerialName("created_at_iso") val createdAtIso: String
) {
    init {
        require(id.isNotBlank() && subjectTag.isNotBlank() && title.isNotBlank())
    }
}

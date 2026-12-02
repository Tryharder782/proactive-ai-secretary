package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppUpdateInfoResponse(
    val available: Boolean = false,
    @SerialName("version_code") val versionCode: Int? = null,
    @SerialName("version_name") val versionName: String? = null,
    val revision: String? = null,
    val sha256: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    @SerialName("release_notes") val releaseNotes: String? = null,
    @SerialName("published_at_iso") val publishedAtIso: String? = null,
    @SerialName("download_path") val downloadPath: String? = null
)

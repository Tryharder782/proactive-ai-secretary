package ai.lifemanager.escalator.net.dto

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class TaskExcuseEntry(
    val timestamp: String = "",
    val excuse: String = "",
    @SerialName("new_scheduled_at") val newScheduledAt: String = ""
)

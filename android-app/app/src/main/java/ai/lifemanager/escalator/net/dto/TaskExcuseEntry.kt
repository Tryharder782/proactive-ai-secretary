package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TaskExcuseEntry(
    val timestamp: String = "",
    val excuse: String = "",
    @SerialName("new_scheduled_at") val newScheduledAt: String = ""
)

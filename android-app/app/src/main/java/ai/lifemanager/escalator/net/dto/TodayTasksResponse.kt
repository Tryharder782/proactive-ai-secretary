package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TodayTasksResponse(
    val timezone: String,
    @SerialName("current_resistance_level") val currentResistanceLevel: Int,
    val tasks: List<TodayTaskItem> = emptyList()
) {
    init {
        require(timezone.isNotBlank() && currentResistanceLevel in 1..5)
    }
}

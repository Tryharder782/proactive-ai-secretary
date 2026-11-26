package ai.lifemanager.escalator.net.dto

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class TasksOverviewResponse(
    val timezone: String,
    @SerialName("generated_at_local_iso") val generatedAtLocalIso: String,
    @SerialName("expired_count") val expiredCount: Int = 0,
    val tasks: List<TodayTaskItem> = emptyList()
) {
    init {
        require(timezone.isNotBlank() && generatedAtLocalIso.isNotBlank())
    }
}

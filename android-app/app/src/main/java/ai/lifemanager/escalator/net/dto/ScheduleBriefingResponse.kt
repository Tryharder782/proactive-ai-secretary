package ai.lifemanager.escalator.net.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ScheduleBriefingResponse(
    val timezone: String,
    @SerialName("generated_at_local_iso") val generatedAtLocalIso: String,
    @SerialName("in_quiet_hours") val inQuietHours: Boolean = false,
    @SerialName("nudge_mode") val nudgeMode: String = "soft_nudge",
    @SerialName("current_task") val currentTask: BriefingTaskItem? = null,
    @SerialName("next_task") val nextTask: BriefingTaskItem? = null,
    @SerialName("free_window_until_next_min") val freeWindowUntilNextMin: Int? = null,
    @SerialName("upcoming_tasks") val upcomingTasks: List<BriefingTaskItem> = emptyList(),
    @SerialName("delegation_candidates") val delegationCandidates: List<DelegationCandidateItem> = emptyList(),
    @SerialName("spoken_briefing") val spokenBriefing: String
) {
    init {
        require(timezone.isNotBlank() && spokenBriefing.isNotBlank())
    }
}

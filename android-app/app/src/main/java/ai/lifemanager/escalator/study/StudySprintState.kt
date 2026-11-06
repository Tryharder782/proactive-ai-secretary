package ai.lifemanager.escalator.study

import ai.lifemanager.escalator.net.dto.ActiveSubagentSession
import ai.lifemanager.escalator.net.dto.StudyMasteryReport
import kotlinx.serialization.Serializable

@Serializable
data class StudySprintState(
    val session: ActiveSubagentSession? = null,
    val draft: String = "",
    val lastAnswer: String = "",
    val deadlineElapsedMs: Long = 0,
    val deadlineEpochMs: Long = 0,
    val bootCount: Int = -1,
    val busy: Boolean = false,
    val finishing: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val report: StudyMasteryReport? = null
) {
    fun remainingMs(elapsedMs: Long, epochMs: Long, currentBootCount: Int): Long =
        if (session == null) 0 else (if (bootCount == currentBootCount && bootCount >= 0)
            deadlineElapsedMs - elapsedMs else deadlineEpochMs - epochMs).coerceAtLeast(0)
}

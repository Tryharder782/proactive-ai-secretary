package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.TasksOverviewResponse

/**
 * Pure decision and input-validation helpers for [FullScreenLockActivity]
 * and its Compose lock screen UI.
 */
object LockScreenActionPolicy {
    const val MIN_SNOOZE_MINUTES = 1
    const val MAX_SNOOZE_MINUTES = 240

    private val TERMINAL_TASK_STATUSES = setOf(
        "completed",
        "cancelled",
        "failed_abandoned"
    )

    fun isTaskStaleOrClosedOnServer(taskId: String, overview: TasksOverviewResponse): Boolean {
        val item = overview.tasks.firstOrNull { it.id == taskId } ?: return true
        return item.status.lowercase() in TERMINAL_TASK_STATUSES
    }

    fun shouldVerifyClosureAfterFailure(httpStatus: Int?): Boolean = httpStatus == 409

    fun isImmediatelyMissingFailure(httpStatus: Int?): Boolean = httpStatus == 404

    fun parseCustomSnoozeMinutes(raw: String): Int? {
        val parsed = raw.trim().toIntOrNull() ?: return null
        return parsed.takeIf { it in MIN_SNOOZE_MINUTES..MAX_SNOOZE_MINUTES }
    }
}

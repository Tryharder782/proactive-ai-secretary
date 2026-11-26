package ai.lifemanager.escalator.tasks

import android.content.Context

/**
 * Persists the last rendered Today timeline beacon task ID and calendar date so reopening the app
 * after external task completion/start (e.g., notification or lock screen) smoothly animates the
 * orb sliding from the previous task panel to the current one.
 */
object TimelineBeaconStore {
    private const val PREFS_NAME = "timeline_beacon_state"
    private const val KEY_DATE = "beacon_date"
    private const val KEY_TASK_ID = "beacon_task_id"

    data class Snapshot(
        val dateIso: String,
        val taskId: String?
    )

    data class TransitionPlan(
        val fromTaskId: String?,
        val toTaskId: String?,
        val shouldAnimate: Boolean
    )

    fun resolveTransition(
        previous: Snapshot?,
        todayDateIso: String,
        currentBeaconTaskId: String?,
        visibleTaskIds: List<String>
    ): TransitionPlan {
        if (
            previous != null &&
            previous.dateIso == todayDateIso &&
            previous.taskId != null &&
            previous.taskId != currentBeaconTaskId &&
            previous.taskId in visibleTaskIds
        ) {
            return TransitionPlan(
                fromTaskId = previous.taskId,
                toTaskId = currentBeaconTaskId,
                shouldAnimate = true
            )
        }
        return TransitionPlan(
            fromTaskId = currentBeaconTaskId,
            toTaskId = currentBeaconTaskId,
            shouldAnimate = false
        )
    }

    fun read(context: Context): Snapshot? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val date = prefs.getString(KEY_DATE, null)?.takeIf { it.isNotBlank() } ?: return null
        val taskId = prefs.getString(KEY_TASK_ID, null)?.takeIf { it.isNotBlank() }
        return Snapshot(dateIso = date, taskId = taskId)
    }

    fun save(context: Context, dateIso: String, taskId: String?) {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        editor.putString(KEY_DATE, dateIso)
        if (taskId.isNullOrBlank()) {
            editor.remove(KEY_TASK_ID)
        } else {
            editor.putString(KEY_TASK_ID, taskId)
        }
        editor.apply()
    }
}

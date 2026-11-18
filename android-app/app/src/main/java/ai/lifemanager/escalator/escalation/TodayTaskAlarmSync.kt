package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import kotlin.math.abs

/**
 * Keeps local AlarmManager reminders aligned with active server Today tasks.
 */
object TodayTaskAlarmSync {
    private val ACTIVE_STATUSES = setOf("pending", "in_progress", "snoozed", "delegated")

    suspend fun sync(context: Context, tasks: List<TodayTaskItem>, nowMs: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            for (task in tasks) {
                if (task.status !in ACTIVE_STATUSES) continue
                val triggerEpochMs = runCatching {
                    OffsetDateTime.parse(task.scheduledAtLocalIso).toInstant().toEpochMilli()
                }.getOrNull() ?: continue
                if (triggerEpochMs <= nowMs) continue

                val existing = EscalationAlarmScheduler.current(appContext, task.id)
                val hasDeadline = task.deadlineLocalIso != null
                val matchesExisting = existing != null &&
                    abs(existing.directive.triggerAtEpochMs - triggerEpochMs) <= 60_000L &&
                    existing.directive.escalationLevel == task.escalationLevel &&
                    existing.directive.durationMin == task.durationMin &&
                    existing.directive.hasDeadline == hasDeadline &&
                    existing.directive.taskStatus == task.status
                if (!matchesExisting) {
                    val kickScript = if (task.status == "in_progress") {
                        "Проверка выполнения: удалось закончить «${task.title}»?"
                    } else {
                        "Пора: ${task.title}"
                    }
                    EscalationAlarmScheduler.scheduleFromDirective(
                        appContext,
                        AndroidAlarmDirective(
                            taskId = task.id,
                            triggerAtEpochMs = triggerEpochMs,
                            escalationLevel = task.escalationLevel,
                            ttsKickScript = kickScript,
                            autoOpenLiveMic = true,
                            category = task.category,
                            durationMin = task.durationMin,
                            hasDeadline = hasDeadline,
                            taskStatus = task.status
                        )
                    )
                }
            }
        }
}

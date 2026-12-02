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
    private val TERMINAL_STATUSES = setOf("completed", "cancelled", "failed_abandoned")
    private const val MAX_LOOKAHEAD_MS = 48L * 3600_000L

    internal fun resolveAlarmTriggerIso(task: TodayTaskItem): String =
        if (task.status == "in_progress" && !task.checkInAtLocalIso.isNullOrBlank()) {
            task.checkInAtLocalIso
        } else {
            task.scheduledAtLocalIso
        }

    internal fun findOrphanTaskIds(
        storedAlarms: Map<String, StoredAlarm>,
        serverTasks: List<TodayTaskItem>
    ): Set<String> {
        val activeServerIds = serverTasks
            .asSequence()
            .filter { it.status in ACTIVE_STATUSES }
            .map { it.id }
            .toSet()
        return storedAlarms.values
            .asSequence()
            .filter { it.directive.timerSeconds == null }
            .map { it.taskId }
            .filter { it !in activeServerIds }
            .toSet()
    }

    suspend fun sync(context: Context, tasks: List<TodayTaskItem>, nowMs: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val storedAlarms = runCatching { EscalationAlarmScheduler.listAlarms(appContext) }.getOrDefault(emptyMap())
            for (orphanTaskId in findOrphanTaskIds(storedAlarms, tasks)) {
                runCatching { EscalationAlarmScheduler.cancelForTask(appContext, orphanTaskId) }
            }
            for (task in tasks) {
                if (task.status in TERMINAL_STATUSES) {
                    runCatching { EscalationAlarmScheduler.cancelForTask(appContext, task.id) }
                    continue
                }
                if (task.status !in ACTIVE_STATUSES) continue
                val triggerEpochMs = runCatching {
                    OffsetDateTime.parse(resolveAlarmTriggerIso(task)).toInstant().toEpochMilli()
                }.getOrNull() ?: continue
                if (triggerEpochMs <= nowMs || triggerEpochMs > nowMs + MAX_LOOKAHEAD_MS) continue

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

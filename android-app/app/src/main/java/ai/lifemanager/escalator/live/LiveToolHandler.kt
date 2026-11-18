package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.StoredAlarm
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Applies confirmed device effects; a raw model call never reaches this boundary. */
class LiveToolHandler private constructor(
    private val context: Context,
    private val lockedTaskId: String?,
    private val kickScript: String,
    private val expected: MutableMap<String, String>,
    private val checkActive: () -> Unit
) {
    private val mutex = Mutex()
    private val applied = mutableMapOf<String, DeviceEffectReceipt>()

    suspend fun handle(event: LiveEvent.ToolResult): LiveToolAction = mutex.withLock {
        checkActive()
        val key = event.callId ?: "${event.name}:${event.result}"
        if (key in applied) return@withLock LiveToolAction.Other("Повтор подтверждения")
        val action = LiveToolAction.parse(event, lockedTaskId)
        try {
            val completed = when (action) {
                is LiveToolAction.TimerCancelled -> {
                    check(EscalationAlarmScheduler.applyTimerCancellation(context, action.cancellation.taskId, checkActive))
                    expected.remove(action.cancellation.taskId)
                    action
                }
                is LiveToolAction.TaskCreated -> {
                    val updated = action.directive?.let { replace(it) }
                    val clockStatus = if (action.directive?.timerSeconds == null && action.timerSeconds != null && action.timerSeconds > 0) {
                        startSystemClockTimer(action.timerSeconds, action.title)
                    } else ClockTimerRequestStatus.NOT_REQUESTED
                    action.copy(generation = updated?.generation, clockStatus = clockStatus)
                }
                is LiveToolAction.TaskCompleted -> {
                    EscalationAlarmScheduler.cancelForTask(context, action.taskId, checkActive)
                    expected.remove(action.taskId)
                    action
                }
                is LiveToolAction.TaskCancelled -> {
                    EscalationAlarmScheduler.cancelForTask(context, action.taskId, checkActive)
                    expected.remove(action.taskId)
                    action
                }
                is LiveToolAction.TaskUpdated -> {
                    val updated = action.directive?.let { raw ->
                        val existingCategory = EscalationAlarmScheduler.current(context, raw.taskId)?.directive?.category
                        val normalized = if (raw.category == null && existingCategory != null) {
                            raw.copy(category = existingCategory)
                        } else raw
                        replace(normalized)
                    }
                    action.copy(generation = updated?.generation)
                }
                is LiveToolAction.Rescheduled -> {
                    applyRescheduledAlarm(action.confirmation)
                    action
                }
                is LiveToolAction.TaskShifted -> {
                    applyRescheduledAlarm(action.confirmation)
                    action
                }
                is LiveToolAction.AlarmSynced -> {
                    val existingCategory = EscalationAlarmScheduler.current(context, action.directive.taskId)?.directive?.category
                    val directive = if (action.directive.category == null && existingCategory != null) {
                        action.directive.copy(category = existingCategory)
                    } else action.directive
                    val updated = replace(directive)
                    action.copy(directive = directive, generation = updated.generation)
                }
                is LiveToolAction.StudyStarted -> {
                    expected[action.session.taskId]?.let { generation ->
                        if (!EscalationAlarmScheduler.cancel(context, action.session.taskId, generation, checkActive)) {
                            error("Superseded alarm generation")
                        }
                        expected.remove(action.session.taskId)
                    }
                    action
                }
                else -> action
            }
            if (completed !is LiveToolAction.Rejected) applied[key] = DeviceEffectReceipt.from(event.callId ?: key, completed)
            completed
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            LiveToolAction.Rejected("Сервер подтвердил команду, но напоминание на телефоне не обновлено. Блокировка остаётся; проверьте разрешения и актуальное расписание.")
        }
    }

    suspend fun receiptFor(event: LiveEvent.ToolResult, action: LiveToolAction): DeviceEffectReceipt = mutex.withLock {
        val key = event.callId ?: "${event.name}:${event.result}"
        applied[key] ?: DeviceEffectReceipt.from(event.callId ?: key, action)
    }

    private suspend fun applyRescheduledAlarm(confirmation: RescheduleConfirmation) {
        val existing = EscalationAlarmScheduler.current(context, confirmation.taskId)?.directive
        val directive = AndroidAlarmDirective(
            confirmation.taskId,
            confirmation.triggerAtEpochMs,
            confirmation.nextEscalationLevel,
            kickScript,
            autoOpenLiveMic = true,
            category = existing?.category,
            durationMin = existing?.durationMin ?: 45,
            hasDeadline = existing?.hasDeadline ?: false,
            taskStatus = if (confirmation.isShift) "pending" else "snoozed"
        )
        // Persist a text-capable reminder before unlocking, even if a subsequent TTS sync never arrives.
        replace(directive)
    }

    private suspend fun replace(directive: AndroidAlarmDirective): StoredAlarm {
        val updated = EscalationAlarmScheduler.replaceIfCurrent(context, directive, expected[directive.taskId], checkActive)
            ?: error("Superseded alarm generation")
        expected[directive.taskId] = updated.generation
        return updated
    }

    private fun startSystemClockTimer(seconds: Int, message: String): ClockTimerRequestStatus {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ClockTimerRequestStatus.REQUEST_SENT
        } catch (_: Exception) {
            ClockTimerRequestStatus.FAILED
        }
    }

    companion object {
        suspend fun create(
            context: Context,
            lockedTaskId: String?,
            kickScript: String,
            lockedGeneration: String? = null,
            checkActive: () -> Unit = {}
        ): LiveToolHandler {
            val snapshot = EscalationAlarmScheduler.snapshotGenerations(context).toMutableMap()
            if (lockedTaskId != null && lockedGeneration != null) {
                snapshot[lockedTaskId] = lockedGeneration
            }
            return LiveToolHandler(context.applicationContext, lockedTaskId, kickScript, snapshot, checkActive)
                .also { checkActive() }
        }
    }
}

package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import android.content.Context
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
    private val applied = mutableSetOf<String>()

    suspend fun handle(event: LiveEvent.ToolResult): LiveToolAction = mutex.withLock {
        checkActive()
        val key = event.callId ?: "${event.name}:${event.result}"
        if (key in applied) return@withLock LiveToolAction.Other("Повтор подтверждения")
        val action = LiveToolAction.parse(event, lockedTaskId)
        try {
            when (action) {
                is LiveToolAction.Rescheduled -> {
                    val confirmation = action.confirmation
                    val directive = AndroidAlarmDirective(confirmation.taskId, confirmation.triggerAtEpochMs,
                        confirmation.nextEscalationLevel, kickScript, autoOpenLiveMic = true)
                    // Persist a text-capable reminder before unlocking, even if a subsequent TTS sync never arrives.
                    replace(directive)
                }
                is LiveToolAction.AlarmSynced -> replace(action.directive)
                is LiveToolAction.StudyStarted -> expected[action.session.taskId]?.let { generation ->
                    if (!EscalationAlarmScheduler.cancel(context, action.session.taskId, generation, checkActive)) {
                        error("Superseded alarm generation")
                    }
                    expected.remove(action.session.taskId)
                }
                else -> Unit
            }
            if (action !is LiveToolAction.Rejected) applied.add(key)
            action
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            LiveToolAction.Rejected("Сервер подтвердил команду, но напоминание на телефоне не обновлено. Блокировка остаётся; проверьте разрешения и актуальное расписание.")
        }
    }

    private suspend fun replace(directive: AndroidAlarmDirective) {
        val updated = EscalationAlarmScheduler.replaceIfCurrent(context, directive, expected[directive.taskId], checkActive)
            ?: error("Superseded alarm generation")
        expected[directive.taskId] = updated.generation
    }

    companion object {
        suspend fun create(context: Context, lockedTaskId: String?, kickScript: String,
            checkActive: () -> Unit = {}): LiveToolHandler =
            LiveToolHandler(context.applicationContext, lockedTaskId, kickScript,
                EscalationAlarmScheduler.snapshotGenerations(context).toMutableMap(), checkActive).also { checkActive() }
    }
}

package ai.lifemanager.escalator.escalation

import androidx.datastore.core.DataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes durable intent and platform side effects for this single-process application. */
class AlarmCoordinator(
    private val store: DataStore<AlarmLedger>,
    private val platform: AlarmPlatform,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()

    suspend fun schedule(alarm: StoredAlarm, beforeCommit: () -> Unit = {}) = mutex.withLock {
        alarm.stages() // Validate overflow before committing a new directive.
        val previous = store.data.first().alarms[alarm.taskId]
        require(previous == null || (previous.directive.timerSeconds == null) == (alarm.directive.timerSeconds == null)) {
            "Alarm replacement cannot change timer identity"
        }
        store.updateData {
            currentCoroutineContext().ensureActive()
            beforeCommit() // Admission linearizes here; closing cannot authorize another mutation afterward.
            it.copy(alarms = it.alarms + (alarm.taskId to alarm))
        }
        // If platform registration fails, keep the durable intent for the next recovery attempt.
        previous?.let { try { platform.cancel(it) } finally { platform.dismiss(it) } }
        armPending(alarm)
    }

    suspend fun restore() = mutex.withLock {
        var failure: Exception? = null
        for (alarm in store.data.first().alarms.values) {
            currentCoroutineContext().ensureActive()
            try {
                armPending(alarm)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error // One bad registration must not prevent restoring other tasks.
            }
        }
        failure?.let { throw it }
    }

    suspend fun deliver(taskId: String, generation: String, stageIndex: Int): Boolean = mutex.withLock {
        val alarm = store.data.first().alarms[taskId] ?: return@withLock false
        val timer = alarm.directive.timerSeconds != null
        if (alarm.generation != generation || (!timer && stageIndex <= alarm.completedStage)) return@withLock false
        val stage = alarm.stages().firstOrNull { it.index == stageIndex } ?: return@withLock false
        if (stage.atEpochMs > now()) return@withLock false
        if (alarm.stages().any { it.index > stageIndex && it.atEpochMs <= now() }) return@withLock false
        if (timer) {
            // Ringing is a durable state, not a consumed event: recovery can retry a failed presentation.
            val ringing = alarm.copy(completedStage = 0)
            if (alarm.completedStage != 0) {
                store.updateData { it.copy(alarms = it.alarms + (taskId to ringing)) }
            }
            platform.present(ringing, stage)
            return@withLock true
        }
        // Post a replaceable notification before marking delivery: a crash can repeat it, never erase it.
        platform.present(alarm, stage)
        store.updateData { it.copy(alarms = it.alarms + (taskId to alarm.copy(completedStage = stageIndex))) }
        true
    }

    suspend fun cancel(taskId: String, generation: String, beforeCommit: () -> Unit = {}): Boolean = mutex.withLock {
        val alarm = store.data.first().alarms[taskId] ?: return@withLock false
        if (alarm.generation != generation) return@withLock false
        store.updateData {
            currentCoroutineContext().ensureActive()
            beforeCommit()
            it.copy(alarms = it.alarms - taskId)
        }
        try { platform.cancel(alarm) } finally { platform.dismiss(alarm) }
        true
    }

    suspend fun current(taskId: String): StoredAlarm? = store.data.first().alarms[taskId]

    suspend fun ifCurrent(taskId: String, generation: String, block: suspend (StoredAlarm) -> Unit): Boolean = mutex.withLock {
        val alarm = store.data.first().alarms[taskId] ?: return@withLock false
        if (alarm.generation != generation) return@withLock false
        block(alarm)
        true
    }

    private fun armPending(alarm: StoredAlarm) {
        val time = now()
        alarm.pending(time).forEach { platform.arm(alarm, it, maxOf(it.atEpochMs, time + 1000)) }
    }
}

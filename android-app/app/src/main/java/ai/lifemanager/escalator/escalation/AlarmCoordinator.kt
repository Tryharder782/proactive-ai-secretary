package ai.lifemanager.escalator.escalation

import androidx.datastore.core.DataStore
import ai.lifemanager.escalator.timers.StoppedTimer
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
        require(alarm.taskId !in store.data.first().stoppedTimers) { "Timer identity was already stopped" }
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
        for ((id, stopped) in store.data.first().stoppedTimers) {
            if (stopped.cleanupPending) try { cleanupTimer(id, stopped) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { failure = error }
        }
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

    suspend fun listAlarms(): Map<String, StoredAlarm> = store.data.first().alarms

    suspend fun current(taskId: String): StoredAlarm? = store.data.first().alarms[taskId]

    suspend fun cancelAll(): Int = mutex.withLock {
        val currentAlarms = store.data.first().alarms.values.toList()
        store.updateData { AlarmLedger() }
        var cancelledCount = 0
        for (alarm in currentAlarms) {
            try {
                platform.cancel(alarm)
            } catch (_: Exception) {
                // Keep clearing the remaining alarms even if one platform cancellation fails.
            } finally {
                runCatching { platform.dismiss(alarm) }
            }
            cancelledCount += 1
        }
        cancelledCount
    }

    suspend fun stopTimer(taskId: String, generation: String? = null, serverConfirmed: Boolean = false,
        reason: String = "cancelled", onlyRinging: Boolean = false, beforeCommit: () -> Unit = {}): Boolean = mutex.withLock {
        val ledger = store.data.first()
        val current = ledger.alarms[taskId]
        val previous = ledger.stoppedTimers[taskId]
        if (current != null && (current.directive.timerSeconds == null ||
            (generation != null && current.generation != generation) || (onlyRinging && current.completedStage != 0))) return@withLock false
        if (current == null && previous == null && !serverConfirmed) return@withLock false
        if (previous != null && generation != null && previous.alarm?.generation != generation) return@withLock false
        val stopped = previous?.copy(serverPending = previous.serverPending && !serverConfirmed)
            ?: StoppedTimer(current, reason, !serverConfirmed)
        store.updateData {
            currentCoroutineContext().ensureActive(); beforeCommit()
            it.copy(alarms = it.alarms - taskId, stoppedTimers = it.stoppedTimers + (taskId to stopped))
        }
        cleanupTimer(taskId, stopped)
        true
    }

    suspend fun pendingTimerStops(): Map<String, StoppedTimer> = store.data.first().stoppedTimers
        .filterValues { it.serverPending || it.cleanupPending }

    suspend fun acknowledgeTimerStop(taskId: String) = mutex.withLock {
        store.updateData { ledger ->
            val stopped = ledger.stoppedTimers[taskId] ?: return@updateData ledger
            ledger.copy(stoppedTimers = ledger.stoppedTimers + (taskId to stopped.copy(serverPending = false)))
        }
    }

    private suspend fun cleanupTimer(taskId: String, stopped: StoppedTimer) {
        if (!stopped.cleanupPending) return
        stopped.alarm?.let { try { platform.cancel(it) } finally { platform.dismiss(it) } }
        store.updateData { ledger ->
            val latest = ledger.stoppedTimers.getValue(taskId)
            ledger.copy(stoppedTimers = ledger.stoppedTimers + (taskId to latest.copy(cleanupPending = false)))
        }
    }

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

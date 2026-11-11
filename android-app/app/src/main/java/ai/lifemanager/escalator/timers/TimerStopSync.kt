package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes foreground/background retries. Failed/mismatched responses retain durable intent. */
object TimerStopSync {
    private val mutex = Mutex()
    suspend fun run(context: Context, client: BackendOrchestratorRestClient): Boolean = mutex.withLock {
        if (EscalationAlarmScheduler.pendingTimerStops(context).isEmpty()) return@withLock false
        EscalationAlarmScheduler.restore(context)
        for ((id, stopped) in EscalationAlarmScheduler.pendingTimerStops(context)) {
            currentCoroutineContext().ensureActive()
            if (stopped.serverPending && client.stopTimer(id, stopped.reason) is BackendResult.Success) {
                EscalationAlarmScheduler.acknowledgeTimerStop(context, id)
            }
        }
        EscalationAlarmScheduler.pendingTimerStops(context).isNotEmpty()
    }
}

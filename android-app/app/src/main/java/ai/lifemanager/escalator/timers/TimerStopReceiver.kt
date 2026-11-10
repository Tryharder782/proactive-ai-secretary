package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.*

class TimerStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STOP) return
        val task = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID) ?: return
        val generation = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { withTimeout(8000) { EscalationAlarmScheduler.stopTimerSignal(context, task, generation) } }
            catch (_: Exception) { Log.w("Timer", "Timer signal stop could not be confirmed") }
            finally { pending.finish() }
        }
    }

    companion object { const val ACTION_STOP = "ai.lifemanager.escalator.STOP_TIMER_SIGNAL" }
}

@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

// =============================================================================
// 2. BROADCAST RECEIVER -> WAKES CPU & LAUNCHES FOREGROUND ESCALATION SERVICE
// =============================================================================

class EscalationAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val recover = intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        if (!recover && intent.action != EscalationAlarmScheduler.ACTION_TRIGGER_ESCALATION) return
        val pending = goAsync()
        val wakeLock = context.getSystemService(PowerManager::class.java)?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "AssistantSecretary:AlarmDelivery"
        )
        wakeLock?.acquire(9000)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(8000) {
                    if (recover) {
                        // Boot only re-arms alarms; it must not start a mediaPlayback FGS directly.
                        EscalationAlarmScheduler.restore(context)
                    } else {
                        val task = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID) ?: return@withTimeout
                        val generation = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION) ?: return@withTimeout
                        EscalationAlarmScheduler.deliver(context, task, generation, intent.getIntExtra(EscalationAlarmScheduler.EXTRA_STAGE, -1))
                    }
                }
            } catch (_: CancellationException) {
                Log.w("Escalation", "Alarm delivery timed out; durable state retained")
            } catch (_: Exception) {
                Log.w("Escalation", "Alarm delivery failed; durable state retained")
            } finally {
                try {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                } catch (_: RuntimeException) {
                    // The timed wake lock may expire between the isHeld check and release.
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

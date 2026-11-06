@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager

// =============================================================================
// 2. BROADCAST RECEIVER -> WAKES CPU & LAUNCHES FOREGROUND ESCALATION SERVICE
// =============================================================================

class EscalationAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != EscalationAlarmScheduler.ACTION_TRIGGER_ESCALATION) return

        val powerManager = context.getSystemService(PowerManager::class.java)
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "ProactiveAI:EscalationWakeLock"
        )
        wakeLock?.acquire(30_000L)

        val serviceIntent = Intent(context, EscalationForegroundService::class.java).apply {
            putExtras(intent)
        }
        context.startForegroundService(serviceIntent)
    }
}

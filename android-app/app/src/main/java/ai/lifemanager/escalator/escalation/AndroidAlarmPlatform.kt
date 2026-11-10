package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.net.dto.EscalationLevel
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

internal class AndroidAlarmPlatform(private val context: Context) : AlarmPlatform {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)!!

    override fun arm(alarm: StoredAlarm, stage: StoredAlarm.Stage, atEpochMs: Long) {
        check(alarms.canScheduleExactAlarms()) { "Exact alarms are not permitted" }
        val pending = PendingIntent.getBroadcast(context, 0, triggerIntent(alarm, stage), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // For `fullscreen_lock`, use setAlarmClock to guarantee Doze bypass & priority wakeup.
        if (stage.level == EscalationLevel.FULLSCREEN_LOCK) {
            val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
                .setData(identity(alarm, stage, "clock")), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarms.setAlarmClock(AlarmManager.AlarmClockInfo(atEpochMs, show), pending)
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atEpochMs, pending)
        }
    }

    override fun cancel(alarm: StoredAlarm) {
        alarm.stages().forEach { stage ->
            PendingIntent.getBroadcast(context, 0, triggerIntent(alarm, stage), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
        }
    }

    override fun present(alarm: StoredAlarm, stage: StoredAlarm.Stage) {
        if (alarm.directive.timerSeconds != null) ai.lifemanager.escalator.timers.TimerNotifications.show(context, alarm)
        else EscalationNotifications.show(context, alarm, stage)
    }
    override fun dismiss(alarm: StoredAlarm) {
        if (alarm.directive.timerSeconds != null) ai.lifemanager.escalator.timers.TimerNotifications.dismiss(context, alarm)
        else EscalationNotifications.dismiss(context, alarm)
    }

    private fun triggerIntent(alarm: StoredAlarm, stage: StoredAlarm.Stage) = Intent(context, EscalationAlarmReceiver::class.java)
        .setAction(EscalationAlarmScheduler.ACTION_TRIGGER_ESCALATION)
        .setData(identity(alarm, stage, "trigger"))
        .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
        .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation)
        .putExtra(EscalationAlarmScheduler.EXTRA_STAGE, stage.index)

    companion object {
        fun identity(alarm: StoredAlarm, stage: StoredAlarm.Stage, purpose: String): Uri = Uri.Builder()
            .scheme("assistant-alarm").authority(purpose).appendPath(alarm.taskId).appendPath(alarm.generation)
            .appendPath(stage.index.toString()).build()
    }
}

package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.AndroidAlarmPlatform
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.StoredAlarm
import android.Manifest
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

object TimerNotifications {
    const val ALERT_ID = 2001
    const val FOREGROUND_ID = 2002
    private const val ALERT_CHANNEL = "countdown-finished-v1"
    private const val PLAYBACK_CHANNEL = "countdown-playback-v1"
    private const val GROUP = "countdown-timers"

    fun show(context: Context, alarm: StoredAlarm) {
        require(alarm.directive.timerSeconds != null)
        val manager = context.getSystemService(NotificationManager::class.java)!!
        check(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled()) { "Notifications are not permitted" }
        channels(manager)
        val stop = PendingIntent.getBroadcast(context, 0,
            Intent(context, TimerStopReceiver::class.java).setAction(TimerStopReceiver.ACTION_STOP)
                .setData(AndroidAlarmPlatform.identity(alarm, alarm.stages().first(), "stop-timer"))
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
                .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, ALERT_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Таймер завершён").setContentText(label(alarm))
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open(context, alarm)).setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true)
            .setGroup(GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .addAction(Notification.Action.Builder(null, "Остановить сигнал", stop).build()).build()
        manager.notify(alarm.taskId, ALERT_ID, notification)
        try { context.startForegroundService(Intent(context, TimerRingingService::class.java)) }
        catch (_: RuntimeException) { TimerPlayback.unavailable() }
    }

    fun dismiss(context: Context, alarm: StoredAlarm) {
        dismissIdentity(context, alarm.taskId, alarm.generation)
    }

    internal fun dismissIdentity(context: Context, task: String, generation: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(task, ALERT_ID)
        TimerPlayback.stop(generation)
    }

    fun foreground(context: Context, alarms: List<StoredAlarm> = emptyList()): Notification {
        channels(context.getSystemService(NotificationManager::class.java)!!)
        return Notification.Builder(context, PLAYBACK_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (alarms.size > 1) "Завершено таймеров: ${alarms.size}" else "Сигнал таймера")
            .setContentText(alarms.firstOrNull()?.let(::label) ?: "Остановить сигнал можно в уведомлении таймера")
            .setOngoing(true).setOnlyAlertOnce(true).setGroup(GROUP).setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).apply {
                alarms.firstOrNull()?.let { setContentIntent(open(context, it)) }
            }.build()
    }

    fun open(context: Context, alarm: StoredAlarm): PendingIntent {
        val intent = Intent(context, TimerExpiryActivity::class.java)
            .setData(AndroidAlarmPlatform.identity(alarm, alarm.stages().first(), "view-timer"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
            .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation)
        val options = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.makeBasic()
            .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
            else if (Build.VERSION.SDK_INT >= 35) ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE, options)
    }

    fun label(alarm: StoredAlarm): String = alarm.directive.ttsKickScript.removePrefix("Таймер завершён: ").ifBlank { "Таймер" }

    private fun channels(manager: NotificationManager) {
        manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Завершённые таймеры", NotificationManager.IMPORTANCE_HIGH)
            .apply { setSound(null, null); enableVibration(false) })
        manager.createNotificationChannel(NotificationChannel(PLAYBACK_CHANNEL, "Сигнал таймера", NotificationManager.IMPORTANCE_LOW)
            .apply { setSound(null, null); enableVibration(false) })
    }
}

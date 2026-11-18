package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.EscalationLevel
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
import android.util.Log

internal object EscalationNotifications {
    private const val SOFT_CHANNEL = "task_reminders_v3"
    private const val BRIEFING_CHANNEL = "task_briefing_v1"
    private const val URGENT_CHANNEL = "task_intervention_v2"
    private const val PLAYBACK_CHANNEL = "alarm_playback_v2"
    private const val ALERT_ID = 1
    const val PLAYBACK_ID = 9901

    fun show(context: Context, alarm: StoredAlarm, stage: StoredAlarm.Stage) {
        val notifications = context.getSystemService(NotificationManager::class.java)!!
        check(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            notifications.areNotificationsEnabled()) { "Notifications are not permitted" }
        channels(notifications)
        val audioExists = AlarmAudioFiles(context).file(alarm)?.isFile == true
        val playbackKey = "${alarm.generation}:${stage.index}"
        val launch = Intent(context, FullScreenLockActivity::class.java)
            .setData(AndroidAlarmPlatform.identity(alarm, stage, "view"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
            .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation)
            .putExtra(EscalationAlarmScheduler.EXTRA_STAGE, stage.index)
            .putExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL, when (stage.level) {
                EscalationLevel.SOFT_PUSH -> "soft_push"
                EscalationLevel.VOICE_NAG -> "voice_nag"
                EscalationLevel.FULLSCREEN_LOCK -> "fullscreen_lock"
            })
            .putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, script(alarm, stage))
            .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, alarm.directive.autoOpenLiveMic)
            .putExtra(EscalationAlarmScheduler.EXTRA_PLAYBACK_KEY, if (audioExists) playbackKey else null)
            .putExtra(EscalationAlarmScheduler.EXTRA_TASK_CATEGORY, alarm.directive.category)
            .putExtra(EscalationAlarmScheduler.EXTRA_DURATION_MIN, alarm.directive.durationMin)
            .putExtra(EscalationAlarmScheduler.EXTRA_HAS_DEADLINE, alarm.directive.hasDeadline)
            .putExtra(EscalationAlarmScheduler.EXTRA_TASK_STATUS, alarm.directive.taskStatus)
        val options = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.makeBasic()
            .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
            else if (Build.VERSION.SDK_INT >= 35) ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
        val pending = PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE, options)
        val fullScreenLock = stage.level == EscalationLevel.FULLSCREEN_LOCK
        val urgent = stage.level != EscalationLevel.SOFT_PUSH
        val isCheckIn = alarm.directive.taskStatus.equals("in_progress", ignoreCase = true)
        val builder = Notification.Builder(context, if (urgent) URGENT_CHANNEL else SOFT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(
                when {
                    isCheckIn -> "Проверка выполнения задачи"
                    fullScreenLock -> "Критично: пора заняться задачей"
                    urgent -> "Мягкое напоминание: пора начать"
                    else -> "Напоминание о задаче"
                }
            )
            .setContentText(script(alarm, stage)).setStyle(Notification.BigTextStyle().bigText(script(alarm, stage)))
            .setCategory(if (fullScreenLock) Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending).setOngoing(fullScreenLock).setAutoCancel(!fullScreenLock)
        if (fullScreenLock && notifications.canUseFullScreenIntent()) builder.setFullScreenIntent(pending, true)
        if (audioExists) EscalationPlayback.begin(playbackKey)
        try {
            // System notification delivery decides whether a full-screen activity may open.
            notifications.notify(alarm.taskId, ALERT_ID, builder.build())
            if (fullScreenLock) {
                try {
                    context.startActivity(launch, options)
                } catch (e: RuntimeException) {
                    Log.w("Escalation", "Direct full-screen launch blocked; notification remains active", e)
                }
            }
            if (audioExists) {
                try {
                    context.startForegroundService(Intent(context, EscalationForegroundService::class.java)
                        .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
                        .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation)
                        .putExtra(EscalationAlarmScheduler.EXTRA_STAGE, stage.index)
                        .putExtra(EscalationAlarmScheduler.EXTRA_PLAYBACK_KEY, playbackKey))
                } catch (_: RuntimeException) {
                    EscalationPlayback.finish(playbackKey)
                    Log.w("Escalation", "Audio playback could not start; task notification remains available")
                }
            }
        } catch (error: Exception) {
            EscalationPlayback.finish(playbackKey)
            throw error
        }
    }

    fun dismiss(context: Context, alarm: StoredAlarm) {
        context.getSystemService(NotificationManager::class.java)?.cancel(alarm.taskId, ALERT_ID)
        EscalationPlayback.finishGeneration(alarm.generation)
    }

    fun dismissByTaskId(context: Context, taskId: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(taskId, ALERT_ID)
    }

    fun showBriefingNudge(context: Context, spokenBriefing: String) {
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !notifications.areNotificationsEnabled()
        ) {
            return
        }
        channels(notifications)
        val notification = Notification.Builder(context, BRIEFING_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Сводка секретаря")
            .setContentText(spokenBriefing)
            .setStyle(Notification.BigTextStyle().bigText(spokenBriefing))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        notifications.notify("daily_briefing", ALERT_ID, notification)
    }

    fun playbackNotification(context: Context): Notification {
        channels(context.getSystemService(NotificationManager::class.java)!!)
        return Notification.Builder(context, PLAYBACK_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Озвучивание напоминания").setOngoing(true).build()
    }

    private fun channels(manager: NotificationManager) {
        manager.createNotificationChannel(NotificationChannel(SOFT_CHANNEL, "Напоминания о задачах", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(BRIEFING_CHANNEL, "Сводки расписания", NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel(URGENT_CHANNEL, "Важные напоминания", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(PLAYBACK_CHANNEL, "Озвучивание напоминаний", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
    }

    private fun script(alarm: StoredAlarm, stage: StoredAlarm.Stage): String =
        if (stage.index > 0) "Прошло 10 минут. ${alarm.directive.ttsKickScript}" else alarm.directive.ttsKickScript
}

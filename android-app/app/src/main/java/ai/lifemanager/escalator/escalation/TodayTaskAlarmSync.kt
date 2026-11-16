package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.MainActivity
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import kotlin.math.abs

/**
 * Keeps local AlarmManager reminders aligned with server Today tasks (including delegated study tasks)
 * and surfaces a single notification when a background homework draft becomes ready.
 */
object TodayTaskAlarmSync {
    private const val PREFS_NAME = "homework_ready_notified_v1"
    private const val REMINDER_CHANNEL = "task_reminders_v2"
    private const val READY_NOTIFICATION_ID = 4201
    private val ACTIVE_STATUSES = setOf("pending", "in_progress", "snoozed", "delegated")

    suspend fun sync(context: Context, tasks: List<TodayTaskItem>, nowMs: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            for (task in tasks) {
                if (task.status !in ACTIVE_STATUSES) continue
                val triggerEpochMs = runCatching {
                    OffsetDateTime.parse(task.scheduledAtLocalIso).toInstant().toEpochMilli()
                }.getOrNull()
                if (triggerEpochMs != null && triggerEpochMs > nowMs) {
                    val existing = EscalationAlarmScheduler.current(appContext, task.id)
                    val hasDeadline = task.deadlineLocalIso != null
                    val matchesExisting = existing != null &&
                        abs(existing.directive.triggerAtEpochMs - triggerEpochMs) <= 60_000L &&
                        existing.directive.escalationLevel == task.escalationLevel &&
                        existing.directive.durationMin == task.durationMin &&
                        existing.directive.hasDeadline == hasDeadline &&
                        existing.directive.taskStatus == task.status
                    if (!matchesExisting) {
                        val kickScript = when {
                            task.status == "in_progress" ->
                                "Проверка выполнения: удалось закончить «${task.title}»?"
                            task.delegatableToAi ->
                                "Пора проверить черновик и доделать: ${task.title}"
                            else ->
                                "Пора: ${task.title}"
                        }
                        EscalationAlarmScheduler.scheduleFromDirective(
                            appContext,
                            AndroidAlarmDirective(
                                taskId = task.id,
                                triggerAtEpochMs = triggerEpochMs,
                                escalationLevel = task.escalationLevel,
                                ttsKickScript = kickScript,
                                autoOpenLiveMic = true,
                                category = task.category,
                                durationMin = task.durationMin,
                                hasDeadline = hasDeadline,
                                taskStatus = task.status
                            )
                        )
                    }
                }
                if (task.homeworkReady && !prefs.getBoolean(task.id, false)) {
                    postDraftReadyNotification(appContext, task)
                    prefs.edit().putBoolean(task.id, true).apply()
                }
            }
        }

    private fun postDraftReadyNotification(context: Context, task: TodayTaskItem) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        if (!notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(
            NotificationChannel(REMINDER_CHANNEL, "Напоминания о задачах", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val openIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, REMINDER_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Черновик готов: ${task.title}")
            .setContentText("Откройте «Задачи», чтобы проверить и сдать к дедлайну.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        notifications.notify(task.id, READY_NOTIFICATION_ID, notification)
    }
}

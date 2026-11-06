@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*
import org.json.JSONObject

// =============================================================================
// 3. FOREGROUND ESCALATION SERVICE
//    Fires High-Priority Notification with `FullScreenIntent` & Plays TTS Kick
// =============================================================================

class EscalationForegroundService : Service() {

    private var mediaPlayer: MediaPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    companion object {
        private const val CHANNEL_ID = "proactive_escalation_lock_channel"
        private const val NOTIFICATION_ID = 9901
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val taskId = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID) ?: "unknown"
        val escalationLevel = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL) ?: "voice_nag"
        val ttsKickScript = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT)
            ?: "Хорош сливаться! Время спринта."
        val ttsAudioPath = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_AUDIO_PATH)
        val autoOpenMic = intent?.getBooleanExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, true) ?: true

        createHighPriorityChannel()

        val fullScreenIntent = Intent(this, FullScreenLockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, taskId)
            putExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL, escalationLevel)
            putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, ttsKickScript)
            putExtra(EscalationAlarmScheduler.EXTRA_TTS_AUDIO_PATH, ttsAudioPath)
            putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, autoOpenMic)
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            taskId.hashCode(),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("ПИНОК ПОД ЗАД • ${escalationLevel.uppercase()}")
            .setContentText(ttsKickScript)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // If level is `voice_nag` or `fullscreen_lock`, immediately launch FullScreenLockActivity
        // and auto-escalate if user ignores `soft_push` for 10 minutes
        if (escalationLevel == "soft_push") {
            scheduleTenMinuteAutoEscalation(taskId, ttsKickScript)
        } else {
            startActivity(fullScreenIntent)
        }

        return START_STICKY
    }

    private fun scheduleTenMinuteAutoEscalation(taskId: String, ttsKickScript: String) {
        serviceScope.launch {
            delay(10 * 60 * 1000L) // 10 minutes ignored -> escalate to Level 2 (`voice_nag` FullScreenIntent)
            val escalatedJson = JSONObject().apply {
                put("task_id", taskId)
                put("trigger_at_epoch_ms", System.currentTimeMillis() + 1000L)
                put("escalation_level", "voice_nag")
                put("tts_kick_script", "Прошло 10 минут, ты проигнорил пуш. $ttsKickScript")
                put("auto_open_live_mic", true)
            }
            EscalationAlarmScheduler.scheduleFromJson(applicationContext, escalatedJson)
            stopSelf()
        }
    }

    private fun createHighPriorityChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Escalation FullScreen Lock",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Un-swipeable FullScreenIntent intervention for critical tasks"
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaPlayer?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

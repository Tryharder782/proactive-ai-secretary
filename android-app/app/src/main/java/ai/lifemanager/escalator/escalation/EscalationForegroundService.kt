@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =============================================================================
// 3. FOREGROUND ESCALATION SERVICE
//    Fires High-Priority Notification with `FullScreenIntent` & Plays TTS Kick
//    Notification delivery now lives in EscalationNotifications; this service owns bounded playback only.
// =============================================================================

class EscalationForegroundService : Service() {
    private var mediaPlayer: MediaPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var playbackJob: Job? = null
    private var playbackKey: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        releasePlayback()
        val taskId = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID)
        val generation = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION)
        val stageIndex = intent?.getIntExtra(EscalationAlarmScheduler.EXTRA_STAGE, -1) ?: -1
        val key = intent?.getStringExtra(EscalationAlarmScheduler.EXTRA_PLAYBACK_KEY)
        if (taskId == null || generation == null || key != "$generation:$stageIndex") {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        playbackKey = key
        try {
            startForeground(EscalationNotifications.PLAYBACK_ID, EscalationNotifications.playbackNotification(this),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (_: RuntimeException) {
            finishPlayback(startId)
            return START_NOT_STICKY
        }
        playbackJob = serviceScope.launch {
            try {
                val accepted = EscalationAlarmScheduler.ifCurrent(applicationContext, taskId, generation) { alarm ->
                    withContext(Dispatchers.Main.immediate) {
                        val audio = AlarmAudioFiles(applicationContext).file(alarm)
                        if (audio?.isFile != true) {
                            finishPlayback(startId)
                            return@withContext
                        }
                        val player = MediaPlayer()
                        mediaPlayer = player
                        player.apply {
                            setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            setDataSource(audio.absolutePath)
                            setOnPreparedListener { if (mediaPlayer === it) it.start() }
                            setOnCompletionListener { if (mediaPlayer === it) finishPlayback(startId) }
                            setOnErrorListener { player, _, _ ->
                                if (mediaPlayer === player) finishPlayback(startId)
                                true
                            }
                            prepareAsync()
                        }
                    }
                }
                if (!accepted) { finishPlayback(startId); return@launch }
                // Only a bounded playback watchdog; escalation deadlines are separate persisted alarms.
                val deadline = android.os.SystemClock.elapsedRealtime() + 45_000
                while (isActive && playbackKey == key && android.os.SystemClock.elapsedRealtime() < deadline) {
                    delay(250)
                    if (EscalationAlarmScheduler.current(applicationContext, taskId)?.generation != generation ||
                        key !in EscalationPlayback.active.value) break
                }
                if (playbackKey == key) finishPlayback(startId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (playbackKey == key) finishPlayback(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun releasePlayback() {
        playbackJob?.cancel()
        playbackJob = null
        mediaPlayer?.release()
        mediaPlayer = null
        playbackKey?.let(EscalationPlayback::finish)
        playbackKey = null
    }

    private fun finishPlayback(startId: Int) {
        releasePlayback()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
    }

    override fun onDestroy() {
        releasePlayback()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

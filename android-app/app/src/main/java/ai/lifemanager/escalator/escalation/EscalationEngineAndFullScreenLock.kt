@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.BuildConfig

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Base64
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.lifemanager.escalator.voice.BackendOrchestratorRestClient
import ai.lifemanager.escalator.voice.GeminiLiveAudioClient
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

// =============================================================================
// 1. EXACT ALARM SCHEDULER (`AlarmManager.setExactAndAllowWhileIdle` / AlarmClock)
//    Arms the 3-stage Escalation Engine ("Пинок под зад") on Android 17
// =============================================================================

object EscalationAlarmScheduler {
    const val ACTION_TRIGGER_ESCALATION = "ai.lifemanager.escalator.ACTION_TRIGGER_ESCALATION"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_ESCALATION_LEVEL = "extra_escalation_level"
    const val EXTRA_TTS_KICK_SCRIPT = "extra_tts_kick_script"
    const val EXTRA_TTS_AUDIO_PATH = "extra_tts_audio_path"
    const val EXTRA_AUTO_OPEN_MIC = "extra_auto_open_mic"

    fun scheduleFromJson(context: Context, directiveJson: JSONObject) {
        val taskId = directiveJson.optString("task_id")
        val triggerAtMs = directiveJson.optLong("trigger_at_epoch_ms")
        val escalationLevel = directiveJson.optString("escalation_level", "voice_nag")
        val ttsKickScript = directiveJson.optString(
            "tts_kick_script",
            "Слышь, время вышло. Запускаем спринт сейчас или опять в 4 утра страдать будешь?"
        )
        val ttsBase64 = directiveJson.optString("tts_audio_base64", "")
        val autoOpenMic = directiveJson.optBoolean("auto_open_live_mic", true)

        // Cache pre-synthesized `gemini-3.8-flash-tts` audio locally so alarm fires offline/instantly
        var cachedAudioPath: String? = null
        if (ttsBase64.isNotEmpty()) {
            runCatching {
                val audioBytes = Base64.decode(ttsBase64, Base64.DEFAULT)
                val outFile = File(context.cacheDir, "tts_kick_$taskId.wav")
                FileOutputStream(outFile).use { it.write(audioBytes) }
                cachedAudioPath = outFile.absolutePath
            }
        }

        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        val intent = Intent(context, EscalationAlarmReceiver::class.java).apply {
            action = ACTION_TRIGGER_ESCALATION
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_ESCALATION_LEVEL, escalationLevel)
            putExtra(EXTRA_TTS_KICK_SCRIPT, ttsKickScript)
            putExtra(EXTRA_TTS_AUDIO_PATH, cachedAudioPath)
            putExtra(EXTRA_AUTO_OPEN_MIC, autoOpenMic)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // For `fullscreen_lock`, use setAlarmClock to guarantee Doze bypass & priority wakeup
        if (escalationLevel == "fullscreen_lock") {
            val showIntent = Intent(context, FullScreenLockActivity::class.java)
            val showPending = PendingIntent.getActivity(
                context,
                taskId.hashCode(),
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMs, showPending)
            alarmManager.setAlarmClock(clockInfo, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMs,
                pendingIntent
            )
        }
    }
}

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

// =============================================================================
// 4. UN-SWIPEABLE FULLSCREEN INTERVENTION ACTIVITY (`FullScreenLockActivity`)
//    Intercepts screen over games/YouTube, plays TTS kick, opens `gemini-3.8-live`
// =============================================================================

class FullScreenLockActivity : ComponentActivity() {

    private var liveAudioClient: GeminiLiveAudioClient? = null
    private var mediaPlayer: MediaPlayer? = null
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val aiTranscriptState = mutableStateOf("")
    private val isLiveNegotiatingState = mutableStateOf(false)
    private val subagentQuestionState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Force screen wakeup and display over Keyguard / active games
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        )
        getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)

        // Block hardware Back gesture — user CANNOT dismiss without starting sprint or negotiating via voice
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                aiTranscriptState.value = "Смахнуть не выйдет. Либо запускаем спринт, либо объясняй голосом, почему сливаешься."
                triggerAggressiveVibration()
            }
        })

        val taskId = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID) ?: "unknown"
        val escalationLevel = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL) ?: "fullscreen_lock"
        val ttsKickScript = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT)
            ?: "Слышь, тест сам себя не сдаст. Потратим 45 минут сейчас или опять в 4 утра страдать будешь?"
        val ttsAudioPath = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_AUDIO_PATH)
        val autoOpenMic = intent.getBooleanExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, true)

        aiTranscriptState.value = ttsKickScript
        triggerAggressiveVibration()

        // Play pre-cached `gemini-3.8-flash-tts` audio kick over ALARM stream, then auto-open `gemini-3.8-live` mic
        playTtsKickAndStartLiveStream(
            ttsAudioPath = ttsAudioPath,
            autoOpenMic = autoOpenMic,
            taskId = taskId
        )

        setContent {
            FullScreenEscalationLockScreen(
                escalationLevel = escalationLevel,
                aiMessage = aiTranscriptState.value,
                isLiveMicOpen = isLiveNegotiatingState.value,
                subagentQuestion = subagentQuestionState.value,
                onStartFullSprint = {
                    startStudySubagentSprint(taskId = taskId, mode = "express_exam_prep", minutes = 45)
                },
                onStartFallbackBlitz = {
                    startStudySubagentSprint(taskId = taskId, mode = "fallback_15m_blitz", minutes = 15)
                },
                onToggleLiveVoiceBargain = {
                    if (isLiveNegotiatingState.value) {
                        liveAudioClient?.stopFullDuplexStream()
                        isLiveNegotiatingState.value = false
                    } else {
                        startBidirectionalVoiceNegotiation()
                    }
                }
            )
        }
    }

    private fun playTtsKickAndStartLiveStream(
        ttsAudioPath: String?,
        autoOpenMic: Boolean,
        taskId: String
    ) {
        // Boost alarm volume to at least 70% so user can't mute the kick while gaming
        val audioManager = getSystemService(AudioManager::class.java)
        audioManager?.let { am ->
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val curVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            if (curVol < (maxVol * 0.7).toInt()) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, (maxVol * 0.7).toInt(), 0)
            }
        }

        if (!ttsAudioPath.isNullOrEmpty() && File(ttsAudioPath).exists()) {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(ttsAudioPath)
                setOnCompletionListener {
                    if (autoOpenMic) startBidirectionalVoiceNegotiation()
                }
                prepare()
                start()
            }
        } else if (autoOpenMic) {
            startBidirectionalVoiceNegotiation()
        }
    }

    private fun startBidirectionalVoiceNegotiation() {
        isLiveNegotiatingState.value = true
        liveAudioClient = GeminiLiveAudioClient(
            backendWsUrl = "wss://api.lifemanager.ai",
            deviceToken = BuildConfig.DEVICE_API_TOKEN,
            onTranscriptUpdate = { text -> aiTranscriptState.value = text },
            onToolCallExecuted = { toolName, args ->
                when (toolName) {
                    "reschedule_task", "sync_android_alarm_state" -> {
                        if (toolName == "sync_android_alarm_state") {
                            EscalationAlarmScheduler.scheduleFromJson(applicationContext, args)
                        }
                        // User successfully negotiated a snooze with fallback_action -> release screen lock
                        releaseLockAndFinish()
                    }
                    "spawn_study_subagent" -> {
                        subagentQuestionState.value = args.optString("opening_question", "Спринт запущен!")
                    }
                }
            }
        ).also { it.startFullDuplexStream() }
    }

    private fun startStudySubagentSprint(taskId: String, mode: String, minutes: Int) {
        liveAudioClient?.stopFullDuplexStream()
        isLiveNegotiatingState.value = false

        val restClient = BackendOrchestratorRestClient(
            baseUrl = "https://api.lifemanager.ai",
            deviceToken = BuildConfig.DEVICE_API_TOKEN
        )

        activityScope.launch {
            aiTranscriptState.value = "Поднимаю изолированную сессию gemini-4-argon ($minutes мин, режим $mode)..."
            val resp = restClient.sendVoiceTurn(
                context = applicationContext,
                transcript = "Начинаем подготовку по задаче $taskId, режим $mode на $minutes минут.",
                triggerSource = "alarm_negotiation"
            )
            val subagentObj = resp.optJSONObject("subagent_session")
            if (subagentObj != null) {
                subagentQuestionState.value = subagentObj.optString("opening_question")
            } else {
                aiTranscriptState.value = resp.optString("spoken_reply", "Спринт активирован.")
            }
        }
    }

    private fun triggerAggressiveVibration() {
        val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        val timings = longArrayOf(0, 400, 200, 600, 200, 800)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    private fun releaseLockAndFinish() {
        liveAudioClient?.stopFullDuplexStream()
        stopService(Intent(this, EscalationForegroundService::class.java))
        finish()
    }

    override fun onDestroy() {
        activityScope.cancel()
        liveAudioClient?.stopFullDuplexStream()
        mediaPlayer?.release()
        super.onDestroy()
    }
}

// =============================================================================
// 5. JETPACK COMPOSE UI FOR `FullScreenLockActivity`
// =============================================================================

@Composable
fun FullScreenEscalationLockScreen(
    escalationLevel: String,
    aiMessage: String,
    isLiveMicOpen: Boolean,
    subagentQuestion: String?,
    onStartFullSprint: () -> Unit,
    onStartFallbackBlitz: () -> Unit,
    onToggleLiveVoiceBargain: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0B0C10)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Warning Banner
            Surface(
                color = Color(0xFF3B1219),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp)
                    .border(1.dp, Color(0xFFFF453A), RoundedCornerShape(12.dp))
            ) {
                Text(
                    text = "ПЕРЕХВАТ ЭКРАНА • УРОВЕНЬ: ${escalationLevel.uppercase()}",
                    color = Color(0xFFFF453A),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 16.dp)
                )
            }

            // Center Confrontation Card or Active `gemini-4-argon` Subagent Prompt
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = if (subagentQuestion != null) "СУБАГЕНТ GEMINI-4-ARGON (ЧИСТЫЙ КОНТЕКСТ)" else "ОРКЕСТРАТОР ЖИЗНИ",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = subagentQuestion ?: aiMessage,
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    lineHeight = 30.sp
                )

                Spacer(modifier = Modifier.height(24.dp))

                if (isLiveMicOpen) {
                    Surface(
                        color = Color(0xFF1E293B),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            text = "Микрофон открыт (gemini-3.8-live) — говори прямо сейчас",
                            color = Color(0xFF38BDF8),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Bottom Action Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onStartFullSprint,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                ) {
                    Text(
                        text = "Начать полный спринт (45 мин • Парето 20/80)",
                        color = Color.Black,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                FilledTonalButton(
                    onClick = onStartFallbackBlitz,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = "Я без сил: пройти 15-минутный Fallback-блиц",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onToggleLiveVoiceBargain,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    Text(
                        text = if (isLiveMicOpen) "Остановить голосовой стрим" else "Договориться о переносе голосом",
                        color = Color(0xFFE2E8F0),
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

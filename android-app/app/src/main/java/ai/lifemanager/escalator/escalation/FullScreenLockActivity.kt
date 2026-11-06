@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.ui.FullScreenEscalationLockScreen
import ai.lifemanager.escalator.live.GeminiLiveAudioClient
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.messageWithWarning
import ai.lifemanager.escalator.net.userMessage
import ai.lifemanager.escalator.R
import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File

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
    private var currentTaskId = "unknown"
    private var pendingKickPath: String? = null
    private var autoOpenMicrophone = false
    private var voiceStartJob: Job? = null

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
        currentTaskId = taskId
        pendingKickPath = ttsAudioPath
        autoOpenMicrophone = autoOpenMic

        aiTranscriptState.value = ttsKickScript
        triggerAggressiveVibration()

        // Play pre-cached `gemini-3.8-flash-tts` audio kick over ALARM stream, then auto-open `gemini-3.8-live` mic
        // Start only after onResume, when while-in-use microphone permission is usable.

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

    override fun onResume() {
        super.onResume()
        voiceStartJob = activityScope.launch {
            lifecycle.withResumed {
                playTtsKickAndStartLiveStream(pendingKickPath, autoOpenMicrophone, currentTaskId)
            }
        }
    }

    override fun onPause() {
        voiceStartJob?.cancel()
        liveAudioClient?.stopFullDuplexStream()
        liveAudioClient = null
        isLiveNegotiatingState.value = false
        mediaPlayer?.release()
        mediaPlayer = null
        super.onPause()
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

        val playbackKey = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_PLAYBACK_KEY)
        if (playbackKey != null) {
            if (autoOpenMic) voiceStartJob = activityScope.launch {
                EscalationPlayback.active.first { playbackKey !in it }
                startBidirectionalVoiceNegotiation()
            }
        } else if (!ttsAudioPath.isNullOrEmpty() && File(ttsAudioPath).exists()) {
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
        if (isLiveNegotiatingState.value) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            aiTranscriptState.value = getString(R.string.alarm_microphone_permission_needed)
            return
        }
        isLiveNegotiatingState.value = true
        liveAudioClient = GeminiLiveAudioClient(
            backendWsUrl = AppConfig.backendWsUrl,
            deviceToken = AppConfig.deviceApiToken,
            onTranscriptUpdate = { text -> aiTranscriptState.value = text },
            onToolCallExecuted = { toolName, args ->
                when (toolName) {
                    "reschedule_task", "sync_android_alarm_state" -> {
                        activityScope.launch {
                            try {
                                if (toolName == "sync_android_alarm_state") {
                                    EscalationAlarmScheduler.scheduleFromJson(applicationContext, args)
                                }
                                // User successfully negotiated a snooze with fallback_action -> release screen lock
                                releaseLockAndFinish()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                aiTranscriptState.value = getString(R.string.setup_alarm_recovery_failed)
                            }
                        }
                    }
                    "spawn_study_subagent" -> {
                        subagentQuestionState.value = args.optString("opening_question", "Спринт запущен!")
                    }
                }
            }
        ).also { it.startFullDuplexStream() }
    }

    private fun startStudySubagentSprint(taskId: String, mode: String, minutes: Int) {
        autoOpenMicrophone = false
        voiceStartJob?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        liveAudioClient?.stopFullDuplexStream()
        isLiveNegotiatingState.value = false

        val restClient = BackendOrchestratorRestClient(
            baseUrl = AppConfig.backendBaseUrl,
            deviceToken = AppConfig.deviceApiToken
        )

        activityScope.launch {
            subagentQuestionState.value = null
            aiTranscriptState.value = "Поднимаю изолированную сессию gemini-4-argon ($minutes мин, режим $mode)..."
            val resp = AndroidVoiceTurnClient.send(
                context = applicationContext,
                client = restClient,
                transcript = "Начинаем подготовку по задаче $taskId, режим $mode на $minutes минут.",
                triggerSource = TriggerSource.ALARM_NEGOTIATION
            )
            aiTranscriptState.value = resp.userMessage()
            if (resp is BackendResult.Success) {
                subagentQuestionState.value = resp.value.subagentSession?.let {
                    resp.messageWithWarning(it.openingQuestion)
                }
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
        activityScope.launch {
            try {
                intent.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION)?.let { generation ->
                    EscalationAlarmScheduler.cancel(applicationContext, currentTaskId, generation)
                }
                liveAudioClient?.stopFullDuplexStream()
                stopService(Intent(this@FullScreenLockActivity, EscalationForegroundService::class.java))
                finish()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                aiTranscriptState.value = getString(R.string.setup_alarm_recovery_failed)
            }
        }
    }

    override fun onDestroy() {
        activityScope.cancel()
        liveAudioClient?.stopFullDuplexStream()
        mediaPlayer?.release()
        super.onDestroy()
    }
}

@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.escalation.ui.FullScreenEscalationLockScreen
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.study.StudySprintState
import ai.lifemanager.escalator.study.StudySprintViewModel
import ai.lifemanager.escalator.study.ui.StudySprintScreen
import ai.lifemanager.escalator.R
import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.RecognizerIntent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.withResumed
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import java.io.File

// =============================================================================
// 4. UN-SWIPEABLE FULLSCREEN INTERVENTION ACTIVITY (`FullScreenLockActivity`)
//    Intercepts screen over games/YouTube, plays TTS kick, opens `gemini-3.8-live`
// =============================================================================

class FullScreenLockActivity : ComponentActivity() {

    private var liveAudioClient: LiveConnection? = null
    private var mediaPlayer: MediaPlayer? = null
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val aiTranscriptState = mutableStateOf("")
    private val isLiveNegotiatingState = mutableStateOf(false)
    private lateinit var studyModel: StudySprintViewModel
    private var dictationSessionId: String? = null
    private val dictation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val session = studyModel.sprint.state.value.session
        if (session != null && session.subagentInteractionId == dictationSessionId) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull { it.isNotBlank() }
            if (result.resultCode == RESULT_OK && text != null) {
                val draft = studyModel.sprint.state.value.draft
                studyModel.sprint.edit(listOf(draft, text).filter { it.isNotBlank() }.joinToString("\n"))
            } else studyModel.sprint.showError("Диктовка отменена или речь не распознана. Можно ввести ответ текстом.")
        }
        dictationSessionId = null
    }
    private var currentTaskId = "unknown"
    private var pendingKickPath: String? = null
    private var autoOpenMicrophone = false
    private var voiceStartJob: Job? = null
    private val voiceState = mutableStateOf(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен"))
    private val voiceNotice = mutableStateOf<String?>(null)
    private val voiceToolFailed = mutableStateOf(false)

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
                if (::studyModel.isInitialized) studyModel.sprint.showError(
                    if (studyModel.sprint.state.value.session == null) aiTranscriptState.value
                    else "Сначала завершите спринт и получите подтверждённый отчёт.")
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
        val restored = savedInstanceState?.getString("study_sprint")?.let { value ->
            runCatching { BackendJson.format.decodeFromString<StudySprintState>(value) }.getOrNull()
        }?.takeIf { it.session == null || it.session.taskId == taskId } ?: StudySprintState()
        studyModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                StudySprintViewModel(applicationContext, restored) as T
        })[StudySprintViewModel::class.java]
        dictationSessionId = savedInstanceState?.getString("dictation_session")
        pendingKickPath = ttsAudioPath
        autoOpenMicrophone = autoOpenMic

        aiTranscriptState.value = ttsKickScript
        triggerAggressiveVibration()

        // Play pre-cached `gemini-3.8-flash-tts` audio kick over ALARM stream, then auto-open `gemini-3.8-live` mic
        // Start only after onResume, when while-in-use microphone permission is usable.

        setContent {
            val study by studyModel.sprint.state.collectAsState()
            if (study.session != null) {
                StudySprintScreen(study, studyModel.sprint::edit, { studyModel.submit() }, ::dictateStudyAnswer,
                    { studyModel.submit(finish = true) }, {
                        if (studyModel.sprint.state.value.report != null) releaseLockAndFinish()
                    })
            } else {
                FullScreenEscalationLockScreen(
                    escalationLevel = escalationLevel,
                    aiMessage = if (study.busy) "Запускаю подготовку…" else study.error ?: aiTranscriptState.value,
                    isLiveMicOpen = isLiveNegotiatingState.value,
                    subagentQuestion = null,
                    onStartFullSprint = {
                        startStudySubagentSprint(taskId = taskId, mode = "express_exam_prep", minutes = 45)
                    },
                    onStartFallbackBlitz = {
                        startStudySubagentSprint(taskId = taskId, mode = "fallback_15m_blitz", minutes = 15)
                    },
                    onToggleLiveVoiceBargain = {
                        voiceStartJob?.cancel()
                        if (voiceState.value.isRunning) {
                            liveAudioClient?.close()
                            isLiveNegotiatingState.value = false
                            voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
                        } else {
                            startBidirectionalVoiceNegotiation()
                        }
                    },
                    connectionMessage = listOfNotNull(voiceState.value.takeIf { it.phase != LiveConnectionState.Phase.STOPPED }?.message,
                        voiceNotice.value).joinToString("\n"),
                    isVoiceRequested = voiceState.value.isRunning,
                    voiceError = voiceState.value.phase == LiveConnectionState.Phase.ERROR || voiceToolFailed.value,
                    actionsEnabled = !study.busy
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        voiceStartJob = activityScope.launch {
            lifecycle.withResumed {
                if (studyModel.sprint.state.value.session == null && !studyModel.sprint.state.value.busy)
                    playTtsKickAndStartLiveStream(pendingKickPath, autoOpenMicrophone, currentTaskId)
            }
        }
    }

    override fun onPause() {
        voiceStartJob?.cancel()
        liveAudioClient?.close()
        liveAudioClient = null
        isLiveNegotiatingState.value = false
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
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
        if (voiceState.value.isRunning) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            aiTranscriptState.value = getString(R.string.alarm_microphone_permission_needed)
            voiceState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, getString(R.string.alarm_microphone_permission_needed))
            return
        }
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.CONNECTING, "Подключаю голосовую связь…")
        voiceNotice.value = null
        voiceToolFailed.value = false
        val allowed = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }
        liveAudioClient?.close()
        liveAudioClient = LiveConversation(applicationContext, currentTaskId,
            intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT) ?: "Пора вернуться к задаче.", allowed,
            onTranscript = { aiTranscriptState.value = it },
            onState = { voiceState.value = it; isLiveNegotiatingState.value = it.phase == LiveConnectionState.Phase.CONNECTED },
            onAction = { action ->
                voiceToolFailed.value = action is LiveToolAction.Rejected
                when (action) {
                    is LiveToolAction.Rescheduled -> {
                        voiceNotice.value = "Перенос подтверждён. Минимум: ${action.confirmation.fallbackAction}"
                        // User successfully negotiated a snooze with fallback_action -> release screen lock.
                        // LiveToolHandler has already persisted the server-confirmed replacement reminder.
                        releaseLockAndFinish()
                    }
                    is LiveToolAction.AlarmSynced -> voiceNotice.value = "Будильник сохранён. Для переноса требуется подтверждение сервера с минимальным действием."
                    is LiveToolAction.StudyStarted -> {
                        autoOpenMicrophone = false
                        voiceStartJob?.cancel()
                        liveAudioClient?.close()
                        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
                        isLiveNegotiatingState.value = false
                        studyModel.sprint.acceptSession(action.session)
                    }
                    is LiveToolAction.Rejected -> voiceNotice.value = action.message
                    is LiveToolAction.Other -> voiceNotice.value = "Команда подтверждена сервером"
                }
            }
        ).also {
            try { it.start() } catch (_: Exception) {
                it.close()
                voiceState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Подключитесь снова.")
            }
        }
    }

    private fun startStudySubagentSprint(taskId: String, mode: String, minutes: Int) {
        autoOpenMicrophone = false
        voiceStartJob?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        liveAudioClient?.close()
        isLiveNegotiatingState.value = false
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")

        studyModel.start(taskId, mode, minutes)
    }

    private fun dictateStudyAnswer() {
        val current = studyModel.sprint.state.value
        if (current.busy || current.report != null || current.session == null) return
        dictationSessionId = current.session.subagentInteractionId
        try {
            dictation.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Продиктуйте ответ преподавателю")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
        } catch (_: ActivityNotFoundException) {
            dictationSessionId = null
            studyModel.sprint.showError("Распознавание речи недоступно. Введите ответ текстом.")
        } catch (_: SecurityException) {
            dictationSessionId = null
            studyModel.sprint.showError("Нет доступа к распознаванию речи. Введите ответ текстом.")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("study_sprint", BackendJson.format.encodeToString(studyModel.sprint.state.value))
        outState.putString("dictation_session", dictationSessionId)
        super.onSaveInstanceState(outState)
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
                liveAudioClient?.close()
                stopService(Intent(this@FullScreenLockActivity, EscalationForegroundService::class.java))
                finish()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                aiTranscriptState.value = getString(R.string.setup_alarm_recovery_failed)
                studyModel.sprint.showError(aiTranscriptState.value)
            }
        }
    }

    override fun onDestroy() {
        activityScope.cancel()
        liveAudioClient?.close()
        mediaPlayer?.release()
        super.onDestroy()
    }
}

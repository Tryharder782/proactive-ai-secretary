@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.ui.FullScreenEscalationLockScreen
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveConversation
import ai.lifemanager.escalator.live.LiveToolAction
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import ai.lifemanager.escalator.study.StudySprintState
import ai.lifemanager.escalator.study.StudySprintViewModel
import ai.lifemanager.escalator.study.ui.StudySprintScreen
import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File

// =============================================================================
// 4. UN-SWIPEABLE FULLSCREEN INTERVENTION ACTIVITY (`FullScreenLockActivity`)
//    Intercepts screen over games/YouTube, plays TTS kick, opens `gemini-3.8-live`
// =============================================================================

class FullScreenLockActivity : ComponentActivity() {

    private var liveAudioClient: LiveConnection? = null
    private var mediaPlayer: MediaPlayer? = null
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val intentMutex = Mutex()
    private val initialAdmissionDeferred = CompletableDeferred<Unit>()

    private lateinit var queue: LockInterventionQueue
    private val activeInterventionState = mutableStateOf<LockIntervention?>(null)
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
    private var voiceStartJob: Job? = null
    private val voiceState = mutableStateOf(LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен"))
    private val voiceNotice = mutableStateOf<String?>(null)
    private val voiceToolFailed = mutableStateOf(false)
    private val actionBusyState = mutableStateOf(false)
    private var voiceWasRunningAtPause = false
    private var resumeVoiceOnNewIntent = false
    private var needsResumePlayback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ClientDiagnosticsReporter.init(applicationContext)
        ClientDiagnosticsReporter.installCrashHandler()

        val restoredQueue = savedInstanceState?.getString(STATE_INTERVENTION_QUEUE)?.let { value ->
            runCatching { BackendJson.format.decodeFromString<LockInterventionQueue.Snapshot>(value) }.getOrNull()
        }
        queue = LockInterventionQueue(restoredQueue)
        val initialCandidate = LockIntervention.fromIntent(intent)
        val initialHardLock = restoredQueue?.active?.isHardLock ?: initialCandidate?.isHardLock ?: true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateWindowLockBehavior(initialHardLock)

        // Block hardware Back gesture ONLY when hard lock or active study sprint requires server-confirmed resolution.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val active = activeInterventionState.value ?: initialCandidate
                val studyActive = ::studyModel.isInitialized && studyModel.sprint.state.value.session != null
                val hardLock = active?.isHardLock ?: true
                if (!studyActive && !hardLock) {
                    releaseLockAndFinish(cancelActiveAlarm = false)
                    return
                }
                aiTranscriptState.value = "Смахнуть не выйдет. Нажмите «Начал», перенесите задачу или объясните причину голосом."
                if (::studyModel.isInitialized) studyModel.sprint.showError(
                    if (studyModel.sprint.state.value.session == null) aiTranscriptState.value
                    else "Сначала завершите спринт и получите подтверждённый отчёт."
                )
                triggerAggressiveVibration()
            }
        })
        val expectedTaskId = restoredQueue?.active?.taskId ?: initialCandidate?.taskId
        val restoredStudy = savedInstanceState?.getString(STATE_STUDY_SPRINT)?.let { value ->
            runCatching { BackendJson.format.decodeFromString<StudySprintState>(value) }.getOrNull()
        }?.takeIf { it.session == null || it.session.taskId == expectedTaskId } ?: StudySprintState()
        studyModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                StudySprintViewModel(applicationContext, restoredStudy) as T
        })[StudySprintViewModel::class.java]
        dictationSessionId = savedInstanceState?.getString(STATE_DICTATION_SESSION)

        if (restoredQueue?.active != null) {
            activeInterventionState.value = restoredQueue.active
            aiTranscriptState.value = savedInstanceState.getString(STATE_AI_TRANSCRIPT)
                ?: restoredQueue.active.ttsKickScript
            voiceNotice.value = savedInstanceState.getString(STATE_VOICE_NOTICE)
            voiceToolFailed.value = savedInstanceState.getBoolean(STATE_VOICE_TOOL_FAILED, false)
            val shouldRecoverStudy = studyModel.consumeInitialRestoreNeeded()
            activityScope.launch {
                intentMutex.withLock {
                    try {
                        if (shouldRecoverStudy) {
                            syncRecoveredStudyForActiveLocked(restoredQueue.active)
                        }
                    } finally {
                        initialAdmissionDeferred.complete(Unit)
                    }
                }
            }
        } else {
            activityScope.launch {
                intentMutex.withLock {
                    try {
                        admitInitialIntentLocked(intent)
                    } finally {
                        initialAdmissionDeferred.complete(Unit)
                    }
                }
            }
        }

        // Play pre-cached `gemini-3.8-flash-tts` audio kick over ALARM stream, then auto-open `gemini-3.8-live` mic
        // Start only after onResume, when while-in-use microphone permission is usable.

        setContent {
            val active = activeInterventionState.value
            val study by studyModel.sprint.state.collectAsState()
            if (active == null) {
                return@setContent
            }
            if (study.session != null) {
                StudySprintScreen(
                    study,
                    studyModel.sprint::edit,
                    { studyModel.submit() },
                    ::dictateStudyAnswer,
                    { studyModel.submit(finish = true) },
                    { if (studyModel.sprint.state.value.report != null) releaseLockAndFinish(cancelActiveAlarm = true) },
                    { studyModel.recover(active.taskId, silentIfAbsent = false) }
                )
            } else {
                FullScreenEscalationLockScreen(
                    escalationLevel = active.escalationLevel,
                    aiMessage = if (study.busy) "Запускаю подготовку…" else study.error ?: aiTranscriptState.value,
                    isLiveMicOpen = isLiveNegotiatingState.value,
                    subagentQuestion = null,
                    onStartFullSprint = {
                        startStudySubagentSprint(
                            taskId = active.taskId,
                            mode = "express_exam_prep",
                            minutes = 45,
                            expectedGeneration = active.generation
                        )
                    },
                    onStartFallbackBlitz = {
                        startStudySubagentSprint(
                            taskId = active.taskId,
                            mode = "fallback_15m_blitz",
                            minutes = 15,
                            expectedGeneration = active.generation
                        )
                    },
                    onToggleLiveVoiceBargain = {
                        voiceStartJob?.cancel()
                        val activeClient = liveAudioClient
                        if (voiceState.value.isRunning && activeClient != null) {
                            activeClient.setMicrophoneEnabled(voiceState.value.inputPaused)
                        } else {
                            startBidirectionalVoiceNegotiation()
                        }
                    },
                    connectionMessage = listOfNotNull(
                        voiceState.value.takeIf { it.phase != LiveConnectionState.Phase.STOPPED }?.message,
                        voiceNotice.value
                    ).joinToString("\n"),
                    isVoiceRequested = voiceState.value.isRunning,
                    isMicEnabled = voiceState.value.isRunning && !voiceState.value.inputPaused,
                    voiceError = voiceState.value.phase == LiveConnectionState.Phase.ERROR || voiceToolFailed.value,
                    actionsEnabled = !study.busy,
                    taskCategory = active.taskCategory,
                    voiceTurnStage = voiceState.value.stage,
                    actionBusy = actionBusyState.value,
                    durationMin = active.durationMin,
                    hasDeadline = active.hasDeadline,
                    taskStatus = active.taskStatus,
                    onStartTask = { startCurrentTaskFromIntervention(checkInAfterMin = null) },
                    onDelayCheckIn = { minutes -> startCurrentTaskFromIntervention(checkInAfterMin = minutes) },
                    onSnooze15Min = { snoozeCurrentTask(15) },
                    onSnoozeCustomMinutes = if (!active.isHardLock || !active.isStudyExam) ::snoozeCurrentTask else null,
                    onMarkCompleted = ::completeCurrentTaskFromIntervention,
                    onDismissSoftReminder = if (!active.isHardLock) {
                        { releaseLockAndFinish(cancelActiveAlarm = false) }
                    } else null
                )
            }
        }
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        activityScope.launch {
            intentMutex.withLock {
                handleNewIntentLocked(intent)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        needsResumePlayback = true
        activityScope.launch {
            initialAdmissionDeferred.await()
            var activeForVerify: LockIntervention? = null
            intentMutex.withLock {
                if (!needsResumePlayback || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@withLock
                needsResumePlayback = false
                val reopen = resumeVoiceOnNewIntent
                resumeVoiceOnNewIntent = false
                voiceWasRunningAtPause = false
                scheduleResumePlaybackIfIdle(reopenVoiceOnly = reopen)
                val active = activeInterventionState.value
                val studyActive = ::studyModel.isInitialized && studyModel.sprint.state.value.session != null
                if (active != null && !studyActive && !actionBusyState.value) {
                    activeForVerify = active
                }
            }
            activeForVerify?.let { active ->
                activityScope.launch {
                    val client = BackendOrchestratorRestClient(
                        baseUrl = AppConfig.backendBaseUrl,
                        deviceToken = AppConfig.deviceApiToken
                    )
                    releaseIfClosedOnServer(
                        client = client,
                        taskId = active.taskId,
                        expectedGeneration = active.generation,
                        httpStatus = null
                    )
                }
            }
        }
    }

    override fun onPause() {
        needsResumePlayback = false
        voiceWasRunningAtPause = voiceState.value.isRunning
        stopVoiceAndMedia()
        super.onPause()
    }

    override fun onStop() {
        voiceWasRunningAtPause = false
        resumeVoiceOnNewIntent = false
        super.onStop()
    }

    private suspend fun admitInitialIntentLocked(initialIntent: Intent?) {
        if (queue.active != null) return
        val candidate = LockIntervention.fromIntent(initialIntent)
        val stored = candidate?.let { EscalationAlarmScheduler.current(applicationContext, it.taskId) }
        if (candidate != null && !candidate.requiresStoredAlarm && stored == null) {
            if (studyModel.recoverAndAwait(candidate.taskId, silentIfAbsent = true)) {
                val recoveredIntervention = candidate.copy(autoOpenMic = false)
                queue.admitRecoveredStudy(recoveredIntervention)
                applyActiveIntervention(recoveredIntervention, resetStudy = false, startPlaybackIfResumed = false)
                return
            }
            stopVoiceAndMedia()
            finish()
            return
        }
        if (candidate == null) {
            if (studyModel.recoverAndAwait(null, silentIfAbsent = true)) {
                val recoveredTaskId = studyModel.sprint.state.value.session?.taskId
                if (recoveredTaskId != null) {
                    val recoveredIntervention = LockIntervention(
                        taskId = recoveredTaskId,
                        generation = null,
                        stage = 0,
                        escalationLevel = "FULLSCREEN_LOCK",
                        ttsKickScript = "",
                        ttsAudioPath = null,
                        playbackKey = null,
                        autoOpenMic = false
                    )
                    queue.admitRecoveredStudy(recoveredIntervention)
                    applyActiveIntervention(recoveredIntervention, resetStudy = false, startPlaybackIfResumed = false)
                    return
                }
            }
            stopVoiceAndMedia()
            finish()
            return
        }
        if (queue.admitInitial(candidate, stored)) {
            val admitted = queue.active!!
            if (!candidate.requiresStoredAlarm && studyModel.recoverAndAwait(admitted.taskId, silentIfAbsent = true)) {
                admitted.generation?.let { gen ->
                    EscalationPlayback.finishGeneration(gen)
                    EscalationAlarmScheduler.cancel(applicationContext, admitted.taskId, gen)
                }
                val studyIntervention = admitted.copy(autoOpenMic = false)
                queue.replaceActive(studyIntervention)
                applyActiveIntervention(studyIntervention, resetStudy = false, startPlaybackIfResumed = false)
            } else {
                applyActiveIntervention(admitted, resetStudy = false, startPlaybackIfResumed = true)
            }
        } else {
            val fallback = queue.advanceToNextValid(
                lookupStored = { taskId -> EscalationAlarmScheduler.current(applicationContext, taskId) },
                onStaleSkipped = { stale -> stale.generation?.let(EscalationPlayback::finishGeneration) }
            )
            if (fallback != null) {
                applyActiveIntervention(fallback, resetStudy = true, startPlaybackIfResumed = true)
            } else {
                stopVoiceAndMedia()
                finish()
            }
        }
    }

    private suspend fun syncRecoveredStudyForActiveLocked(active: LockIntervention) {
        if (studyModel.recoverAndAwait(active.taskId, silentIfAbsent = true)) {
            active.generation?.let { gen ->
                EscalationPlayback.finishGeneration(gen)
                EscalationAlarmScheduler.cancel(applicationContext, active.taskId, gen)
            }
            val updated = active.copy(autoOpenMic = false)
            activeInterventionState.value = updated
            queue.replaceActive(updated)
            stopVoiceAndMedia()
        }
    }

    private suspend fun handleNewIntentLocked(newIntent: Intent) {
        val candidate = LockIntervention.fromIntent(newIntent)
        val stored = candidate?.let { EscalationAlarmScheduler.current(applicationContext, it.taskId) }
        val studyState = studyModel.sprint.state.value
        val studyBusy = studyState.session != null || studyState.busy
        val voiceRunning = voiceState.value.isRunning || voiceWasRunningAtPause
        if (candidate != null && candidate.generation == null && !studyBusy) {
            if (studyModel.recoverAndAwait(candidate.taskId, silentIfAbsent = true)) {
                queue.active?.generation?.let(EscalationPlayback::finishGeneration)
                val recoveredIntervention = candidate.copy(autoOpenMic = false)
                queue.admitRecoveredStudy(recoveredIntervention)
                applyActiveIntervention(recoveredIntervention, resetStudy = false, startPlaybackIfResumed = false)
                return
            }
        }
        when (val decision = queue.onNewIntent(candidate, stored, studyBusy, voiceRunning)) {
            is LockInterventionQueue.Decision.Ignored -> {
                if (voiceWasRunningAtPause) resumeVoiceOnNewIntent = true
            }
            is LockInterventionQueue.Decision.Queued -> {
                if (voiceWasRunningAtPause) resumeVoiceOnNewIntent = true
            }
            is LockInterventionQueue.Decision.UpdatedMetadataOnly -> {
                activeInterventionState.value = decision.intervention
                if (voiceWasRunningAtPause) resumeVoiceOnNewIntent = true
            }
            is LockInterventionQueue.Decision.UpdatedActiveStage -> {
                resumeVoiceOnNewIntent = false
                voiceWasRunningAtPause = false
                applyActiveIntervention(
                    decision.intervention,
                    resetStudy = false,
                    startPlaybackIfResumed = true
                )
            }
            is LockInterventionQueue.Decision.SwitchedActive -> {
                resumeVoiceOnNewIntent = false
                voiceWasRunningAtPause = false
                decision.previousGeneration?.let(EscalationPlayback::finishGeneration)
                applyActiveIntervention(
                    decision.intervention,
                    resetStudy = true,
                    startPlaybackIfResumed = true
                )
            }
        }
    }

    private fun applyActiveIntervention(
        intervention: LockIntervention,
        resetStudy: Boolean,
        startPlaybackIfResumed: Boolean
    ) {
        stopVoiceAndMedia()
        if (resetStudy) {
            dictationSessionId = null
            studyModel.reset()
        }
        voiceNotice.value = null
        voiceToolFailed.value = false
        activeInterventionState.value = intervention
        aiTranscriptState.value = intervention.ttsKickScript
        updateWindowLockBehavior(intervention.isHardLock)
        if (intervention.isHardLock) {
            triggerAggressiveVibration()
        }
        if (startPlaybackIfResumed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            needsResumePlayback = false
            scheduleResumePlaybackIfIdle()
        }
    }

    private fun scheduleResumePlaybackIfIdle(reopenVoiceOnly: Boolean = false) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val active = queue.active ?: return
        val studyState = studyModel.sprint.state.value
        if (studyState.session != null || studyState.busy) return
        voiceStartJob?.cancel()
        voiceStartJob = activityScope.launch {
            lifecycle.withResumed {
                val current = activeInterventionState.value ?: return@withResumed
                if (current.taskId != active.taskId || current.generation != active.generation) return@withResumed
                val currentStudy = studyModel.sprint.state.value
                if (currentStudy.session != null || currentStudy.busy) return@withResumed
                if (reopenVoiceOnly && !current.autoOpenMic) {
                    startBidirectionalVoiceNegotiation()
                } else {
                    playTtsKickAndStartLiveStream(current)
                }
            }
        }
    }

    private fun playTtsKickAndStartLiveStream(intervention: LockIntervention) {
        if (intervention.isHardLock) {
            // Boost alarm volume to at least 70% only for hard fullscreen interventions
            val audioManager = getSystemService(AudioManager::class.java)
            audioManager?.let { am ->
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                val curVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
                if (curVol < (maxVol * 0.7).toInt()) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, (maxVol * 0.7).toInt(), 0)
                }
            }
        }

        val playbackKey = intervention.playbackKey
        val ttsAudioPath = intervention.ttsAudioPath
        val autoOpenMic = intervention.autoOpenMic
        if (playbackKey != null) {
            if (autoOpenMic) voiceStartJob = activityScope.launch {
                EscalationPlayback.active.first { playbackKey !in it }
                if (activeInterventionState.value?.taskId == intervention.taskId &&
                    activeInterventionState.value?.generation == intervention.generation) {
                    startBidirectionalVoiceNegotiation()
                }
            }
        } else if (!ttsAudioPath.isNullOrEmpty() && File(ttsAudioPath).exists()) {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(ttsAudioPath)
                setOnCompletionListener {
                    if (autoOpenMic &&
                        activeInterventionState.value?.taskId == intervention.taskId &&
                        activeInterventionState.value?.generation == intervention.generation) {
                        startBidirectionalVoiceNegotiation()
                    }
                }
                prepare()
                start()
            }
        } else if (autoOpenMic) {
            startBidirectionalVoiceNegotiation()
        }
    }

    private fun startBidirectionalVoiceNegotiation() {
        val active = activeInterventionState.value ?: return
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
        val allowed = {
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }
        liveAudioClient?.close()
        liveAudioClient = LiveConversation(
            context = applicationContext,
            lockedTaskId = active.taskId,
            kickScript = active.ttsKickScript,
            recordingAllowed = allowed,
            onTranscript = {
                if (activeInterventionState.value?.taskId == active.taskId) {
                    aiTranscriptState.value = it
                }
            },
            onState = {
                if (activeInterventionState.value?.taskId == active.taskId) {
                    voiceState.value = it
                    isLiveNegotiatingState.value = it.phase == LiveConnectionState.Phase.CONNECTED
                    if (it.phase == LiveConnectionState.Phase.ERROR) {
                        ClientDiagnosticsReporter.report("lock_screen_live", "live_connection_error", it.message, "taskId=${active.taskId}")
                    }
                }
            },
            onAction = { action ->
                if (activeInterventionState.value?.taskId != active.taskId) return@LiveConversation
                voiceToolFailed.value = action is LiveToolAction.Rejected
                when (action) {
                    is LiveToolAction.TimerCancelled -> voiceNotice.value = "Отдельный таймер остановлен. Учебная задача остаётся активной."
                    is LiveToolAction.Rescheduled -> {
                        voiceNotice.value = "Перенос подтверждён. Минимум: ${action.confirmation.fallbackAction.orEmpty()}"
                        // User successfully negotiated a snooze with fallback_action -> release screen lock.
                        // LiveToolHandler has already persisted the server-confirmed replacement reminder.
                        releaseLockAndFinish(cancelActiveAlarm = false)
                    }
                    is LiveToolAction.TaskShifted -> voiceNotice.value = "Для снятия блокировки укажите минимальный шаг."
                    is LiveToolAction.AlarmSynced -> {
                        if (action.generation != null) {
                            val current = activeInterventionState.value
                            if (current != null && current.taskId == active.taskId) {
                                val updated = current.copy(generation = action.generation)
                                activeInterventionState.value = updated
                                queue.replaceActive(updated)
                            }
                        }
                        voiceNotice.value = "Будильник сохранён. Для переноса требуется подтверждение сервера с минимальным действием."
                    }
                    is LiveToolAction.StudyStarted -> {
                        val current = activeInterventionState.value
                        if (current != null && current.taskId == active.taskId) {
                            current.generation?.let(EscalationPlayback::finishGeneration)
                            val updated = current.copy(autoOpenMic = false)
                            activeInterventionState.value = updated
                            queue.replaceActive(updated)
                        }
                        stopVoiceAndMedia()
                        studyModel.sprint.acceptSession(action.session)
                    }
                    is LiveToolAction.ReadOnlyCancelled -> voiceNotice.value = null
                    is LiveToolAction.Rejected -> voiceNotice.value = action.message
                    is LiveToolAction.TaskCreated -> voiceNotice.value = when {
                        action.directive?.timerSeconds != null -> "Таймер сохранён на телефоне: ${action.title}"
                        action.timerSeconds != null -> "Напоминание сохранено; запуск таймера в Часах не подтверждён: ${action.title}"
                        action.directive != null -> "Напоминание сохранено: ${action.title}"
                        else -> "Задача создана: ${action.title}"
                    }
                    is LiveToolAction.TaskCompleted -> {
                        if (!active.isStudyExam && action.taskId == active.taskId) {
                            voiceNotice.value = "Выполнено: ${action.title}"
                            releaseLockAndFinish(cancelActiveAlarm = true)
                        } else {
                            voiceNotice.value = "Выполнено: ${action.title}"
                        }
                    }
                    is LiveToolAction.TaskCancelled -> {
                        if (!active.isStudyExam && action.taskId == active.taskId) {
                            voiceNotice.value = "Отменено: ${action.title}"
                            releaseLockAndFinish(cancelActiveAlarm = true)
                        } else {
                            voiceNotice.value = "Отменено: ${action.title}"
                        }
                    }
                    is LiveToolAction.TaskUpdated -> voiceNotice.value = "Обновлено: ${action.title}"
                    is LiveToolAction.IdeaSaved -> voiceNotice.value = "Идея сохранена: ${action.title}"
                    is LiveToolAction.FinanceUpdated -> voiceNotice.value = action.summary
                    is LiveToolAction.QuestionAnswered -> voiceNotice.value = "Ответ получен"
                    is LiveToolAction.Other -> voiceNotice.value = "Команда подтверждена сервером"
                }
            },
            lockedGeneration = active.generation
        ).also {
            try {
                it.start()
            } catch (_: Exception) {
                it.close()
                voiceState.value = LiveConnectionState(LiveConnectionState.Phase.ERROR, "Голосовая связь недоступна. Подключитесь снова.")
            }
        }
    }

    private fun startStudySubagentSprint(
        taskId: String,
        mode: String,
        minutes: Int,
        expectedGeneration: String?
    ) {
        val current = activeInterventionState.value
        if (current != null && current.taskId == taskId) {
            current.generation?.let(EscalationPlayback::finishGeneration)
            val updated = current.copy(autoOpenMic = false)
            activeInterventionState.value = updated
            queue.replaceActive(updated)
        }
        stopVoiceAndMedia()
        studyModel.start(taskId, mode, minutes, expectedGeneration)
    }

    private fun dictateStudyAnswer() {
        val current = studyModel.sprint.state.value
        if (current.busy || current.report != null || current.session == null) return
        dictationSessionId = current.session.subagentInteractionId
        try {
            dictation.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Продиктуйте ответ преподавателю")
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            )
        } catch (_: ActivityNotFoundException) {
            dictationSessionId = null
            studyModel.sprint.showError("Распознавание речи недоступно. Введите ответ текстом.")
        } catch (_: SecurityException) {
            dictationSessionId = null
            studyModel.sprint.showError("Нет доступа к распознаванию речи. Введите ответ текстом.")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::queue.isInitialized) {
            outState.putString(STATE_INTERVENTION_QUEUE, BackendJson.format.encodeToString(queue.snapshot()))
        }
        if (::studyModel.isInitialized) {
            outState.putString(STATE_STUDY_SPRINT, BackendJson.format.encodeToString(studyModel.sprint.state.value))
        }
        outState.putString(STATE_DICTATION_SESSION, dictationSessionId)
        outState.putString(STATE_AI_TRANSCRIPT, aiTranscriptState.value)
        outState.putString(STATE_VOICE_NOTICE, voiceNotice.value)
        outState.putBoolean(STATE_VOICE_TOOL_FAILED, voiceToolFailed.value)
        super.onSaveInstanceState(outState)
    }

    private fun updateWindowLockBehavior(hardLock: Boolean) {
        setShowWhenLocked(hardLock)
        setTurnScreenOn(hardLock)
        if (hardLock) {
            window.addFlags(WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON)
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON)
        }
    }

    private suspend fun releaseIfClosedOnServer(
        client: BackendOrchestratorRestClient,
        taskId: String,
        expectedGeneration: String?,
        httpStatus: Int?
    ): Boolean {
        fun matchesActive(): Boolean {
            val current = activeInterventionState.value
            return current != null && current.taskId == taskId && current.generation == expectedGeneration
        }
        if (LockScreenActionPolicy.isImmediatelyMissingFailure(httpStatus)) {
            if (matchesActive()) {
                voiceNotice.value = "Задача уже закрыта на сервере"
                releaseLockAndFinish(cancelActiveAlarm = true)
                return true
            }
            return false
        }
        if (httpStatus == null || LockScreenActionPolicy.shouldVerifyClosureAfterFailure(httpStatus)) {
            return when (val overview = client.fetchTasksOverview()) {
                is BackendResult.Success -> {
                    if (LockScreenActionPolicy.isTaskStaleOrClosedOnServer(taskId, overview.value) && matchesActive()) {
                        voiceNotice.value = "Задача уже закрыта на сервере"
                        releaseLockAndFinish(cancelActiveAlarm = true)
                        true
                    } else {
                        false
                    }
                }
                is BackendResult.Failure -> false
            }
        }
        return false
    }

    private fun startCurrentTaskFromIntervention(checkInAfterMin: Int?) {
        val active = activeInterventionState.value ?: return
        if (actionBusyState.value) return
        if (active.isHardLock && active.isStudyExam) return
        actionBusyState.value = true
        voiceNotice.value = null
        voiceToolFailed.value = false
        activityScope.launch {
            try {
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.startTask(active.taskId, checkInAfterMin)) {
                    is BackendResult.Success -> {
                        val directive = res.value.alarmDirective
                        if (directive != null) {
                            EscalationAlarmScheduler.scheduleFromDirective(applicationContext, directive)
                        }
                        voiceNotice.value = if (checkInAfterMin == null) "Задача начата" else "Проверка через $checkInAfterMin мин"
                        releaseLockAndFinish(cancelActiveAlarm = directive == null)
                    }
                    is BackendResult.Failure -> {
                        if (!releaseIfClosedOnServer(client, active.taskId, active.generation, res.httpStatus)) {
                            voiceToolFailed.value = true
                            voiceNotice.value = res.message
                        }
                    }
                }
            } finally {
                actionBusyState.value = false
            }
        }
    }

    private fun snoozeCurrentTask(minutes: Int) {
        if (minutes !in LockScreenActionPolicy.MIN_SNOOZE_MINUTES..LockScreenActionPolicy.MAX_SNOOZE_MINUTES) return
        val active = activeInterventionState.value ?: return
        if (actionBusyState.value) return
        if (active.isHardLock && active.isStudyExam) return
        actionBusyState.value = true
        voiceNotice.value = null
        voiceToolFailed.value = false
        activityScope.launch {
            try {
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.snoozeTask(active.taskId, minutes = minutes)) {
                    is BackendResult.Success -> {
                        val directive = res.value.alarmDirective
                        if (directive != null) {
                            EscalationAlarmScheduler.scheduleFromDirective(applicationContext, directive)
                        }
                        voiceNotice.value = "Перенесено на $minutes мин"
                        releaseLockAndFinish(cancelActiveAlarm = directive == null)
                    }
                    is BackendResult.Failure -> {
                        if (!releaseIfClosedOnServer(client, active.taskId, active.generation, res.httpStatus)) {
                            voiceToolFailed.value = true
                            voiceNotice.value = res.message
                        }
                    }
                }
            } finally {
                actionBusyState.value = false
            }
        }
    }

    private fun completeCurrentTaskFromIntervention(completionNote: String? = null) {
        val active = activeInterventionState.value ?: return
        if (actionBusyState.value) return
        if (active.isHardLock && active.isStudyExam) return
        actionBusyState.value = true
        voiceNotice.value = null
        voiceToolFailed.value = false
        activityScope.launch {
            try {
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.completeTask(active.taskId, completionNote = completionNote)) {
                    is BackendResult.Success -> {
                        voiceNotice.value = "Выполнено"
                        releaseLockAndFinish(cancelActiveAlarm = true)
                    }
                    is BackendResult.Failure -> {
                        if (!releaseIfClosedOnServer(client, active.taskId, active.generation, res.httpStatus)) {
                            voiceToolFailed.value = true
                            voiceNotice.value = res.message
                        }
                    }
                }
            } finally {
                actionBusyState.value = false
            }
        }
    }

    private fun triggerAggressiveVibration() {
        val vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        val timings = longArrayOf(0, 400, 200, 600, 200, 800)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    private fun stopVoiceAndMedia() {
        voiceStartJob?.cancel()
        voiceStartJob = null
        liveAudioClient?.close()
        liveAudioClient = null
        isLiveNegotiatingState.value = false
        voiceState.value = LiveConnectionState(LiveConnectionState.Phase.STOPPED, "Голосовой разговор выключен")
        mediaPlayer?.release()
        mediaPlayer = null
    }

    private fun releaseLockAndFinish(cancelActiveAlarm: Boolean = true) {
        activityScope.launch {
            intentMutex.withLock {
                try {
                    val resolved = queue.active
                    if (resolved != null) {
                        resolved.generation?.let(EscalationPlayback::finishGeneration)
                        if (cancelActiveAlarm) {
                            if (resolved.generation != null) {
                                EscalationAlarmScheduler.cancel(applicationContext, resolved.taskId, resolved.generation)
                            } else {
                                EscalationAlarmScheduler.cancelForTask(applicationContext, resolved.taskId)
                            }
                        }
                    }
                    stopVoiceAndMedia()
                    val next = queue.advanceToNextValid(
                        lookupStored = { taskId -> EscalationAlarmScheduler.current(applicationContext, taskId) },
                        onStaleSkipped = { stale -> stale.generation?.let(EscalationPlayback::finishGeneration) }
                    )
                    if (next != null) {
                        applyActiveIntervention(
                            next,
                            resetStudy = true,
                            startPlaybackIfResumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        )
                    } else {
                        activeInterventionState.value = null
                        finish()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    aiTranscriptState.value = getString(R.string.setup_alarm_recovery_failed)
                    studyModel.sprint.showError(aiTranscriptState.value)
                }
            }
        }
    }

    override fun onDestroy() {
        activityScope.cancel()
        liveAudioClient?.close()
        mediaPlayer?.release()
        super.onDestroy()
    }

    companion object {
        private const val STATE_INTERVENTION_QUEUE = "intervention_queue"
        private const val STATE_STUDY_SPRINT = "study_sprint"
        private const val STATE_DICTATION_SESSION = "dictation_session"
        private const val STATE_AI_TRANSCRIPT = "ai_transcript"
        private const val STATE_VOICE_NOTICE = "voice_notice"
        private const val STATE_VOICE_TOOL_FAILED = "voice_tool_failed"
    }
}

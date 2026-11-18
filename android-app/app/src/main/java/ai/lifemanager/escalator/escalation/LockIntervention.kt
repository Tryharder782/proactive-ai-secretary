package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.EscalationLevel
import android.content.Intent
import kotlinx.serialization.Serializable

@Serializable
data class LockIntervention(
    val taskId: String,
    val generation: String? = null,
    val stage: Int = 0,
    val escalationLevel: String = "fullscreen_lock",
    val ttsKickScript: String = DEFAULT_KICK_SCRIPT,
    val ttsAudioPath: String? = null,
    val autoOpenMic: Boolean = true,
    val playbackKey: String? = null,
    val requiresStoredAlarm: Boolean = generation != null,
    val taskCategory: String = DEFAULT_TASK_CATEGORY,
    val durationMin: Int = 45,
    val hasDeadline: Boolean = false,
    val taskStatus: String = "pending"
) {
    val isHardLock: Boolean
        get() = escalationLevel.equals("fullscreen_lock", ignoreCase = true)

    val isStudyExam: Boolean
        get() = taskCategory.equals(DEFAULT_TASK_CATEGORY, ignoreCase = true)

    val isCheckIn: Boolean
        get() = taskStatus.equals("in_progress", ignoreCase = true)

    val requiresStartBeforeComplete: Boolean
        get() = !isCheckIn

    val checkInIntervalMin: Int
        get() = if (durationMin < 20) durationMin.coerceIn(5, 15) else (durationMin / 2).coerceIn(15, 30)

    fun syncWith(stored: StoredAlarm): LockIntervention {
        if (stored.generation != generation) return this
        val activeStage = stored.stages().firstOrNull { it.index == stored.completedStage }
        val resolvedCategory = stored.directive.category?.takeIf { it.isNotBlank() } ?: taskCategory
        val resolvedDuration = stored.directive.durationMin
        val resolvedHasDeadline = stored.directive.hasDeadline
        val resolvedStatus = stored.directive.taskStatus.takeIf { it.isNotBlank() } ?: taskStatus
        if (activeStage == null || activeStage.index <= stage) {
            return if (
                resolvedCategory != taskCategory ||
                resolvedDuration != durationMin ||
                resolvedHasDeadline != hasDeadline ||
                resolvedStatus != taskStatus
            ) {
                copy(
                    taskCategory = resolvedCategory,
                    durationMin = resolvedDuration,
                    hasDeadline = resolvedHasDeadline,
                    taskStatus = resolvedStatus
                )
            } else {
                this
            }
        }
        val upgradedKey = if (stored.audioFileName != null) "${stored.generation}:${activeStage.index}" else null
        return copy(
            stage = activeStage.index,
            escalationLevel = levelName(activeStage.level),
            ttsKickScript = stageScript(stored, activeStage),
            playbackKey = upgradedKey ?: playbackKey,
            taskCategory = resolvedCategory,
            durationMin = resolvedDuration,
            hasDeadline = resolvedHasDeadline,
            taskStatus = resolvedStatus
        )
    }

    companion object {
        const val DEFAULT_TASK_CATEGORY = "study_exam"
        const val DEFAULT_KICK_SCRIPT =
            "Слышь, тест сам себя не сдаст. Потратим 45 минут сейчас или опять в 4 утра страдать будешь?"

        fun fromIntent(intent: Intent?): LockIntervention? {
            if (intent == null) return null
            val data = intent.data?.takeIf { it.scheme == "assistant-alarm" }
            val segments = data?.pathSegments.orEmpty()
            val rawTaskId = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID)
                ?: segments.getOrNull(0)
            val taskId = rawTaskId?.takeIf { it.isNotBlank() } ?: return null
            val generation = (intent.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION)
                ?: segments.getOrNull(1))?.takeIf { it.isNotBlank() }
            val stage = if (intent.hasExtra(EscalationAlarmScheduler.EXTRA_STAGE)) {
                intent.getIntExtra(EscalationAlarmScheduler.EXTRA_STAGE, 0)
            } else {
                segments.getOrNull(2)?.toIntOrNull() ?: 0
            }
            val escalationLevel = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL)
                ?: "fullscreen_lock"
            val ttsKickScript = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT)
                ?: DEFAULT_KICK_SCRIPT
            val ttsAudioPath = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TTS_AUDIO_PATH)
            val autoOpenMic = intent.getBooleanExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, true)
            val playbackKey = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_PLAYBACK_KEY)
            val taskCategory = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_CATEGORY)
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_TASK_CATEGORY
            val durationMin = intent.getIntExtra(EscalationAlarmScheduler.EXTRA_DURATION_MIN, 45).coerceAtLeast(1)
            val hasDeadline = intent.getBooleanExtra(EscalationAlarmScheduler.EXTRA_HAS_DEADLINE, false)
            val taskStatus = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_STATUS)
                ?.takeIf { it.isNotBlank() } ?: "pending"
            return LockIntervention(
                taskId = taskId,
                generation = generation,
                stage = stage,
                escalationLevel = escalationLevel,
                ttsKickScript = ttsKickScript,
                ttsAudioPath = ttsAudioPath,
                autoOpenMic = autoOpenMic,
                playbackKey = playbackKey,
                requiresStoredAlarm = generation != null || data != null,
                taskCategory = taskCategory,
                durationMin = durationMin,
                hasDeadline = hasDeadline,
                taskStatus = taskStatus
            )
        }

        fun levelName(level: EscalationLevel): String = when (level) {
            EscalationLevel.SOFT_PUSH -> "soft_push"
            EscalationLevel.VOICE_NAG -> "voice_nag"
            EscalationLevel.FULLSCREEN_LOCK -> "fullscreen_lock"
        }

        fun stageScript(alarm: StoredAlarm, stage: StoredAlarm.Stage): String =
            if (stage.index > 0) "Прошло 10 минут. ${alarm.directive.ttsKickScript}" else alarm.directive.ttsKickScript
    }
}

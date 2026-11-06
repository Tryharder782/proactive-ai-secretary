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
    val requiresStoredAlarm: Boolean = generation != null
) {
    fun syncWith(stored: StoredAlarm): LockIntervention {
        if (stored.generation != generation) return this
        val activeStage = stored.stages().firstOrNull { it.index == stored.completedStage }
        if (activeStage == null || activeStage.index <= stage) return this
        val upgradedKey = if (stored.audioFileName != null) "${stored.generation}:${activeStage.index}" else null
        return copy(
            stage = activeStage.index,
            escalationLevel = levelName(activeStage.level),
            ttsKickScript = stageScript(stored, activeStage),
            playbackKey = upgradedKey ?: playbackKey
        )
    }

    companion object {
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
            return LockIntervention(
                taskId = taskId,
                generation = generation,
                stage = stage,
                escalationLevel = escalationLevel,
                ttsKickScript = ttsKickScript,
                ttsAudioPath = ttsAudioPath,
                autoOpenMic = autoOpenMic,
                playbackKey = playbackKey,
                requiresStoredAlarm = generation != null || data != null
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

package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import kotlinx.serialization.Serializable

@Serializable
data class StoredAlarm(
    val directive: AndroidAlarmDirective,
    val generation: String,
    val audioFileName: String? = null,
    val completedStage: Int = -1
) {
    init {
        require(generation.matches(Regex("[a-f0-9-]{36}")))
        require(audioFileName == null || audioFileName == "$generation.wav")
        require(directive.ttsAudioBase64 == null)
        require(completedStage in -1..1)
        require(directive.timerSeconds == null || completedStage <= 0)
    }

    val taskId: String get() = directive.taskId

    fun stages(): List<Stage> = buildList {
        add(Stage(0, directive.triggerAtEpochMs, directive.escalationLevel))
        if (directive.timerSeconds == null && directive.escalationLevel == EscalationLevel.SOFT_PUSH) {
            // 10 minutes ignored -> escalate to Level 2, independently of any running process.
            add(Stage(1, Math.addExact(directive.triggerAtEpochMs, AUTO_ESCALATION_MS), EscalationLevel.VOICE_NAG))
        }
    }

    fun pending(now: Long): List<Stage> {
        // A ringing countdown remains recoverable until an explicit, generation-matched stop.
        if (directive.timerSeconds != null && completedStage == 0) return stages()
        val remaining = stages().filter { it.index > completedStage }
        // After a long shutdown, deliver the strongest overdue stage, not a burst of old alerts.
        return listOfNotNull(remaining.lastOrNull { it.atEpochMs <= now }) + remaining.filter { it.atEpochMs > now }
    }

    data class Stage(val index: Int, val atEpochMs: Long, val level: EscalationLevel)

    companion object {
        const val AUTO_ESCALATION_MS = 10 * 60 * 1000L
    }
}

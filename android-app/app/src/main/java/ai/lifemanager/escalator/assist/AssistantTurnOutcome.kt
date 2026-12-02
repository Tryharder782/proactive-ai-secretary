package ai.lifemanager.escalator.assist

sealed interface AssistantTurnOutcome {
    data class Answer(
        val reply: String,
        val interactionId: String? = null,
        val toolBadge: String? = null,
        val studyTaskId: String? = null,
        val warningMessage: String? = null
    ) : AssistantTurnOutcome

    data object Cancelled : AssistantTurnOutcome

    data class Failed(
        val message: String,
        val clearSession: Boolean = false
    ) : AssistantTurnOutcome
}

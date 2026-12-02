package ai.lifemanager.escalator.voice

data class DictationState(
    val phase: Phase = Phase.IDLE,
    val partialText: String = "",
    val rmsDb: Float = 0f,
    val message: String? = null
) {
    enum class Phase { IDLE, LISTENING, PAUSED, ERROR }

    val isListening: Boolean get() = phase == Phase.LISTENING
    val isPaused: Boolean get() = phase == Phase.PAUSED
}

package ai.lifemanager.escalator.live

enum class VoiceTurnStage {
    IDLE,
    CONNECTING,
    LISTENING,
    THINKING,
    TOOL_RUNNING,
    SPEAKING,
    PAUSED,
    ERROR;

    val isModelProcessing: Boolean
        get() = this == THINKING || this == TOOL_RUNNING

    companion object {
        fun fromState(
            phase: LiveConnectionState.Phase,
            message: String,
            inputPaused: Boolean,
            captureStarted: Boolean
        ): VoiceTurnStage = when (phase) {
            LiveConnectionState.Phase.STOPPED,
            LiveConnectionState.Phase.ENDED -> IDLE
            LiveConnectionState.Phase.ERROR -> ERROR
            LiveConnectionState.Phase.CONNECTING,
            LiveConnectionState.Phase.RECONNECTING -> CONNECTING
            LiveConnectionState.Phase.CONNECTED -> when {
                "Выполняю" in message -> TOOL_RUNNING
                "Обрабатываю" in message || "Фраза сохранена" in message || "Результат получен" in message || "Слова приняты" in message -> THINKING
                "Отвечаю" in message || "Озвучиваю" in message -> SPEAKING
                inputPaused || "Микрофон выключен" in message -> PAUSED
                captureStarted -> LISTENING
                else -> CONNECTING
            }
        }
    }
}

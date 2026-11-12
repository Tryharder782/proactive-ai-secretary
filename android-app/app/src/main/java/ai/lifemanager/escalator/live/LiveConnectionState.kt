package ai.lifemanager.escalator.live

data class LiveConnectionState(val phase: Phase, val message: String, val inputPaused: Boolean = false, val captureStarted: Boolean = false) {
    val isRunning: Boolean get() = phase in setOf(Phase.CONNECTING, Phase.CONNECTED, Phase.RECONNECTING)
    enum class Phase { STOPPED, CONNECTING, CONNECTED, RECONNECTING, ERROR, ENDED }
}

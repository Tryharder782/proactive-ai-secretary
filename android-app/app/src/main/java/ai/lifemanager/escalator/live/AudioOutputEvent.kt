package ai.lifemanager.escalator.live

data class AudioOutputEvent(val kind: Kind, val observedNs: Long, val source: String) {
    enum class Kind { FIRST_WRITE, FIRST_RENDER, DRAINED, FAILED }
}

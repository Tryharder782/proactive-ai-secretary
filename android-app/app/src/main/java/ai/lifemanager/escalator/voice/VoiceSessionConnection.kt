package ai.lifemanager.escalator.voice

/** A single visible session's voice resources, released on hide or destruction. */
interface VoiceSessionConnection : AutoCloseable {
    fun start()
}

package ai.lifemanager.escalator.live

interface LiveAudioDevice : AutoCloseable {
    fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit)
    fun play(pcm: ByteArray)
    fun interruptPlayback()
}

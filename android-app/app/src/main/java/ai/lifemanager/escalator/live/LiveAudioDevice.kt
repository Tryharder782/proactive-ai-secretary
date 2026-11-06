package ai.lifemanager.escalator.live

interface LiveAudioDevice : AutoCloseable {
    fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit)
    fun play(pcm: ByteArray)
    fun interruptPlayback()
    /** Fence new work immediately; native cleanup can finish asynchronously. */
    override fun close()
    suspend fun awaitClosed() {}
}

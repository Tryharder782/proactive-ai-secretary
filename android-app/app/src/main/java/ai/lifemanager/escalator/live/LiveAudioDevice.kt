package ai.lifemanager.escalator.live

interface LiveAudioDevice : AutoCloseable {
    fun start(onInput: (ByteArray) -> Unit, onFailure: () -> Unit)
    fun play(pcm: ByteArray)
    fun interruptPlayback()
    fun setInputEnabled(enabled: Boolean) {}
    fun setOutputObserver(observer: (AudioOutputEvent) -> Unit) {}
    fun isPlaybackIdle(): Boolean = true
    fun inputFailureReason(): String? = null
    /** Fence new work immediately; native cleanup can finish asynchronously. */
    override fun close()
    suspend fun awaitClosed() {}
}

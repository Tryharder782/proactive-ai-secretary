package ai.lifemanager.escalator.live

/** Native adapters use nonblocking reads/writes; fake adapters can hold an operation to test shutdown. */
interface PcmAudioFactory {
    fun input(): Input
    fun output(): Output
    interface Endpoint {
        fun start()
        fun stop()
        fun release()
    }
    interface Input : Endpoint {
        fun read(buffer: ByteArray): Int
        fun setRecordingEnabled(enabled: Boolean) {}
        fun isSilenced(): Boolean = false
    }
    interface Output : Endpoint {
        fun write(buffer: ByteArray, offset: Int, count: Int): Int
        fun interrupt()
        fun progress(): PlaybackProgress? = null
    }
}

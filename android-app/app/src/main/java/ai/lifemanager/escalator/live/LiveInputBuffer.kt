package ai.lifemanager.escalator.live

/** A bounded, attempt-local FIFO. Never replaces the oldest speech with a newer tail. */
internal class LiveInputBuffer {
    private val frames = ArrayDeque<Frame>()
    private var bytes = 0
    private var startup = true
    private var ready = false
    val queuedBytes: Int get() = bytes
    val isStartup: Boolean get() = startup

    fun add(pcm: ByteArray, now: Long) {
        require(pcm.size % 2 == 0)
        check(bytes + pcm.size <= if (startup) 256000 else 32000) { "Input duration limit" }
        check(frames.size + (pcm.size + 639) / 640 <= 512) { "Input frame limit" }
        for (offset in pcm.indices step 640) {
            frames.addLast(Frame(pcm.copyOfRange(offset, minOf(offset + 640, pcm.size)), now, startup))
        }
        bytes += pcm.size
    }

    fun end(now: Long) {
        check(frames.size < 512) { "Input frame limit" }
        frames.addLast(Frame(null, now, startup))
    }

    fun markReady() { ready = true; if (frames.isEmpty()) startup = false }
    fun peek(now: Long): Frame? = frames.firstOrNull()?.also {
        check((now - it.createdNs) / 1_000_000 <= if (it.startup) 10000 else 1000) { "Input expired" }
    }
    fun remove() {
        bytes -= frames.removeFirst().pcm?.size ?: 0
        if (ready && frames.isEmpty()) startup = false
    }
    fun clear() { frames.clear(); bytes = 0 }
    data class Frame(val pcm: ByteArray?, val createdNs: Long, val startup: Boolean)
}

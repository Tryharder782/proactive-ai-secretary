package ai.lifemanager.escalator.live

/** Preserve PCM time; compensate small scheduling jitter without bursting a stalled backlog. */
internal class LiveInputPacer {
    private var dueNs: Long? = null
    fun waitMs(now: Long): Long = ((dueNs ?: now) - now).coerceAtLeast(0).let { (it + 999999) / 1000000 }
    fun sent(bytes: Int, now: Long) {
        val previous = dueNs
        val start = if (previous == null || now - previous > 40_000_000) now else previous
        dueNs = start + bytes * 1_000_000_000L / 32000
    }
    fun reset() { dueNs = null }
}

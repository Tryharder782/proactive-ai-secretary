package ai.lifemanager.escalator.live

import kotlinx.coroutines.CompletableDeferred

/** Stops an admitted read/write to unblock it, but releases only after all native operations return. */
internal class PcmResource<T : PcmAudioFactory.Endpoint>(val endpoint: T, private val cleanup: (() -> Unit) -> Unit) {
    private val lock = Any()
    private var closing = false
    private var starting = false
    private var started = false
    private var stopIssued = false
    private var stopFinished = false
    private var released = false
    private var operations = 0
    val closed = CompletableDeferred<Unit>()

    fun start(): Boolean {
        synchronized(lock) { if (closing || starting || started) return false; starting = true }
        try { endpoint.start(); synchronized(lock) { started = true } }
        finally { synchronized(lock) { starting = false }; stopIfNeeded() }
        return synchronized(lock) { !closing }
    }

    fun <R> use(block: (T) -> R): R? {
        synchronized(lock) { if (closing || !started) return null; operations++ }
        try { return block(endpoint) } finally {
            synchronized(lock) { operations-- }
            releaseIfReady()
        }
    }

    fun close() { synchronized(lock) { closing = true }; stopIfNeeded() }

    private fun stopIfNeeded() {
        val stop = synchronized(lock) {
            if (!closing || starting || stopIssued) false else { stopIssued = true; true }
        }
        if (stop) cleanup {
            try { runCatching { endpoint.stop() } } finally {
                synchronized(lock) { stopFinished = true }
                releaseIfReady()
            }
        }
    }

    private fun releaseIfReady() {
        val release = synchronized(lock) {
            if (!stopFinished || starting || operations != 0 || released) false else { released = true; true }
        }
        if (release) try { runCatching { endpoint.release() } } finally { closed.complete(Unit) }
    }
}

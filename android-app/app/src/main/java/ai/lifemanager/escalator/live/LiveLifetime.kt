package ai.lifemanager.escalator.live

import kotlinx.coroutines.*

/** A synchronous admission fence plus cancellation for work already suspended on I/O. */
class LiveLifetime : AutoCloseable {
    private val lock = Any()
    private var active = true
    private val job = Job()

    fun checkActive() = synchronized(lock) {
        if (!active) throw CancellationException("Live session closed")
    }
    fun isActive() = synchronized(lock) { active }

    fun <T> ifActive(block: () -> T): T? = synchronized(lock) { if (active) block() else null }

    suspend fun <T> run(block: suspend () -> T): T = coroutineScope {
        val current = currentCoroutineContext().job
        val registration = job.invokeOnCompletion { current.cancel() }
        try { checkActive(); block() } finally { registration.dispose() }
    }

    override fun close() {
        synchronized(lock) { active = false }
        job.cancel()
    }
}

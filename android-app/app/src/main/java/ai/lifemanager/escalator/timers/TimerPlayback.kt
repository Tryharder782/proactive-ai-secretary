package ai.lifemanager.escalator.timers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One shared tone for all ringing countdowns; generation fences isolate stale stop actions. */
object TimerPlayback {
    private val generations = mutableSetOf<String>()
    private var sound: TimerSound? = null
    private val mutableStatus = MutableStateFlow(TimerSignalStatus.STOPPED)
    val status = mutableStatus.asStateFlow()

    // Audio-focus callbacks hold the native sound lock; never acquire the controller lock from there.
    internal fun audioStatus(available: Boolean) {
        mutableStatus.value = if (available) TimerSignalStatus.PLAYING else TimerSignalStatus.UNAVAILABLE
    }

    @Synchronized fun unavailable() {
        if (mutableStatus.value != TimerSignalStatus.PLAYING) mutableStatus.value = TimerSignalStatus.UNAVAILABLE
    }

    @Synchronized fun begin(generation: String, create: () -> TimerSound) {
        generations.add(generation)
        if (mutableStatus.value == TimerSignalStatus.PLAYING) return
        try {
            if (mutableStatus.value == TimerSignalStatus.UNAVAILABLE && sound != null) {
                sound!!.close()
                sound = null
            }
            val current = sound ?: create().also { sound = it }
            mutableStatus.value = if (current.start()) TimerSignalStatus.PLAYING else TimerSignalStatus.UNAVAILABLE
        } catch (_: Exception) {
            mutableStatus.value = TimerSignalStatus.UNAVAILABLE
        }
    }

    @Synchronized fun stop(generation: String) {
        if (!generations.remove(generation) && generations.isNotEmpty()) return
        if (generations.isEmpty()) release()
    }

    @Synchronized fun retain(active: Set<String>) {
        generations.retainAll(active)
        if (generations.isEmpty()) release()
    }

    @Synchronized fun closeAll() {
        generations.clear()
        release()
    }

    private fun release() {
        val previous = sound
        try { previous?.close() }
        catch (error: Exception) { mutableStatus.value = TimerSignalStatus.UNAVAILABLE; throw error }
        sound = null
        mutableStatus.value = TimerSignalStatus.STOPPED
    }
}

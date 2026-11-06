package ai.lifemanager.escalator.escalation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Coordinates the background TTS kick and the visible activity's later microphone start. */
object EscalationPlayback {
    private val pending = MutableStateFlow<Set<String>>(emptySet())
    val active = pending.asStateFlow()
    fun begin(key: String) { pending.update { it + key } }
    fun finish(key: String) { pending.update { it - key } }
    fun finishGeneration(generation: String) {
        val prefix = "$generation:"
        pending.update { keys -> keys.filterNot { it.startsWith(prefix) }.toSet() }
    }
}

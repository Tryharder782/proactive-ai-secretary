package ai.lifemanager.escalator.escalation

import kotlinx.serialization.Serializable

/** Serializes active and queued full-screen task interventions without mixing task state. */
class LockInterventionQueue(restored: Snapshot? = null) {
    private var current: LockIntervention? = restored?.active
    private val pending = ArrayDeque<LockIntervention>(restored?.queued.orEmpty())

    val active: LockIntervention? get() = current
    val queued: List<LockIntervention> get() = pending.toList()

    @Serializable
    data class Snapshot(
        val active: LockIntervention? = null,
        val queued: List<LockIntervention> = emptyList()
    )

    sealed interface Decision {
        data object Ignored : Decision
        data class Queued(val intervention: LockIntervention) : Decision
        data class UpdatedMetadataOnly(val intervention: LockIntervention) : Decision
        data class UpdatedActiveStage(val intervention: LockIntervention) : Decision
        data class SwitchedActive(val intervention: LockIntervention, val previousGeneration: String?) : Decision
    }

    fun snapshot(): Snapshot = Snapshot(current, pending.toList())

    fun admitInitial(candidate: LockIntervention?, stored: StoredAlarm?): Boolean {
        if (candidate == null) return false
        if (candidate.requiresStoredAlarm) {
            if (stored == null || candidate.generation == null || stored.generation != candidate.generation) {
                return false
            }
            current = candidate.syncWith(stored)
            return true
        }
        current = if (stored != null) {
            candidate.copy(generation = stored.generation).syncWith(stored)
        } else {
            candidate
        }
        return true
    }

    fun onNewIntent(
        candidate: LockIntervention?,
        stored: StoredAlarm?,
        studyActiveOrBusy: Boolean,
        voiceRunning: Boolean
    ): Decision {
        if (candidate == null || candidate.generation == null) return Decision.Ignored
        if (stored == null || stored.generation != candidate.generation) {
            pruneStaleForTask(candidate.taskId, stored?.generation)
            return Decision.Ignored
        }
        val incoming = candidate.syncWith(stored)
        val activeLock = current
        if (activeLock == null) {
            current = incoming
            pending.removeAll { it.taskId == incoming.taskId }
            return Decision.SwitchedActive(incoming, previousGeneration = null)
        }
        if (incoming.taskId == activeLock.taskId) {
            if (incoming.generation == activeLock.generation) {
                if (incoming.stage <= activeLock.stage) return Decision.Ignored
                current = incoming
                return if (studyActiveOrBusy || voiceRunning) {
                    Decision.UpdatedMetadataOnly(incoming)
                } else {
                    Decision.UpdatedActiveStage(incoming)
                }
            }
            if (studyActiveOrBusy) {
                enqueueOrReplace(incoming)
                return Decision.Queued(incoming)
            }
            val oldGeneration = activeLock.generation
            current = incoming
            pending.removeAll { it.taskId == incoming.taskId }
            return Decision.SwitchedActive(incoming, previousGeneration = oldGeneration)
        }
        enqueueOrReplace(incoming)
        return Decision.Queued(incoming)
    }

    suspend fun advanceToNextValid(
        lookupStored: suspend (String) -> StoredAlarm?,
        onStaleSkipped: (LockIntervention) -> Unit = {}
    ): LockIntervention? {
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            val stored = lookupStored(next.taskId)
            if (stored != null && next.generation != null && stored.generation == next.generation) {
                val synced = next.syncWith(stored)
                current = synced
                return synced
            }
            onStaleSkipped(next)
        }
        current = null
        return null
    }

    fun replaceActive(updated: LockIntervention) {
        if (current?.taskId == updated.taskId) {
            current = updated
        }
    }

    fun admitRecoveredStudy(intervention: LockIntervention) {
        current = intervention.copy(autoOpenMic = false)
        pending.removeAll { it.taskId == intervention.taskId }
    }

    private fun enqueueOrReplace(incoming: LockIntervention) {
        val index = pending.indexOfFirst { it.taskId == incoming.taskId }
        if (index < 0) {
            pending.addLast(incoming)
            return
        }
        val existing = pending[index]
        if (existing.generation != incoming.generation || incoming.stage >= existing.stage) {
            pending[index] = incoming
        }
    }

    private fun pruneStaleForTask(taskId: String, currentGeneration: String?) {
        pending.removeAll { it.taskId == taskId && it.generation != currentGeneration }
    }
}

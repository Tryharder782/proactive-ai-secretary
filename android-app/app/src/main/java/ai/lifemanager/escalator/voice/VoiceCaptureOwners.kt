package ai.lifemanager.escalator.voice

/** Main-thread ownership: duplicate/late closes cannot stop another visible session. */
internal class VoiceCaptureOwners(private val promote: () -> Unit, private val demote: () -> Unit) {
    private val owners = mutableSetOf<Any>()
    private var closed = false
    fun acquire(owner: Any) {
        check(!closed)
        if (owner in owners) return
        if (owners.isEmpty()) promote()
        owners.add(owner)
    }
    fun release(owner: Any) { if (owners.remove(owner) && owners.isEmpty()) demote() }
    fun close() {
        if (closed) return
        closed = true
        val hadOwners = owners.isNotEmpty()
        owners.clear()
        if (hadOwners) demote()
    }
}

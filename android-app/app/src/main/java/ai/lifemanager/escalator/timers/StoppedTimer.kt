package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.StoredAlarm
import kotlinx.serialization.Serializable

/** Durable stop intent; retained after acknowledgement to reject delayed timer creation responses. */
@Serializable
data class StoppedTimer(
    val alarm: StoredAlarm? = null,
    val reason: String,
    val serverPending: Boolean,
    val cleanupPending: Boolean = true
) {
    init { require(reason in setOf("cancelled", "elapsed")); require(alarm == null || alarm.directive.timerSeconds != null) }
}

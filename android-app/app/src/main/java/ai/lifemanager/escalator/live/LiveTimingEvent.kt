package ai.lifemanager.escalator.live

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Numeric monotonic milestones only; never includes speech, task content or credentials. */
@Serializable
data class LiveTimingEvent(
    @SerialName("connection_id") val connectionId: String,
    val turn: Int,
    val event: String,
    @SerialName("elapsed_ms") val elapsedMs: Long,
    val source: String
)

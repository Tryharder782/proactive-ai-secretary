package ai.lifemanager.escalator.live

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

sealed interface LiveEvent {
    @Serializable
    data class Ready(
        val protocol: Int,
        @SerialName("setup_ms") val setupMs: Long,
        @SerialName("live_session_id") val liveSessionId: String? = null
    ) : LiveEvent
    @Serializable data class TurnState(val state: String, val source: String) : LiveEvent
    @Serializable
    data class Transcript(val source: String, val text: String, val finished: Boolean = false, val interrupted: Boolean = false) : LiveEvent

    @Serializable
    data class ToolResult(
        @SerialName("call_id") val callId: String? = null,
        val name: String,
        val ok: Boolean,
        val result: JsonObject,
        @SerialName("cancel_requested") val cancelRequested: Boolean = false
    ) : LiveEvent

    @Serializable
    data class ToolCancelled(
        val calls: List<Call>,
        @SerialName("readonly_aborted_ids") val readonlyAbortedIds: Set<String> = emptySet()
    ) : LiveEvent {
        @Serializable
        data class Call(
            @SerialName("call_id") val callId: String,
            @SerialName("execution_state") val executionState: String,
            val name: String? = null,
            @SerialName("readonly_aborted") val readonlyAborted: Boolean = false
        )
    }

    @Serializable data class Error(val code: String, val message: String) : LiveEvent
    @Serializable data class SessionEnd(val reason: String) : LiveEvent
    data object Ignored : LiveEvent
}

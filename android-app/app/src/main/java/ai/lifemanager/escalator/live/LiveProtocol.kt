package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive

object LiveProtocol {
    fun decode(text: String): LiveEvent {
        val json = BackendJson.format.parseToJsonElement(text).jsonObject
        return when (json["type"]?.jsonPrimitive?.content) {
            "transcript" -> BackendJson.format.decodeFromJsonElement<LiveEvent.Transcript>(json).also {
                require(it.source in setOf("user", "assistant"))
            }
            "tool_result" -> {
                val ok = json["ok"] as? JsonPrimitive
                require(ok != null && !ok.isString && ok.content in setOf("true", "false"))
                BackendJson.format.decodeFromJsonElement<LiveEvent.ToolResult>(json).also { require(it.name.isNotBlank()) }
            }
            "tool_cancelled" -> BackendJson.format.decodeFromJsonElement<LiveEvent.ToolCancelled>(json).also {
                require(it.calls.all { call -> call.executionState in setOf("not_started", "running", "finished") })
            }
            "error" -> BackendJson.format.decodeFromJsonElement<LiveEvent.Error>(json)
            "session_end" -> BackendJson.format.decodeFromJsonElement<LiveEvent.SessionEnd>(json)
            else -> LiveEvent.Ignored // Raw tool calls and legacy tool_call_executed never authorize an effect.
        }
    }
}

@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.net

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// =============================================================================
// 4. REST BRIDGE TO FASTAPI ORCHESTRATOR (`/api/v1/orchestrator/voice-turn`)
// =============================================================================

class BackendOrchestratorRestClient(
    private val baseUrl: String,
    private val deviceToken: String
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun sendVoiceTurn(
        context: Context,
        transcript: String,
        triggerSource: String,
        previousInteractionId: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("voice_transcript", transcript)
            put("trigger_source", triggerSource)
            if (previousInteractionId != null) {
                put("previous_interaction_id", previousInteractionId)
            }
        }

        val req = Request.Builder()
            .url("$baseUrl/api/v1/orchestrator/voice-turn")
            .header("Authorization", "Bearer $deviceToken")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string() ?: "{}"
            val json = JSONObject(bodyStr)
            // Automatically arm Android AlarmManager if backend returned an `alarm_directive`
            json.optJSONObject("alarm_directive")?.let { directive ->
                ai.lifemanager.escalator.escalation.EscalationAlarmScheduler.scheduleFromJson(
                    context = context,
                    directiveJson = directive
                )
            }
            json
        }
    }
}

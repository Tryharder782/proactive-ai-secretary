@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Base64
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import kotlinx.serialization.encodeToString
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

// =============================================================================
// 1. EXACT ALARM SCHEDULER (`AlarmManager.setExactAndAllowWhileIdle` / AlarmClock)
//    Arms the 3-stage Escalation Engine ("Пинок под зад") on Android 17
// =============================================================================

object EscalationAlarmScheduler {
    const val ACTION_TRIGGER_ESCALATION = "ai.lifemanager.escalator.ACTION_TRIGGER_ESCALATION"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_ESCALATION_LEVEL = "extra_escalation_level"
    const val EXTRA_TTS_KICK_SCRIPT = "extra_tts_kick_script"
    const val EXTRA_TTS_AUDIO_PATH = "extra_tts_audio_path"
    const val EXTRA_AUTO_OPEN_MIC = "extra_auto_open_mic"

    fun scheduleFromDirective(context: Context, directive: AndroidAlarmDirective) {
        scheduleFromJson(context, JSONObject(BackendJson.format.encodeToString(directive)))
    }

    fun scheduleFromJson(context: Context, directiveJson: JSONObject) {
        val taskId = directiveJson.optString("task_id")
        val triggerAtMs = directiveJson.optLong("trigger_at_epoch_ms")
        val escalationLevel = directiveJson.optString("escalation_level", "voice_nag")
        val ttsKickScript = directiveJson.optString(
            "tts_kick_script",
            "Слышь, время вышло. Запускаем спринт сейчас или опять в 4 утра страдать будешь?"
        )
        val ttsBase64 = directiveJson.optString("tts_audio_base64", "")
        val autoOpenMic = directiveJson.optBoolean("auto_open_live_mic", true)

        // Cache pre-synthesized `gemini-3.8-flash-tts` audio locally so alarm fires offline/instantly
        var cachedAudioPath: String? = null
        if (ttsBase64.isNotEmpty()) {
            runCatching {
                val audioBytes = Base64.decode(ttsBase64, Base64.DEFAULT)
                val outFile = File(context.cacheDir, "tts_kick_$taskId.wav")
                FileOutputStream(outFile).use { it.write(audioBytes) }
                cachedAudioPath = outFile.absolutePath
            }
        }

        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return

        val intent = Intent(context, EscalationAlarmReceiver::class.java).apply {
            action = ACTION_TRIGGER_ESCALATION
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(EXTRA_ESCALATION_LEVEL, escalationLevel)
            putExtra(EXTRA_TTS_KICK_SCRIPT, ttsKickScript)
            putExtra(EXTRA_TTS_AUDIO_PATH, cachedAudioPath)
            putExtra(EXTRA_AUTO_OPEN_MIC, autoOpenMic)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // For `fullscreen_lock`, use setAlarmClock to guarantee Doze bypass & priority wakeup
        if (escalationLevel == "fullscreen_lock") {
            val showIntent = Intent(context, FullScreenLockActivity::class.java)
            val showPending = PendingIntent.getActivity(
                context,
                taskId.hashCode(),
                showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMs, showPending)
            alarmManager.setAlarmClock(clockInfo, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMs,
                pendingIntent
            )
        }
    }
}

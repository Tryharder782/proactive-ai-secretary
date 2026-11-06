package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.AndroidAlarmPlatform
import ai.lifemanager.escalator.escalation.EscalationAlarmReceiver
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.StoredAlarm
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object AlarmTestFixtures {
    fun wav(seconds: Int = 1): String {
        val length = 8000 * 2 * seconds
        val bytes = ByteBuffer.allocate(44 + length).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + length).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(length).put(ByteArray(length)).array()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun pending(context: Context, alarm: StoredAlarm, index: Int): PendingIntent? {
        val stage = alarm.stages().single { it.index == index }
        val intent = Intent(context, EscalationAlarmReceiver::class.java)
            .setAction(EscalationAlarmScheduler.ACTION_TRIGGER_ESCALATION)
            .setData(AndroidAlarmPlatform.identity(alarm, stage, "trigger"))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
    }
}

package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.AlarmAudioFiles
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run manually with am instrument; Gradle's managed test run uninstalls/wipes its target afterward. */
@RunWith(AndroidJUnit4::class)
class AlarmRebootProbe {
    @Test
    fun externalRebootProbe() = runBlocking {
        val mode = InstrumentationRegistry.getArguments().getString("alarmProbe")
        assumeTrue(mode in listOf("seed", "verify"))
        assumeTrue(Build.MODEL.startsWith("sdk_gphone"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val task = "afe17705-5f31-47fc-bfaf-57ba4166eaa8"
        val marker = File(context.filesDir, "a08-reboot-probe.json")
        if (mode == "seed") {
            EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(task,
                System.currentTimeMillis() + 10 * 60 * 1000, EscalationLevel.SOFT_PUSH, "Проверка восстановления", AlarmTestFixtures.wav(), false))
            val record = EscalationAlarmScheduler.current(context, task)!!
            marker.writeText(JSONObject().put("generation", record.generation).put("time", record.directive.triggerAtEpochMs).toString())
        } else {
            val expected = JSONObject(marker.readText())
            val record = EscalationAlarmScheduler.current(context, task)!! // Reads only; MUST NOT restore timers here.
            try {
                assertEquals(expected.getString("generation"), record.generation)
                assertEquals(expected.getLong("time"), record.directive.triggerAtEpochMs)
                assertTrue(AlarmAudioFiles(context).file(record)!!.isFile)
                // PendingIntent tokens do not survive reboot: only BOOT_COMPLETED recovery can recreate these.
                assertNotNull(AlarmTestFixtures.pending(context, record, 0))
                assertNotNull(AlarmTestFixtures.pending(context, record, 1))
            } finally {
                EscalationAlarmScheduler.cancel(context, task, record.generation)
                marker.delete()
            }
        }
    }
}

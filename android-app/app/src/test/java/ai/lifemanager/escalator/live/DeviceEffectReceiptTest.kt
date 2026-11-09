package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class DeviceEffectReceiptTest {
    @Test
    fun launchingClockNeverReportsTimerCompletionAndWireTypeIsAlwaysPresent() {
        val action = LiveToolAction.TaskCreated("task", "Перерыв", null, 30,
            generation = "generation", clockStatus = ClockTimerRequestStatus.REQUEST_SENT)
        val receipt = DeviceEffectReceipt.from("call-1", action)
        val wire = BackendJson.format.parseToJsonElement(BackendJson.format.encodeToString(receipt)).jsonObject
        assertEquals("device_result", wire["type"]!!.jsonPrimitive.content)
        assertEquals("call-1", wire["call_id"]!!.jsonPrimitive.content)
        assertEquals("armed", wire["reminder_status"]!!.jsonPrimitive.content)
        assertEquals("request_sent", wire["clock_status"]!!.jsonPrimitive.content)
        val failed = DeviceEffectReceipt.from("call-2", action.copy(clockStatus = ClockTimerRequestStatus.FAILED))
        assertEquals("armed", failed.reminderStatus)
        assertEquals("failed", failed.clockStatus)
    }

    @Test
    fun rejectionAndUnappliedServerResultsCannotClaimArmedReminder() {
        assertEquals("failed", DeviceEffectReceipt.from("call-1", LiveToolAction.Rejected("failed")).reminderStatus)
        val raw = LiveToolAction.TaskCreated("task", "Перерыв", null, 30)
        assertEquals("not_requested", DeviceEffectReceipt.from("call-2", raw).reminderStatus)
    }
}

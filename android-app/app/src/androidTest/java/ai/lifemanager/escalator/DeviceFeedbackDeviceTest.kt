package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.live.*
import ai.lifemanager.escalator.net.BackendJson
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime
import java.util.UUID

/** Runs alone without clearing app data, touching owner alarms, recording or calling a provider. */
@RunWith(AndroidJUnit4::class)
class DeviceFeedbackDeviceTest {
    @Test
    fun persistedReminderAndFailedClockLaunchProduceSeparateReceipts() = probe(typed = false)

    @Test
    fun typedTimerDoesNotLaunchExternalClockAndRetainsReplayReceipt() = probe(typed = true)

    private fun probe(typed: Boolean) = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val taskId = UUID.randomUUID().toString()
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) { throw ActivityNotFoundException("Injected unavailable Clock") }
        }
        var callbacks: LiveCallbacks? = null
        val receipts = mutableListOf<DeviceEffectReceipt>()
        val actions = mutableListOf<LiveToolAction>()
        val fake = object : LiveConnection {
            override fun start() {}
            override fun close() {}
            override fun sendDeviceReceipt(receipt: DeviceEffectReceipt) { receipts.add(receipt) }
        }
        val conversation = LiveConversation(context, null, "Receipt test", { false }, {}, {}, { actions.add(it) },
            createConnection = { callbacks = it; fake })
        try {
            conversation.start()
            callbacks!!.onState(LiveConnectionState(LiveConnectionState.Phase.CONNECTING, "test"))
            val deadline = OffsetDateTime.now().plusDays(1)
            val typedFields = if (typed) """, "kind":"timer", "alarm_directive":{"task_id":"$taskId","trigger_at_epoch_ms":${deadline.toInstant().toEpochMilli()},"escalation_level":"soft_push","tts_kick_script":"Test","auto_open_live_mic":false,"timer_seconds":30}""" else ""
            val payload = BackendJson.format.parseToJsonElement("""{
                "status":"created","task_id":"$taskId","title":"Receipt isolation test",
                "scheduled_at":"$deadline","escalation_level":"soft_push","timer_seconds":30$typedFields
            }""").jsonObject
            val event = LiveEvent.ToolResult("receipt-probe", "create_task", true, payload)
            callbacks!!.onEvent(event)
            val receipt = receipts.single()
            assertEquals("armed", receipt.reminderStatus)
            assertEquals(if (typed) "not_requested" else "failed", receipt.clockStatus)
            assertEquals(if (typed) 30 else null, EscalationAlarmScheduler.current(target, taskId)!!.directive.timerSeconds)
            assertNotNull(EscalationAlarmScheduler.current(target, taskId))
            callbacks!!.onEvent(event)
            assertEquals(receipt, receipts.last())
            assertEquals(2, receipts.size)
            assertTrue(actions.last() is LiveToolAction.Other)
            conversation.close()
            callbacks!!.onEvent(event)
            assertEquals(2, receipts.size)
        } finally {
            conversation.close()
            EscalationAlarmScheduler.current(target, taskId)?.let {
                assertTrue(EscalationAlarmScheduler.cancel(target, taskId, it.generation))
            }
            assertNull(EscalationAlarmScheduler.current(target, taskId))
        }
    }
}

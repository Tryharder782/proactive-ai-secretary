package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.live.*
import ai.lifemanager.escalator.net.*
import ai.lifemanager.escalator.net.dto.*
import ai.lifemanager.escalator.timers.*
import android.Manifest
import android.content.Intent
import android.app.job.JobScheduler
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.serialization.json.jsonObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TimerCancellationDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private suspend fun timer(at: Long = System.currentTimeMillis() + 60000): String = UUID.randomUUID().toString().also {
        EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(it, at,
            EscalationLevel.SOFT_PUSH, "Таймер завершён: Чай", autoOpenLiveMic = false, timerSeconds = 30))
    }
    private suspend fun clean(id: String) {
        EscalationAlarmScheduler.current(context, id)?.let { EscalationAlarmScheduler.cancel(context, id, it.generation) }
    }

    @Test fun liveCancellationStopsOnlyExactTimerCachesReceiptAndProtectsStudy() = runBlocking {
        val first = timer(); val second = timer(); val study = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(study, System.currentTimeMillis() + 60000,
                EscalationLevel.FULLSCREEN_LOCK, "Учёба", autoOpenLiveMic = false))
            val handler = LiveToolHandler.create(context, null, "")
            fun event(id: String, call: String) = LiveEvent.ToolResult(call, "cancel_timer", true, BackendJson.format.parseToJsonElement(
                """{"status":"server_stopped","task_id":"$id","end_reason":"cancelled","timer_cancellation":{"task_id":"$id","end_reason":"cancelled"}}""").jsonObject)
            val cancel = event(first, "cancel-1")
            val action = handler.handle(cancel)
            assertTrue(action is LiveToolAction.TimerCancelled)
            assertEquals("cancelled", handler.receiptFor(cancel, action).reminderStatus)
            assertNull(EscalationAlarmScheduler.current(context, first))
            assertNotNull(EscalationAlarmScheduler.current(context, second))
            val replay = handler.handle(cancel)
            assertTrue(replay is LiveToolAction.Other)
            assertEquals("cancelled", handler.receiptFor(cancel, replay).reminderStatus)
            assertTrue(handler.handle(event(study, "cancel-study")) is LiveToolAction.Rejected)
            assertNotNull(EscalationAlarmScheduler.current(context, study))
            try {
                EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(first, System.currentTimeMillis() + 60000,
                    EscalationLevel.SOFT_PUSH, "Поздний ответ", autoOpenLiveMic = false, timerSeconds = 30))
                fail("Cancelled timer was resurrected")
            } catch (_: IllegalArgumentException) { }
        } finally { clean(first); clean(second); clean(study) }
    }

    @Test fun restCancellationUsesLocalResultAndDropsUnverifiedSpeechAudio() = runBlocking {
        val id = timer()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body("""{"interaction_id":"cancel-1","spoken_reply":"Без проверки","tts_audio_base64":"stale","timer_cancellations":[{"task_id":"$id","end_reason":"cancelled"}]}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        try {
            val result = AndroidVoiceTurnClient.send(context, BackendOrchestratorRestClient("http://localhost", "fixture", http),
                "Отмени таймер", TriggerSource.POWER_BUTTON) as BackendResult.Success
            assertNull(result.warning)
            assertNull(result.value.ttsAudioBase64)
            assertTrue(result.value.spokenReply.contains("на этом телефоне"))
            assertNull(EscalationAlarmScheduler.current(context, id))
        } finally { clean(id); http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
    }

    @Test fun expiryStopSurvivesFailedSyncAndOnlyMatchingAckClearsPendingIntent() = runBlocking {
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val original = TimerSoundProvider.create
        TimerSoundProvider.create = { object : TimerSound { override fun start() = true; override fun close() {} } }
        val id = timer(System.currentTimeMillis() - 1000)
        var code = 503
        var wrong = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val ack = if (wrong) UUID.randomUUID().toString() else request.url.pathSegments[3]
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Fixture")
                .body("""{"task_id":"$ack","end_reason":"elapsed"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        try {
            val alarm = EscalationAlarmScheduler.current(context, id)!!
            EscalationAlarmScheduler.deliver(context, id, alarm.generation, 0)
            assertTrue(EscalationAlarmScheduler.stopTimerSignal(context, id, alarm.generation))
            assertNull(EscalationAlarmScheduler.current(context, id))
            assertTrue(EscalationAlarmScheduler.pendingTimerStops(context).getValue(id).serverPending)
            val client = BackendOrchestratorRestClient("http://localhost", "fixture", http)
            assertTrue(TimerStopSync.run(context, client))
            code = 200; wrong = true
            assertTrue(TimerStopSync.run(context, client))
            assertTrue(EscalationAlarmScheduler.pendingTimerStops(context).getValue(id).serverPending)
            wrong = false
            assertFalse(TimerStopSync.run(context, client))
            assertFalse(EscalationAlarmScheduler.pendingTimerStops(context).containsKey(id))
            EscalationAlarmScheduler.restore(context)
            assertNull(EscalationAlarmScheduler.current(context, id))
        } finally {
            clean(id); context.stopService(Intent(context, TimerRingingService::class.java))
            TimerSoundProvider.create = original
            http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll()
        }
    }

    @Test fun platformJobPersistsAndReconcilesStoppedTimerWithInjectedTransport() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val originalSound = TimerSoundProvider.create
        val originalClient = TimerSyncClientProvider.create
        TimerSoundProvider.create = { object : TimerSound { override fun start() = true; override fun close() {} } }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body("""{"task_id":"${request.url.pathSegments[3]}","end_reason":"elapsed"}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val id = timer(System.currentTimeMillis() - 1000)
        try {
            val alarm = EscalationAlarmScheduler.current(context, id)!!
            EscalationAlarmScheduler.deliver(context, id, alarm.generation, 0)
            assertTrue(EscalationAlarmScheduler.stopTimerSignal(context, id, alarm.generation))
            val scheduler = context.getSystemService(JobScheduler::class.java)!!
            assertTrue(scheduler.getPendingJob(17016)!!.isPersisted)
            assertTrue(scheduler.getPendingJob(17018)!!.isPeriodic)
            TimerSyncClientProvider.create = { BackendOrchestratorRestClient("http://localhost", "fixture", http) }
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cmd jobscheduler run -f ${context.packageName} 17016")).bufferedReader().use {
                assertTrue(it.readText().contains("Running job"))
            }
            withTimeout(15000) {
                while (EscalationAlarmScheduler.pendingTimerStops(context).containsKey(id)) delay(50)
            }
            assertNull(EscalationAlarmScheduler.current(context, id))
        } finally {
            clean(id); context.stopService(Intent(context, TimerRingingService::class.java))
            TimerSoundProvider.create = originalSound; TimerSyncClientProvider.create = originalClient
            http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll()
        }
    }
}

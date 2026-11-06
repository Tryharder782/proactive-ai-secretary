package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.AlarmAudioFiles
import ai.lifemanager.escalator.escalation.EscalationAlarmReceiver
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.EscalationForegroundService
import ai.lifemanager.escalator.escalation.EscalationPlayback
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.net.AndroidVoiceTurnClient
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TriggerSource
import android.Manifest
import android.app.Notification
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AlarmReliabilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun directive(task: String = UUID.randomUUID().toString(), at: Long = System.currentTimeMillis() + 3600000,
                          audio: String? = null) = AndroidAlarmDirective(task, at, EscalationLevel.SOFT_PUSH, "Тест напоминания", audio, false)

    private suspend fun cleanup(task: String) {
        EscalationAlarmScheduler.current(context, task)?.let { EscalationAlarmScheduler.cancel(context, task, it.generation) }
    }

    @Test
    fun collidingTaskHashesHaveDifferentPendingIntentsAndReplacementCancelsOldOnes() = runBlocking {
        val first = "Aa"
        val second = "BB"
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(first))
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(second))
            val a = EscalationAlarmScheduler.current(context, first)!!
            val b = EscalationAlarmScheduler.current(context, second)!!
            assertNotNull(AlarmTestFixtures.pending(context, a, 0))
            assertNotNull(AlarmTestFixtures.pending(context, a, 1))
            assertNotNull(AlarmTestFixtures.pending(context, b, 0))
            assertNotEquals(AlarmTestFixtures.pending(context, a, 0), AlarmTestFixtures.pending(context, b, 0))
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(first))
            assertNull(AlarmTestFixtures.pending(context, a, 0))
            assertNull(AlarmTestFixtures.pending(context, a, 1))
            assertFalse(EscalationAlarmScheduler.cancel(context, first, a.generation))
            assertNotNull(EscalationAlarmScheduler.current(context, first))
        } finally { cleanup(first); cleanup(second) }
    }

    @Test
    fun persistentAudioSurvivesRestoreAndIsCollectedOnCancellation() = runBlocking {
        val task = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task, audio = AlarmTestFixtures.wav()))
            val alarm = EscalationAlarmScheduler.current(context, task)!!
            val file = AlarmAudioFiles(context).file(alarm)!!
            assertTrue(file.isFile)
            assertTrue(file.canonicalPath.startsWith(context.filesDir.canonicalPath))
            assertFalse(file.canonicalPath.startsWith(context.cacheDir.canonicalPath))
            assertNull(alarm.directive.ttsAudioBase64)
            EscalationAlarmScheduler.restore(context)
            assertTrue(file.isFile)
            cleanup(task)
            assertFalse(file.exists())
            assertNull(AlarmTestFixtures.pending(context, alarm, 0))
            assertNull(AlarmTestFixtures.pending(context, alarm, 1))
        } finally { cleanup(task) }
    }

    @Test
    fun malformedOptionalAudioDoesNotDiscardTheReminder() = runBlocking {
        val task = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task, audio = "invalid-waveform"))
            val alarm = EscalationAlarmScheduler.current(context, task)!!
            assertNull(alarm.audioFileName)
            assertNotNull(AlarmTestFixtures.pending(context, alarm, 0))
            assertNotNull(AlarmTestFixtures.pending(context, alarm, 1))
        } finally { cleanup(task) }
    }

    @Test
    fun realExactAlarmDeliversSoftNotificationAndLeavesEscalationArmed() = runBlocking {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val task = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task, System.currentTimeMillis() + 1200))
            withTimeout(15000) {
                while (EscalationAlarmScheduler.current(context, task)?.completedStage != 0) delay(50)
            }
            val alert = context.getSystemService(NotificationManager::class.java).activeNotifications.single { it.tag == task }
            assertNull(alert.notification.fullScreenIntent)
            assertNotNull(alert.notification.contentIntent)
            val alarm = EscalationAlarmScheduler.current(context, task)!!
            assertNotNull(AlarmTestFixtures.pending(context, alarm, 1))
            assertFalse(EscalationAlarmScheduler.deliver(context, task, alarm.generation, 0))
        } finally { cleanup(task) }
    }

    @Test
    fun exactAlarmStartsOnlyMediaPlaybackAndStoppingItKeepsTaskNotification() = runBlocking {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val task = UUID.randomUUID().toString()
        val notifications = context.getSystemService(NotificationManager::class.java)
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task, System.currentTimeMillis() + 1200, AlarmTestFixtures.wav(10)))
            withTimeout(15000) {
                while (notifications.activeNotifications.none { it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 }) delay(50)
            }
            assertTrue(EscalationPlayback.active.value.isNotEmpty())
            val service = context.packageManager.getServiceInfo(ComponentName(context, EscalationForegroundService::class.java), 0)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.foregroundServiceType)
            context.stopService(Intent(context, EscalationForegroundService::class.java))
            withTimeout(5000) { while (EscalationPlayback.active.value.isNotEmpty()) delay(50) }
            assertTrue(notifications.activeNotifications.any { it.tag == task })
        } finally { context.stopService(Intent(context, EscalationForegroundService::class.java)); cleanup(task) }
    }

    @Test
    fun confirmedSprintCancelsSnapshotGenerationButPreservesAnInterveningReschedule() = runBlocking {
        val task = UUID.randomUUID().toString()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            // This local interceptor replaces HTTP completely; no DNS, socket or Gemini call occurs.
            runBlocking { EscalationAlarmScheduler.scheduleFromDirective(context, directive(task)) }
            val body = """{"interaction_id":"turn","spoken_reply":"Спринт начат","subagent_session":{"subagent_interaction_id":"study","task_id":"$task","model":"test-model","opening_question":"Вопрос?","time_limit_min":15}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task))
            val oldGeneration = EscalationAlarmScheduler.current(context, task)!!.generation
            val client = BackendOrchestratorRestClient("https://test.invalid", "test-token", http)
            val result = AndroidVoiceTurnClient.send(context, client, "Начать спринт", TriggerSource.POWER_BUTTON)
            assertTrue(result is BackendResult.Success)
            assertNotEquals(oldGeneration, EscalationAlarmScheduler.current(context, task)!!.generation)
            // A second response without an intervening new schedule may cancel the captured generation.
            val plain = OkHttpClient.Builder().addInterceptor { chain ->
                val body = """{"interaction_id":"turn-2","spoken_reply":"Спринт начат","subagent_session":{"subagent_interaction_id":"study","task_id":"$task","model":"test-model","opening_question":"Вопрос?","time_limit_min":15}}"""
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            }.build()
            try {
                AndroidVoiceTurnClient.send(context, BackendOrchestratorRestClient("https://test.invalid", "test-token", plain), "Начать спринт", TriggerSource.POWER_BUTTON)
                assertNull(EscalationAlarmScheduler.current(context, task))
            } finally { plain.dispatcher.executorService.shutdown(); plain.connectionPool.evictAll() }
        } finally { cleanup(task); http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
    }

    @Test
    fun fullscreenDirectiveUsesAlarmClockAndKeepsItsFutureDeadline() = runBlocking {
        val task = UUID.randomUUID().toString()
        val deadline = System.currentTimeMillis() + 120000
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task, deadline).copy(escalationLevel = EscalationLevel.FULLSCREEN_LOCK))
            val record = EscalationAlarmScheduler.current(context, task)!!
            assertEquals(1, record.stages().size)
            assertNotNull(AlarmTestFixtures.pending(context, record, 0))
            val clock = context.getSystemService(AlarmManager::class.java).nextAlarmClock!!
            assertEquals(deadline, clock.triggerTime)
            assertEquals(context.packageName, clock.showIntent.creatorPackage)
        } finally { cleanup(task) }
    }

    @Test
    fun escalationComponentsUseCredentialStorageAndNeverClaimMicrophoneFgs() {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertFalse(packageInfo.requestedPermissions.orEmpty().contains(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))
        assertFalse(packageInfo.requestedPermissions.orEmpty().contains(Manifest.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED))
        assertFalse(context.packageManager.getReceiverInfo(ComponentName(context, EscalationAlarmReceiver::class.java), 0).directBootAware)
        assertFalse(context.packageManager.getServiceInfo(ComponentName(context, EscalationForegroundService::class.java), 0).directBootAware)
        assertFalse(context.packageManager.getActivityInfo(ComponentName(context, FullScreenLockActivity::class.java), 0).directBootAware)
    }
}

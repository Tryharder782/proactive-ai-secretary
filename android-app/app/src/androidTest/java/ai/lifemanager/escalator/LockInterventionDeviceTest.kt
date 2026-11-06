package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.AndroidAlarmPlatform
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.EscalationPlayback
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.escalation.StoredAlarm
import ai.lifemanager.escalator.live.LiveCallbacks
import ai.lifemanager.escalator.live.LiveClientProvider
import ai.lifemanager.escalator.live.LiveConnection
import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.LiveEvent
import ai.lifemanager.escalator.live.LiveProtocol
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.study.StudyClientProvider
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class LockInterventionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val masteryReport =
        """{"status":"completed","mastery_score":90,"weak_spots":["Повторить формулы"],"summary_for_orchestrator":"Спринт выполнен"}"""

    @Test
    fun staleNotificationEntryFinishesWithoutShowingLockOrDismissingCurrentAlarm() = runBlocking {
        val task = UUID.randomUUID().toString()
        val staleGeneration = UUID.randomUUID().toString()
        try {
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(task, script = "Актуальное напоминание")
            )
            val current = EscalationAlarmScheduler.current(context, task)!!
            val staleIntent = launchIntent(
                alarm = current.copy(generation = staleGeneration),
                script = "Устаревшее напоминание"
            )
            ActivityScenario.launch<FullScreenLockActivity>(staleIntent).use { scenario ->
                await { scenario.state == Lifecycle.State.DESTROYED }
            }
            assertEquals(current.generation, EscalationAlarmScheduler.current(context, task)?.generation)
        } finally {
            cleanup(task)
        }
    }

    @Test
    fun concurrentTasksQueueAcrossReusedSingleTaskActivityWithoutMixingTutorOrVoiceState() = runBlocking {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val taskA = UUID.randomUUID().toString()
        val taskB = UUID.randomUUID().toString()
        val fakeStudy = FakeStudyBackend(taskA)
        val fakeLive = FakeLiveRuntime()
        val originalStudy = StudyClientProvider.createClient
        val originalLive = LiveClientProvider.factory
        val audio = context.getSystemService(AudioManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        StudyClientProvider.createClient = {
            BackendOrchestratorRestClient("http://localhost", "test-device", fakeStudy.http)
        }
        LiveClientProvider.factory = fakeLive.factory
        try {
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(taskA, level = EscalationLevel.FULLSCREEN_LOCK, script = "Напоминание задачи А")
            )
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(
                    taskB,
                    at = System.currentTimeMillis() - 1_000L,
                    level = EscalationLevel.VOICE_NAG,
                    script = "Напоминание задачи Б"
                )
            )
            val alarmA = EscalationAlarmScheduler.current(context, taskA)!!
            val alarmB = EscalationAlarmScheduler.current(context, taskB)!!
            assertTrue(EscalationAlarmScheduler.deliver(context, taskB, alarmB.generation, 0))
            val keyB = "${alarmB.generation}:0"
            EscalationPlayback.begin(keyB)

            ActivityScenario.launch<FullScreenLockActivity>(
                launchIntent(alarmA, script = "Напоминание задачи А")
            ).use { scenario ->
                var initialActivity: FullScreenLockActivity? = null
                scenario.onActivity { initialActivity = it }
                await { text("Напоминание задачи А") != null && text("Начать полный спринт") != null }
                click("Начать полный спринт")
                await { text("Вопрос по задаче А") != null }
                setAnswer("Черновик задачи А")

                // Deliver concurrent task B via real singleTask activity launch while task A's study sprint is active.
                val intentB = launchIntent(alarmB, level = "voice_nag", script = "Напоминание задачи Б")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(intentB)
                // Also deliver a stale/duplicate intent for task A; neither may disturb task A's sprint.
                scenario.onActivity {
                    assertEquals(initialActivity, it)
                    it.onNewIntent(
                        launchIntent(alarmA.copy(generation = UUID.randomUUID().toString()), script = "Старый А")
                    )
                }
                assertOpen(scenario)
                assertNotNull(text("Вопрос по задаче А"))
                assertNull(text("Напоминание задачи Б"))
                assertTrue(editable()?.text?.contains("Черновик задачи А") == true)

                // Recreate activity and verify both task A's draft and queued task B survive recreation.
                scenario.recreate()
                await { editable()?.text?.contains("Черновик задачи А") == true }
                assertNotNull(text("Вопрос по задаче А"))

                // Finish task A's study sprint with a server-confirmed mastery report.
                fakeStudy.reply = studyTurn("study-2", "Ответ по задаче А принят")
                click("Отправить ответ")
                await { text("Ответ по задаче А принят") != null }
                fakeStudy.reply = studyTurn("study-3", "Итог по задаче А", completed = true, finalReport = masteryReport)
                click("Завершить и получить отчёт")
                await { text("Спринт завершён") != null }
                click("Закрыть спринт")

                // Reused activity must transition in-place to queued task B without dismissing task B's alarm or playback.
                await { text("Напоминание задачи Б") != null }
                assertOpen(scenario)
                assertNull(text("Вопрос по задаче А"))
                assertEquals(alarmB.generation, EscalationAlarmScheduler.current(context, taskB)?.generation)
                assertTrue(keyB in EscalationPlayback.active.value)
                assertTrue(notifications.activeNotifications.any { it.tag == taskB })

                // Resolve task B via confirmed Live voice reschedule; only then may the activity finish.
                click("Договориться о переносе голосом")
                val liveCallbacks = fakeLive.ready(1)
                // Wrong task reschedule (task A) must be rejected while locked to task B.
                liveCallbacks.onEvent(toolResult("reschedule_task", rescheduleJson(taskA)))
                assertOpen(scenario)
                liveCallbacks.onEvent(toolResult("reschedule_task", rescheduleJson(taskB)))
                await { scenario.state == Lifecycle.State.DESTROYED }
                val replacementB = EscalationAlarmScheduler.current(context, taskB)
                assertNotNull(replacementB)
                assertNotEquals(alarmB.generation, replacementB!!.generation)
                assertFalse(keyB in EscalationPlayback.active.value)
            }
        } finally {
            EscalationPlayback.finishGeneration(
                EscalationAlarmScheduler.current(context, taskB)?.generation ?: ""
            )
            fakeLive.close()
            LiveClientProvider.factory = originalLive
            StudyClientProvider.createClient = originalStudy
            fakeStudy.shutdown()
            cleanup(taskA)
            cleanup(taskB)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
        }
    }

    @Test
    fun staleNotificationTapsAndReschedulesDuringActiveLockPreserveIsolation() = runBlocking {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val taskA = UUID.randomUUID().toString()
        val taskB = UUID.randomUUID().toString()
        val taskC = UUID.randomUUID().toString()
        val fakeLive = FakeLiveRuntime()
        val originalLive = LiveClientProvider.factory
        val audio = context.getSystemService(AudioManager::class.java)
        val savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        LiveClientProvider.factory = fakeLive.factory
        try {
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(taskA, script = "Первое напоминание А")
            )
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(taskB, script = "Первое напоминание Б")
            )
            EscalationAlarmScheduler.scheduleFromDirective(
                context,
                directive(taskC, script = "Первое напоминание В")
            )
            val alarmA1 = EscalationAlarmScheduler.current(context, taskA)!!
            val alarmB1 = EscalationAlarmScheduler.current(context, taskB)!!
            val alarmC1 = EscalationAlarmScheduler.current(context, taskC)!!

            ActivityScenario.launch<FullScreenLockActivity>(
                launchIntent(alarmA1, script = "Первое напоминание А")
            ).use { scenario ->
                await { text("Первое напоминание А") != null && text("Договориться о переносе голосом") != null }
                click("Договориться о переносе голосом")
                val callbacksA = fakeLive.ready(1)
                await { text("Микрофон включён") != null }

                // Queue task B and task C while task A's voice session is active.
                scenario.onActivity {
                    it.onNewIntent(launchIntent(alarmB1, script = "Первое напоминание Б"))
                    it.onNewIntent(launchIntent(alarmC1, script = "Первое напоминание В"))
                }
                assertNotNull(text("Первое напоминание А"))
                assertNotNull(text("Микрофон включён"))

                // Reschedule queued task B in storage before task A finishes -> queued alarmB1 becomes stale.
                EscalationAlarmScheduler.scheduleFromDirective(
                    context,
                    directive(taskB, at = System.currentTimeMillis() + 7_200_000L, script = "Будущее напоминание Б")
                )
                val alarmB2 = EscalationAlarmScheduler.current(context, taskB)!!
                assertNotEquals(alarmB1.generation, alarmB2.generation)

                // Tapping stale notification for alarmB1 during active lock must be ignored.
                scenario.onActivity {
                    it.onNewIntent(launchIntent(alarmB1, script = "Устаревшее напоминание Б"))
                }
                assertNotNull(text("Первое напоминание А"))

                // Resolve task A via confirmed Live reschedule -> skips stale alarmB1, preserves alarmB2, shows task C!
                callbacksA.onEvent(toolResult("reschedule_task", rescheduleJson(taskA)))
                await { text("Первое напоминание В") != null }
                assertOpen(scenario)
                assertEquals(alarmB2.generation, EscalationAlarmScheduler.current(context, taskB)?.generation)
                assertNotEquals(alarmA1.generation, EscalationAlarmScheduler.current(context, taskA)?.generation)

                // Now reschedule active task C in storage during active lock.
                EscalationAlarmScheduler.scheduleFromDirective(
                    context,
                    directive(taskC, script = "Обновлённое напоминание В")
                )
                val alarmC2 = EscalationAlarmScheduler.current(context, taskC)!!
                assertNotEquals(alarmC1.generation, alarmC2.generation)

                // Stale notification tap for alarmC1 is ignored.
                scenario.onActivity {
                    it.onNewIntent(launchIntent(alarmC1, script = "Старое напоминание В"))
                }
                await { text("Первое напоминание В") != null }

                // Delivering current notification intent for alarmC2 updates the active lock to alarmC2.
                scenario.onActivity {
                    it.onNewIntent(launchIntent(alarmC2, script = "Обновлённое напоминание В"))
                }
                await { text("Обновлённое напоминание В") != null }

                // Resolve alarmC2 via Live voice -> activity finishes and alarmB2 remains scheduled.
                click("Договориться о переносе голосом")
                val callbacksC = fakeLive.ready(2)
                callbacksC.onEvent(toolResult("reschedule_task", rescheduleJson(taskC)))
                await { scenario.state == Lifecycle.State.DESTROYED }
                assertEquals(alarmB2.generation, EscalationAlarmScheduler.current(context, taskB)?.generation)
                assertNotEquals(alarmC2.generation, EscalationAlarmScheduler.current(context, taskC)?.generation)
            }
        } finally {
            fakeLive.close()
            LiveClientProvider.factory = originalLive
            cleanup(taskA)
            cleanup(taskB)
            cleanup(taskC)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0)
        }
    }

    private fun directive(
        task: String,
        at: Long = System.currentTimeMillis() + 3_600_000L,
        level: EscalationLevel = EscalationLevel.VOICE_NAG,
        script: String = "Напоминание"
    ) = AndroidAlarmDirective(
        taskId = task,
        triggerAtEpochMs = at,
        escalationLevel = level,
        ttsKickScript = script,
        autoOpenLiveMic = false
    )

    private fun launchIntent(
        alarm: StoredAlarm,
        stageIndex: Int = 0,
        level: String = "fullscreen_lock",
        script: String = alarm.directive.ttsKickScript
    ): Intent {
        val stage = alarm.stages().firstOrNull { it.index == stageIndex }
            ?: StoredAlarm.Stage(stageIndex, alarm.directive.triggerAtEpochMs, alarm.directive.escalationLevel)
        return Intent(context, FullScreenLockActivity::class.java)
            .setData(AndroidAlarmPlatform.identity(alarm, stage, "view"))
            .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, alarm.taskId)
            .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, alarm.generation)
            .putExtra(EscalationAlarmScheduler.EXTRA_STAGE, stageIndex)
            .putExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL, level)
            .putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, script)
            .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
    }

    private suspend fun cleanup(task: String) {
        EscalationAlarmScheduler.current(context, task)?.let {
            EscalationPlayback.finishGeneration(it.generation)
            EscalationAlarmScheduler.cancel(context, task, it.generation)
        }
    }

    private fun rescheduleJson(task: String) =
        """{"status":"rescheduled","task_id":"$task","new_scheduled_at":"2030-01-01T12:00:00+09:00","snooze_count":1,"next_escalation_level":"fullscreen_lock","fallback_action":"15 минут учёбы"}"""

    private fun toolResult(name: String, result: String, ok: Boolean = true): LiveEvent.ToolResult =
        LiveProtocol.decode(
            """{"type":"tool_result","call_id":"${UUID.randomUUID()}","name":"$name","ok":$ok,"result":$result}"""
        ) as LiveEvent.ToolResult

    private fun studyTurn(id: String, reply: String, completed: Boolean = false, finalReport: String = "null") =
        """{"subagent_interaction_id":"$id","tutor_reply":"$reply","is_completed":$completed,"final_report":$finalReport}"""

    private fun assertOpen(scenario: ActivityScenario<FullScreenLockActivity>) =
        scenario.onActivity { assertFalse(it.isFinishing) }

    private fun text(value: String): AccessibilityNodeInfo? =
        find(instrumentation.uiAutomation.rootInActiveWindow) { it.text?.contains(value) == true }

    private fun editable(): AccessibilityNodeInfo? =
        find(instrumentation.uiAutomation.rootInActiveWindow) { it.isEditable }

    private fun find(
        node: AccessibilityNodeInfo?,
        matches: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (matches(node)) return node
        for (index in 0 until node.childCount) {
            find(node.getChild(index), matches)?.let { return it }
        }
        return null
    }

    private fun setAnswer(answer: String) {
        val field = editable() ?: error("Missing answer field")
        assertTrue(
            field.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, answer)
                }
            )
        )
        await { editable()?.text?.toString() == answer }
    }

    private fun click(value: String) {
        await { text(value) != null }
        var node = text(value)
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull(node)
        assertTrue(node!!.isEnabled)
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for lock UI condition")
    }

    private class FakeStudyBackend(val task: String) {
        val turns = CopyOnWriteArrayList<JsonObject>()
        @Volatile var reply =
            """{"subagent_interaction_id":"study-2","tutor_reply":"Следующий вопрос","is_completed":false,"final_report":null}"""
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath.contains("/study-session")) {
                return@addInterceptor Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(409)
                    .message("No active study session")
                    .body("""{"detail":"Нет активной сессии"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            val body = if (request.url.encodedPath.endsWith("/voice-turn")) {
                """{"interaction_id":"orchestrator-1","spoken_reply":"Начали","subagent_session":{"subagent_interaction_id":"study-1","task_id":"$task","model":"test-model","opening_question":"Вопрос по задаче А","time_limit_min":45}}"""
            } else {
                val buffer = Buffer()
                request.body!!.writeTo(buffer)
                turns.add(BackendJson.format.parseToJsonElement(buffer.readUtf8()).jsonObject)
                reply
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

        fun shutdown() {
            http.dispatcher.cancelAll()
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdown()
        }
    }

    private class FakeLiveRuntime : AutoCloseable {
        val connections = CopyOnWriteArrayList<FakeLiveConnection>()
        val factory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = { _, callbacks, _ ->
            FakeLiveConnection(callbacks).also(connections::add)
        }

        suspend fun ready(count: Int): LiveCallbacks {
            withTimeout(5_000) {
                while (connections.size < count || !connections[count - 1].ready.isCompleted) {
                    delay(20)
                }
            }
            return connections[count - 1].ready.await()
        }

        override fun close() {
            connections.forEach { it.close() }
        }
    }

    private class FakeLiveConnection(private val callbacks: LiveCallbacks) : LiveConnection {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ready = CompletableDeferred<LiveCallbacks>()
        val closed = AtomicBoolean(false)

        override fun start() {
            scope.launch {
                callbacks.onState(LiveConnectionState(LiveConnectionState.Phase.CONNECTING, "Подключение"))
                callbacks.onState(LiveConnectionState(LiveConnectionState.Phase.CONNECTED, "Микрофон включён"))
                ready.complete(callbacks)
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) scope.cancel()
        }
    }
}

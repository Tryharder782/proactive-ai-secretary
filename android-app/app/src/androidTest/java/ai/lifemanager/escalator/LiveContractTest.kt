package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.live.*
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.voice.DictationState
import ai.lifemanager.escalator.voice.ProactivePowerButtonSession
import ai.lifemanager.escalator.voice.QuickAssistOverlayActivity
import ai.lifemanager.escalator.voice.VoiceDictationCallbacks
import ai.lifemanager.escalator.voice.VoiceDictationClient
import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class LiveContractTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun lockRejectsLegacyFailureWrongTaskAndSyncThenReleasesOnlyAfterPersistedReschedule() = runBlocking {
        withLock { task, scenario, fake, callbacks ->
            callbacks.onEvent(LiveProtocol.decode("""{"type":"tool_call_executed","name":"reschedule_task","args":{"fallback_action":"Фальшивка"}}"""))
            assertOpen(scenario)
            callbacks.onEvent(frame("reschedule_task", reschedule(task), ok = false))
            assertOpen(scenario)
            callbacks.onEvent(frame("reschedule_task", reschedule(UUID.randomUUID().toString())))
            assertOpen(scenario)
            callbacks.onEvent(frame("reschedule_task", reschedule(task).replace("15 минут учёбы", " ")))
            assertOpen(scenario)
            val whenMs = System.currentTimeMillis() + 7200000
            callbacks.onEvent(frame("sync_android_alarm_state", sync(task, whenMs)))
            assertOpen(scenario)
            assertEquals(whenMs, EscalationAlarmScheduler.current(context, task)!!.directive.triggerAtEpochMs)
            // Cancellation alone cannot unlock, but a later actual committed result remains authoritative.
            callbacks.onEvent(LiveProtocol.decode("""{"type":"tool_cancelled","calls":[{"call_id":"commit","execution_state":"running"}]}"""))
            assertOpen(scenario)
            callbacks.onEvent(LiveProtocol.decode("""{"type":"tool_result","call_id":"commit","name":"reschedule_task","ok":true,"cancel_requested":true,"result":${reschedule(task)}}"""))
            await { scenario.state == Lifecycle.State.DESTROYED }
            val replacement = EscalationAlarmScheduler.current(context, task)!!
            assertEquals(Instant.parse("2030-01-01T03:00:00Z").toEpochMilli(), replacement.directive.triggerAtEpochMs)
            assertEquals(EscalationLevel.FULLSCREEN_LOCK, replacement.directive.escalationLevel)
            assertTrue(fake.connections.first().closed.get())
        }
    }

    @Test
    fun staleConnectionCannotOverwriteAnInterveningScheduleOrUnlock() = runBlocking {
        withLock { task, scenario, _, callbacks ->
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task))
            val newer = EscalationAlarmScheduler.current(context, task)!!
            callbacks.onEvent(frame("reschedule_task", reschedule(task)))
            assertOpen(scenario)
            assertEquals(newer.generation, EscalationAlarmScheduler.current(context, task)!!.generation)
            await { text("Сервер подтвердил команду, но напоминание") != null }
        }
    }

    @Test
    fun tutorQuestionRequiresServerSessionAndKeepsStudyScreenOpen() = runBlocking {
        withLock { task, scenario, _, callbacks ->
            callbacks.onEvent(frame("spawn_study_subagent", """{"opening_question":"Неподтверждённый вопрос"}"""))
            assertOpen(scenario)
            val payload = """{"status":"subagent_spawned","subagent_interaction_id":"study-1","opening_question":"Проверочный вопрос","subagent_session":{"task_id":"$task","subagent_interaction_id":"study-1","model":"test-model","opening_question":"Проверочный вопрос","time_limit_min":15}}"""
            callbacks.onEvent(frame("spawn_study_subagent", payload))
            await { text("Проверочный вопрос") != null }
            assertOpen(scenario)
            assertNull(EscalationAlarmScheduler.current(context, task))
        }
    }

    @Test
    fun overlayShowsConnectionFailureAndOffersAWorkingManualRetry() = runBlocking {
        var session: ProactivePowerButtonSession? = null
        val callbacks = java.util.concurrent.atomic.AtomicReference<VoiceDictationCallbacks>()
        val startCount = AtomicInteger()
        val closedCount = AtomicInteger()
        try {
            ActivityScenario.launch<QuickAssistOverlayActivity>(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName)).use { scenario ->
                scenario.onActivity { host ->
                    session = ProactivePowerButtonSession(host) { received ->
                        callbacks.set(received)
                        object : VoiceDictationClient {
                            override fun startListening() {
                                val attempt = startCount.incrementAndGet()
                                if (attempt == 1) {
                                    received.onState(DictationState(DictationState.Phase.ERROR, message = "Проверочная ошибка микрофона"))
                                } else {
                                    received.onState(DictationState(DictationState.Phase.LISTENING))
                                }
                            }
                            override fun stopListening() = Unit
                            override fun cancel() = Unit
                            override fun close() { closedCount.incrementAndGet() }
                        }
                    }
                    session!!.onCreate()
                    host.setContentView(session!!.onCreateContentView())
                    session!!.onShow(null, 0)
                }
                await { text("Проверочная ошибка микрофона") != null && text("Повторить") != null }
                click("Повторить")
                await { startCount.get() == 2 && text("Слушаю…") != null }
                assertTrue(closedCount.get() >= 1)
                scenario.onActivity { session!!.onHide(); session!!.onDestroy() }
            }
        } finally {
            instrumentation.runOnMainSync { session?.onDestroy(); session?.window?.dismiss() }
        }
        Unit
    }

    @Test
    fun pauseAndReconnectIgnoreOldTranscriptToolAndStateCallbacks() = runBlocking {
        withLock { task, scenario, fake, old ->
            val original = EscalationAlarmScheduler.current(context, task)!!
            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(fake.connections.first().closed.get())
            old.onEvent(frame("reschedule_task", reschedule(task)))
            old.onEvent(LiveEvent.Transcript("assistant", "Запоздалый ответ"))
            old.onState(LiveConnectionState(LiveConnectionState.Phase.CONNECTED, "Запоздалое подключение"))
            assertEquals(original.generation, EscalationAlarmScheduler.current(context, task)!!.generation)
            scenario.moveToState(Lifecycle.State.RESUMED)
            await { text("Договориться о переносе голосом") != null }
            click("Договориться о переносе голосом")
            val fresh = fake.ready(2)
            old.onEvent(frame("reschedule_task", reschedule(task)))
            assertNull(text("Запоздалый ответ"))
            assertNull(text("Запоздалое подключение"))
            assertOpen(scenario)
            assertEquals(original.generation, EscalationAlarmScheduler.current(context, task)!!.generation)
            fresh.onEvent(frame("reschedule_task", reschedule(task)))
            await { scenario.state == Lifecycle.State.DESTROYED }
        }
    }

    @Test
    fun closingOwnerCancelsAConfirmedToolWaitingForActualAlarmStorage() = runBlocking {
        withLock { task, _, _, _ ->
            val original = EscalationAlarmScheduler.current(context, task)!!
            val lifetime = LiveLifetime()
            val checking = CompletableDeferred<Unit>()
            val checks = AtomicInteger()
            val handler = LiveToolHandler.create(context, task, "Проверка") {
                if (checks.incrementAndGet() > 1) checking.complete(Unit)
                lifetime.checkActive()
            }
            val locked = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val holding = launch(Dispatchers.IO) {
                EscalationAlarmScheduler.ifCurrent(context, task, original.generation) { locked.complete(Unit); release.await() }
            }
            locked.await()
            var delivered = false
            val result = async(Dispatchers.IO) {
                lifetime.run { handler.handle(frame("reschedule_task", reschedule(task))); delivered = true }
            }
            try {
                withTimeout(5000) { checking.await() }
                lifetime.close()
                try { result.await(); fail("Closed owner completed a queued tool") } catch (_: CancellationException) { }
            } finally {
                lifetime.close()
                result.cancel()
                release.complete(Unit)
                holding.join()
            }
            assertFalse(delivered)
            assertEquals(original.generation, EscalationAlarmScheduler.current(context, task)!!.generation)
        }
    }

    private fun directive(task: String) = AndroidAlarmDirective(task, System.currentTimeMillis() + 3600000,
        EscalationLevel.VOICE_NAG, "Исходное напоминание", autoOpenLiveMic = false)

    private suspend fun withLock(block: suspend (String, ActivityScenario<FullScreenLockActivity>, FakeRuntime, LiveCallbacks) -> Unit) {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val task = UUID.randomUUID().toString()
        val original = LiveClientProvider.factory
        val fake = FakeRuntime()
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        LiveClientProvider.factory = fake.factory
        try {
            EscalationAlarmScheduler.scheduleFromDirective(context, directive(task))
            val record = EscalationAlarmScheduler.current(context, task)!!
            val intent = Intent(context, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, task)
                .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, record.generation)
                .putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, "Исходное напоминание")
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
            ActivityScenario.launch<FullScreenLockActivity>(intent).use { scenario ->
                await { text("Договориться о переносе голосом") != null }
                click("Договориться о переносе голосом")
                block(task, scenario, fake, fake.ready(1))
            }
        } finally {
            fake.close()
            LiveClientProvider.factory = original
            EscalationAlarmScheduler.current(context, task)?.let { EscalationAlarmScheduler.cancel(context, task, it.generation) }
            audio.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0)
        }
    }

    private fun reschedule(task: String) = """{"status":"rescheduled","task_id":"$task","new_scheduled_at":"2030-01-01T12:00:00+09:00","snooze_count":1,"next_escalation_level":"fullscreen_lock","fallback_action":"15 минут учёбы"}"""
    private fun sync(task: String, time: Long) = """{"status":"alarm_synced_to_device","trigger_at_epoch_ms":$time,"alarm_directive":{"task_id":"$task","trigger_at_epoch_ms":$time,"escalation_level":"voice_nag","tts_kick_script":"Обновлено","auto_open_live_mic":false}}"""
    private fun frame(name: String, result: String, ok: Boolean = true): LiveEvent.ToolResult = LiveProtocol.decode(
        """{"type":"tool_result","call_id":"${UUID.randomUUID()}","name":"$name","ok":$ok,"result":$result}"""
    ) as LiveEvent.ToolResult

    private fun assertOpen(scenario: ActivityScenario<FullScreenLockActivity>) { scenario.onActivity { assertFalse(it.isFinishing) } }
    private fun text(value: String): AccessibilityNodeInfo? = find(instrumentation.uiAutomation.rootInActiveWindow, value)
    private fun find(node: AccessibilityNodeInfo?, value: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.contains(value) == true) return node
        for (i in 0 until node.childCount) find(node.getChild(i), value)?.let { return it }
        return null
    }
    private fun click(value: String) {
        var node = text(value)
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull(node)
        assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private suspend fun await(condition: () -> Boolean) = withTimeout(10000) { while (!condition()) delay(50) }

    private class FakeRuntime : AutoCloseable {
        val connections = CopyOnWriteArrayList<FakeConnection>()
        val factory: (Context, LiveCallbacks, () -> Boolean) -> LiveConnection = { _, callbacks, _ ->
            FakeConnection(callbacks).also(connections::add)
        }
        suspend fun ready(count: Int): LiveCallbacks {
            withTimeout(5000) { while (connections.size < count || !connections[count - 1].ready.isCompleted) delay(20) }
            return connections[count - 1].ready.await()
        }
        override fun close() { connections.forEach { it.close() } }
    }

    private class FakeConnection(private val callbacks: LiveCallbacks) : LiveConnection {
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
        override fun close() { if (closed.compareAndSet(false, true)) scope.cancel() }
    }
}

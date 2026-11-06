package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.study.StudyClientProvider
import ai.lifemanager.escalator.study.StudySprintViewModel
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StudySprintUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val report = """{"status":"completed","mastery_score":85,"weak_spots":["Повторить дроби"],"summary_for_orchestrator":"Проверенный итог"}"""

    @Test
    fun textAnswersChainSessionsThenValidatedReportAloneEnablesClose() = withSprint { scenario, fake ->
        await { text("Первый учебный вопрос") != null }
        capture("active")
        assertNull(runBlocking { EscalationAlarmScheduler.current(context, fake.task) })
        setAnswer("Мой первый ответ")
        fake.reply = turn("study-2", "Второй учебный вопрос")
        click("Отправить ответ")
        await { text("Второй учебный вопрос") != null }
        assertEquals("study-1", fake.turns[0]["subagent_interaction_id"]!!.jsonPrimitive.content)
        assertEquals("Мой первый ответ", fake.turns[0]["user_answer"]!!.jsonPrimitive.content)
        assertEquals(setOf("task_id", "subagent_interaction_id", "user_answer"), fake.turns[0].keys)
        fake.reply = turn("study-3", "Без подтверждения", completed = true, finalReport = "{}")
        click("Завершить и получить отчёт")
        await { text("Сервер прислал некорректный ответ") != null }
        assertOpen(scenario)
        assertNull(text("Закрыть спринт"))
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        assertOpen(scenario)
        fake.reply = turn("study-3", "Проверенный итог", completed = true, finalReport = report)
        click("Завершить и получить отчёт")
        await { text("Спринт завершён") != null }
        assertNotNull(text("Освоение: 85%"))
        assertNotNull(text("Повторить дроби"))
        capture("report")
        assertEquals("study-2", fake.turns.last()["subagent_interaction_id"]!!.jsonPrimitive.content)
        assertTrue(fake.turns.last()["finish_sprint"]!!.jsonPrimitive.boolean)
        assertOpen(scenario)
        click("Закрыть спринт")
        await { scenario.state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun recreationKeepsDraftDeadlineAndPendingRequestWithoutDuplicateMutation() = withSprint { scenario, fake ->
        await { text("Первый учебный вопрос") != null }
        var deadline = 0L
        scenario.onActivity { deadline = ViewModelProvider(it)[StudySprintViewModel::class.java].sprint.state.value.deadlineElapsedMs }
        setAnswer("Сохраняемый черновик")
        scenario.recreate()
        await { editable()?.text?.contains("Сохраняемый черновик") == true }
        scenario.onActivity {
            assertEquals(deadline, ViewModelProvider(it)[StudySprintViewModel::class.java].sprint.state.value.deadlineElapsedMs)
        }
        fake.reply = turn("study-2", "Ответ после пересоздания")
        fake.gate = CountDownLatch(1)
        click("Отправить ответ")
        await { fake.turns.size == 1 }
        scenario.recreate()
        assertOpen(scenario)
        assertEquals(1, fake.turns.size)
        fake.gate!!.countDown()
        await { text("Ответ после пересоздания") != null }
        scenario.onActivity {
            val state = ViewModelProvider(it)[StudySprintViewModel::class.java].sprint.state.value
            assertEquals("study-2", state.session!!.subagentInteractionId)
            assertEquals(deadline, state.deadlineElapsedMs)
            assertFalse(state.busy)
        }
        fake.gate = null
        fake.reply = turn("study-3", "Проверенный итог", true, report)
        click("Завершить и получить отчёт")
        await { text("Спринт завершён") != null }
        scenario.recreate()
        await { text("Спринт завершён") != null }
        assertEquals(2, fake.turns.size)
        click("Закрыть спринт")
        await { scenario.state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun dictationFillsEditableDraftWithoutSendingAndCancellationKeepsIt() = withSprint { scenario, fake ->
        await { text("Первый учебный вопрос") != null }
        setAnswer("Черновик")
        val result = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("Продиктованный ответ"))
        val monitor = Instrumentation.ActivityMonitor(IntentFilter(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            Instrumentation.ActivityResult(Activity.RESULT_OK, result), true)
        instrumentation.addMonitor(monitor)
        try {
            click("Продиктовать")
            await { editable()?.text?.contains("Продиктованный ответ") == true }
            assertEquals(1, monitor.hits)
        } finally { instrumentation.removeMonitor(monitor) }
        assertTrue(editable()!!.text.contains("Черновик"))
        assertTrue(fake.turns.isEmpty())
        val cancel = Instrumentation.ActivityMonitor(IntentFilter(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true)
        instrumentation.addMonitor(cancel)
        try {
            click("Продиктовать")
            await { text("Диктовка отменена") != null }
        } finally { instrumentation.removeMonitor(cancel) }
        assertTrue(editable()!!.text.contains("Продиктованный ответ"))
        assertTrue(fake.turns.isEmpty())
        assertOpen(scenario)
    }

    @Test
    fun serverFailureKeepsDraftAndOriginalSessionForManualRetry() = withSprint { scenario, fake ->
        await { text("Первый учебный вопрос") != null }
        setAnswer("Ответ при сбое")
        fake.code = 409
        click("Отправить ответ")
        await { text("Состояние задачи изменилось") != null }
        assertTrue(editable()!!.text.contains("Ответ при сбое"))
        assertOpen(scenario)
        fake.code = 200
        fake.reply = turn("study-2", "Ответ принят после повтора")
        click("Отправить ответ")
        await { text("Ответ принят после повтора") != null }
        assertEquals(fake.turns[0], fake.turns[1])
    }

    @Test
    fun commitThenDisconnectOnAnswerAndFinishRecoversFromServerState() = withSprint { scenario, fake ->
        await { text("Первый учебный вопрос") != null }
        setAnswer("Ответ после обрыва")
        fake.code = 403
        fake.recoveryCode = 200
        fake.recoveryReply = """{"task_id":"${fake.task}","status":"in_progress","subagent_session":{"subagent_interaction_id":"study-2","task_id":"${fake.task}","model":"test-model","opening_question":"Второй вопрос после восстановления","time_limit_min":45},"last_answer":"Ответ после обрыва","deadline_epoch_ms":${System.currentTimeMillis() + 600_000},"remaining_seconds":600,"is_completed":false,"final_report":null}"""
        click("Отправить ответ")
        await { text("Второй вопрос после восстановления") != null }
        assertNotNull(text("Ваш последний ответ: Ответ после обрыва"))
        assertEquals("", editable()?.text?.toString().orEmpty())
        assertOpen(scenario)

        fake.recoveryReply = """{"task_id":"${fake.task}","status":"completed","subagent_session":null,"last_answer":"","deadline_epoch_ms":null,"remaining_seconds":null,"is_completed":true,"final_report":$report}"""
        click("Завершить и получить отчёт")
        await { text("Спринт завершён") != null }
        assertNotNull(text("Освоение: 85%"))
        assertOpen(scenario)
        click("Закрыть спринт")
        await { scenario.state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun freshEntryRecoversActiveSessionWithZeroRemainingTimeWithoutUnlockingAndRecoversCompletedReport() {
        val fake = FakeBackend()
        val original = StudyClientProvider.createClient
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        fake.recoveryCode = 200
        fake.recoveryReply = """{"task_id":"${fake.task}","status":"in_progress","subagent_session":{"subagent_interaction_id":"study-recovered","task_id":"${fake.task}","model":"test-model","opening_question":"Вопрос при истекшем таймере","time_limit_min":15},"last_answer":"Предыдущий ответ","deadline_epoch_ms":${System.currentTimeMillis() - 5_000},"remaining_seconds":0,"is_completed":false,"final_report":null}"""
        StudyClientProvider.createClient = { BackendOrchestratorRestClient("http://localhost", "test-device", fake.http) }
        try {
            val intent = Intent(context, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, fake.task)
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
            ActivityScenario.launch<FullScreenLockActivity>(intent).use { scenario ->
                await { text("Вопрос при истекшем таймере") != null }
                await { text("Время спринта истекло") != null }
                assertNotNull(text("Ваш последний ответ: Предыдущий ответ"))
                assertOpen(scenario)
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                assertOpen(scenario)

                fake.code = 502
                fake.recoveryCode = 502
                click("Завершить и получить отчёт")
                await { text("Обновить состояние спринта") != null }
                assertOpen(scenario)

                fake.recoveryCode = 200
                fake.recoveryReply = """{"task_id":"${fake.task}","status":"completed","subagent_session":null,"last_answer":"","deadline_epoch_ms":null,"remaining_seconds":null,"is_completed":true,"final_report":$report}"""
                click("Обновить состояние спринта")
                await { text("Спринт завершён") != null }
                assertNotNull(text("Освоение: 85%"))
                assertOpen(scenario)
                click("Закрыть спринт")
                await { scenario.state == Lifecycle.State.DESTROYED }
            }
        } finally {
            StudyClientProvider.createClient = original
            fake.http.dispatcher.cancelAll()
            fake.http.connectionPool.evictAll()
            fake.http.dispatcher.executorService.shutdown()
            audio.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0)
        }
    }

    private fun withSprint(block: (ActivityScenario<FullScreenLockActivity>, FakeBackend) -> Unit) {
        val fake = FakeBackend()
        val original = StudyClientProvider.createClient
        val audio = context.getSystemService(AudioManager::class.java)
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        StudyClientProvider.createClient = { BackendOrchestratorRestClient("http://localhost", "test-device", fake.http) }
        try {
            runBlocking { EscalationAlarmScheduler.scheduleFromDirective(context, AndroidAlarmDirective(fake.task,
                System.currentTimeMillis() + 3600000, EscalationLevel.FULLSCREEN_LOCK, "Учебная проверка", autoOpenLiveMic = false)) }
            val generation = runBlocking { EscalationAlarmScheduler.current(context, fake.task)!!.generation }
            val intent = Intent(context, FullScreenLockActivity::class.java)
                .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, fake.task)
                .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, generation)
                .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, false)
            ActivityScenario.launch<FullScreenLockActivity>(intent).use { scenario ->
                await { text("Начать полный спринт") != null }
                click("Начать полный спринт")
                block(scenario, fake)
            }
        } finally {
            fake.gate?.countDown()
            StudyClientProvider.createClient = original
            fake.http.dispatcher.cancelAll()
            fake.http.connectionPool.evictAll()
            fake.http.dispatcher.executorService.shutdown()
            runBlocking { EscalationAlarmScheduler.current(context, fake.task)?.let {
                EscalationAlarmScheduler.cancel(context, fake.task, it.generation)
            } }
            audio.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0)
        }
    }

    private fun turn(id: String, reply: String, completed: Boolean = false, finalReport: String = "null") =
        """{"subagent_interaction_id":"$id","tutor_reply":"$reply","is_completed":$completed,"final_report":$finalReport}"""

    private inner class FakeBackend {
        val task = UUID.randomUUID().toString()
        val turns = CopyOnWriteArrayList<JsonObject>()
        @Volatile var reply = turn("study-2", "Следующий вопрос")
        @Volatile var code = 200
        @Volatile var recoveryReply = """{"detail":"Нет активной сессии"}"""
        @Volatile var recoveryCode = 409
        @Volatile var gate: CountDownLatch? = null
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body: String
            var status = 200
            if (request.url.encodedPath.contains("/study-session")) {
                body = recoveryReply
                status = recoveryCode
            } else if (request.url.encodedPath.endsWith("/voice-turn")) {
                body = """{"interaction_id":"orchestrator-1","spoken_reply":"Начали","subagent_session":{"subagent_interaction_id":"study-1","task_id":"$task","model":"test-model","opening_question":"Первый учебный вопрос","time_limit_min":45}}"""
            } else {
                val buffer = Buffer()
                request.body!!.writeTo(buffer)
                turns.add(BackendJson.format.parseToJsonElement(buffer.readUtf8()).jsonObject)
                check(gate?.await(10, TimeUnit.SECONDS) != false)
                body = reply
                status = code
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
    }

    private fun assertOpen(scenario: ActivityScenario<FullScreenLockActivity>) = scenario.onActivity { assertFalse(it.isFinishing) }
    private fun capture(name: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "screencap -p /data/local/tmp/assistant-study-$name.png")).use { it.readBytes() }
    }
    private fun text(value: String): AccessibilityNodeInfo? = find(instrumentation.uiAutomation.rootInActiveWindow) { it.text?.contains(value) == true }
    private fun editable(): AccessibilityNodeInfo? = find(instrumentation.uiAutomation.rootInActiveWindow) { it.isEditable }
    private fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (matches(node)) return node
        for (index in 0 until node.childCount) find(node.getChild(index), matches)?.let { return it }
        return null
    }
    private fun setAnswer(answer: String) {
        val field = editable() ?: error("Missing answer field")
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, answer)
        }))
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
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for study UI")
    }
}

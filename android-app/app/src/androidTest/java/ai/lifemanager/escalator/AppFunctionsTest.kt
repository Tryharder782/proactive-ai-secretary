package ai.lifemanager.escalator

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.mcp.AppFunctionClientProvider
import ai.lifemanager.escalator.mcp.ProactiveMcpAppFunctionService
import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import android.os.ParcelFileDescriptor
import androidx.appfunctions.*
import androidx.appfunctions.metadata.AppFunctionMetadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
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
class AppFunctionsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val schedule = ProactiveMcpAppFunctionService.FUNCTION_ID_SCHEDULE_SMART_TASK
    private val reschedule = ProactiveMcpAppFunctionService.FUNCTION_ID_RESCHEDULE_FREEFORM
    private val homework = ProactiveMcpAppFunctionService.FUNCTION_ID_DELEGATE_HOMEWORK
    private val study = ProactiveMcpAppFunctionService.FUNCTION_ID_START_EXAM_PREP
    private val timer = ProactiveMcpAppFunctionService.FUNCTION_ID_START_TIMER
    private val cancelTimer = ProactiveMcpAppFunctionService.FUNCTION_ID_CANCEL_TIMER
    private val ids = setOf(schedule, reschedule, homework, study, timer, cancelTimer)

    @Test fun cancelFunctionStopsExactTimerThroughIdempotentRoute() = withBackend { manager, functions, fake ->
        val directive = ai.lifemanager.escalator.net.dto.AndroidAlarmDirective(fake.task, System.currentTimeMillis() + 60000,
            ai.lifemanager.escalator.net.dto.EscalationLevel.SOFT_PUSH, "Чай", autoOpenLiveMic = false, timerSeconds = 60)
        EscalationAlarmScheduler.scheduleFromDirective(context, directive)
        fake.reply = """{"task_id":"${fake.task}","end_reason":"cancelled"}"""
        val result = execute(manager, functions.getValue(cancelTimer)) { setString("taskId", fake.task) }
        assertEquals("Таймер остановлен на сервере и на этом телефоне.", result)
        assertNull(EscalationAlarmScheduler.current(context, fake.task))
        assertEquals("/api/v1/timers/${fake.task}/stop", fake.paths.single())
        assertEquals("cancelled", fake.requests.single()["reason"]!!.jsonPrimitive.content)
        assertEquals("Bearer test-device", fake.headers.single())
        val again = execute(manager, functions.getValue(cancelTimer)) { setString("taskId", fake.task) }
        assertEquals(result, again)
    }

    @Test
    fun platformIndexesGeneratedInventoryAndRequiredParameterDescriptions() = runBlocking {
        val manager = requireNotNull(AppFunctionManager.getInstance(context))
        val functions = indexed(manager)
        assertEquals(ids, functions.keys)
        for (function in functions.values) {
            assertTrue(function.description.isNotBlank())
            assertTrue(function.parameters.all { it.description.isNotBlank() })
            assertFalse(function.parameters.any { it.name == "appFunctionContext" })
        }
        val listing = shell("cmd app_function list-app-functions --package ${context.packageName}")
        ids.forEach { assertTrue(it, listing.contains(it)) }
        assertTrue(listing.contains(ProactiveMcpAppFunctionService::class.java.name))
        context.assets.open("proactive_app_functions.xml").bufferedReader().use { input ->
            val xml = input.readText()
            assertEquals(ids.size, "<appfunction>".toRegex().findAll(xml).count())
        }
        assertTrue(context.assets.open("app_functions_schema.xsd").use { it.read() >= 0 })
        context.resources.getXml(R.xml.app_function_metadata).use { parser ->
            while (parser.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) parser.next()
            assertEquals("AppFunctionAppMetadata", parser.name)
            val instructions = parser.getAttributeValue("http://schemas.android.com/apk/res-auto", "instructions")
            assertTrue(instructions.contains("confirmed backend result"))
        }
    }

    @Test
    fun systemExecutionRoutesAllFourFunctionsAndAppliesOnlyConfirmedAlarmEffects() = withBackend { manager, functions, fake ->
        fake.reply = confirmedAlarm(fake.task)
        val result = execute(manager, functions.getValue(schedule)) {
            setString("title", "Учебная задача")
            setString("category", "study_exam")
            setString("scheduledAtIso", "2030-01-01T12:00:00+09:00")
        }
        assertEquals("Подтверждено сервером", result)
        assertNotNull(EscalationAlarmScheduler.current(context, fake.task))
        assertTrue(fake.requests.last()["voice_transcript"]!!.jsonPrimitive.content.contains("45 мин"))
        assertEquals(setOf("voice_transcript"), fake.requests.last().keys)

        fake.reply = confirmed()
        execute(manager, functions.getValue(reschedule)) { setString("freeformVoiceExcuse", "Перенеси учебную задачу: задержался") }
        assertEquals("alarm_negotiation", fake.requests.last()["trigger_source"]!!.jsonPrimitive.content)
        execute(manager, functions.getValue(homework)) {
            setString("subject", "Алгебра")
            setString("assignmentDetails", "Разобрать упражнение 5")
            setString("readyByIso", "2030-01-01T15:00:00Z")
        }
        assertTrue(fake.requests.last()["voice_transcript"]!!.jsonPrimitive.content.contains("Разобрать упражнение 5"))
        fake.reply = confirmed().dropLast(1) + ",\"subagent_session\":{\"task_id\":\"${fake.task}\",\"subagent_interaction_id\":\"study-1\",\"model\":\"test-model\",\"opening_question\":\"Вопрос\",\"time_limit_min\":45}}"
        execute(manager, functions.getValue(study)) { setString("taskId", fake.task); setString("topic", "Дроби") }
        assertTrue(fake.requests.last()["voice_transcript"]!!.jsonPrimitive.content.contains("45 минут"))
        assertNull(EscalationAlarmScheduler.current(context, fake.task))
        assertEquals(4, fake.requests.size)
        assertTrue(fake.headers.all { it == "Bearer test-device" })
        assertTrue(fake.paths.all { it == "/api/v1/orchestrator/voice-turn" })
    }

    @Test
    fun timerFunctionForwardsExactSecondsAndConfirmsTheActualLocalEffect() = withBackend { manager, functions, fake ->
        fake.reply = confirmed().dropLast(1) + ",\"alarm_directive\":{\"task_id\":\"${fake.task}\",\"trigger_at_epoch_ms\":1893466800000,\"escalation_level\":\"soft_push\",\"tts_kick_script\":\"Чай\",\"auto_open_live_mic\":false,\"timer_seconds\":30}}"
        val result = execute(manager, functions.getValue(timer)) { setInt("seconds", 30); setString("title", "Чай") }
        assertEquals("Таймер сохранён на этом телефоне: 30 с.", result)
        assertEquals(30, EscalationAlarmScheduler.current(context, fake.task)!!.directive.timerSeconds)
        assertTrue(fake.requests.single()["voice_transcript"]!!.jsonPrimitive.content.contains("30 секунд"))
        val data = AppFunctionData.Builder(functions.getValue(timer).parameters, functions.getValue(timer).packageMetadata.components)
            .setInt("seconds", 0).build()
        assertTrue(manager.executeAppFunction(ExecuteAppFunctionRequest(context.packageName, timer, data)) is ExecuteAppFunctionResponse.Error)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun missingAndInvalidArgumentsAreRejectedBeforeAnyBackendCall() = withBackend { manager, functions, fake ->
        val nativeError = shell("cmd app_function execute-app-function --package ${context.packageName} --function $schedule --parameters {} --timeout-duration 5")
        assertTrue(nativeError, nativeError.contains("1001"))
        val metadata = functions.getValue(schedule)
        val parameters = AppFunctionData.Builder(metadata.parameters, metadata.packageMetadata.components)
            .setString("title", "Задача").setString("category", "study_exam")
            .setString("scheduledAtIso", "2030-01-01T12:00:00Z").setInt("durationMin", 0).build()
        val result = manager.executeAppFunction(ExecuteAppFunctionRequest(context.packageName, schedule, parameters))
        assertTrue(result is ExecuteAppFunctionResponse.Error)
        assertTrue((result as ExecuteAppFunctionResponse.Error).error is AppFunctionInvalidArgumentException)
        assertTrue(fake.requests.isEmpty())
        assertNull(EscalationAlarmScheduler.current(context, fake.task))
    }

    @Test
    fun backendFailureReturnsRussianFailureWithoutSchedulingOrReplaying() = withBackend { manager, functions, fake ->
        fake.code = 503
        fake.reply = "private-provider-details"
        val result = execute(manager, functions.getValue(reschedule)) { setString("freeformVoiceExcuse", "Перенеси задачу") }
        assertTrue(result.contains("HTTP 503"))
        assertFalse(result.contains("private-provider-details"))
        assertFalse(result.contains("test-device"))
        assertEquals(1, fake.requests.size)
        assertNull(EscalationAlarmScheduler.current(context, fake.task))
    }

    @Test
    fun callerCancellationReachesHttpWithoutApplyingALateAlarm() = withBackend { manager, functions, fake ->
        fake.reply = confirmedAlarm(fake.task)
        fake.gate = CountDownLatch(1)
        val pending = launch {
            execute(manager, functions.getValue(reschedule)) { setString("freeformVoiceExcuse", "Перенеси задачу") }
        }
        withTimeout(10000) { while (fake.requests.isEmpty()) delay(25) }
        pending.cancelAndJoin()
        withTimeout(10000) { while (fake.cancelled.count != 0L) delay(25) }
        fake.gate!!.countDown()
        withTimeout(5000) { while (fake.finished.count != 0L) delay(25) }
        assertNull(EscalationAlarmScheduler.current(context, fake.task))
        assertEquals(1, fake.requests.size)
    }

    private suspend fun indexed(manager: AppFunctionManager): Map<String, AppFunctionMetadata> = withTimeout(20000) {
        var functions: List<AppFunctionMetadata>
        do {
            functions = manager.searchAppFunctions(AppFunctionSearchSpec(packageNames = setOf(context.packageName)))
            if (functions.size != ids.size) delay(200)
        } while (functions.size != ids.size)
        functions.associateBy { it.name.functionIdentifier }
    }

    private suspend fun execute(manager: AppFunctionManager, metadata: AppFunctionMetadata,
        parameters: AppFunctionData.Builder.() -> Unit): String {
        val data = AppFunctionData.Builder(metadata.parameters, metadata.packageMetadata.components).apply(parameters).build()
        val result = manager.executeAppFunction(ExecuteAppFunctionRequest(context.packageName, metadata.name.functionIdentifier, data))
        assertTrue("Unexpected function response: $result", result is ExecuteAppFunctionResponse.Success)
        return requireNotNull((result as ExecuteAppFunctionResponse.Success).returnValue.getString(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE))
    }

    private fun withBackend(block: suspend CoroutineScope.(AppFunctionManager, Map<String, AppFunctionMetadata>, FakeBackend) -> Unit) = runBlocking {
        val original = AppFunctionClientProvider.createClient
        val fake = FakeBackend()
        AppFunctionClientProvider.createClient = { BackendOrchestratorRestClient("http://localhost", "test-device", fake.http) }
        try {
            val manager = requireNotNull(AppFunctionManager.getInstance(context))
            block(manager, indexed(manager), fake)
        } finally {
            fake.gate?.countDown()
            AppFunctionClientProvider.createClient = original
            fake.http.dispatcher.cancelAll()
            fake.http.connectionPool.evictAll()
            fake.http.dispatcher.executorService.shutdown()
            EscalationAlarmScheduler.current(context, fake.task)?.let { EscalationAlarmScheduler.cancel(context, fake.task, it.generation) }
        }
    }

    private fun confirmed() = """{"interaction_id":"turn-1","spoken_reply":"Подтверждено сервером"}"""
    private fun confirmedAlarm(task: String) = confirmed().dropLast(1) + ",\"alarm_directive\":{\"task_id\":\"$task\",\"trigger_at_epoch_ms\":1893466800000,\"escalation_level\":\"voice_nag\",\"tts_kick_script\":\"Проверка\",\"auto_open_live_mic\":false}}"
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    private class FakeBackend {
        val task = UUID.randomUUID().toString()
        val requests = CopyOnWriteArrayList<JsonObject>()
        val headers = CopyOnWriteArrayList<String>()
        val paths = CopyOnWriteArrayList<String>()
        val cancelled = CountDownLatch(1)
        val finished = CountDownLatch(1)
        @Volatile var reply = ""
        @Volatile var code = 200
        @Volatile var gate: CountDownLatch? = null
        val http = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun canceled(call: Call) { cancelled.countDown() }
            override fun callFailed(call: Call, ioe: java.io.IOException) { finished.countDown() }
            override fun callEnd(call: Call) { finished.countDown() }
        }).addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            headers.add(request.header("Authorization").orEmpty())
            paths.add(request.url.encodedPath)
            requests.add(BackendJson.format.parseToJsonElement(buffer.readUtf8()).jsonObject)
            check(gate?.await(15, TimeUnit.SECONDS) != false)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Fixture")
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build()
    }
}

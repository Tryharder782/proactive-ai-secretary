package ai.lifemanager.escalator.net

import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.materials.SharedStudyMaterialDraft
import ai.lifemanager.escalator.net.dto.AppUsageBucketInput
import ai.lifemanager.escalator.net.dto.AppUsageSyncRequest
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.FinanceSettingsUpdateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionCreateRequest
import ai.lifemanager.escalator.net.dto.FinanceTransactionUpdateRequest
import ai.lifemanager.escalator.net.dto.IdeaCreateRequest
import ai.lifemanager.escalator.net.dto.IdeaUpdateRequest
import ai.lifemanager.escalator.net.dto.StudyMaterialUpsertRequest
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.SubagentTurnRequest
import ai.lifemanager.escalator.net.dto.TriggerSource
import ai.lifemanager.escalator.net.dto.TurnAttachmentRequest
import ai.lifemanager.escalator.net.dto.VoiceTurnResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class BackendOrchestratorRestClientTest {
    @Test
    fun ordinaryQuestionUsesReadOnlyRouteAndRejectsUnknownRouting() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"route":"answer","answer":"Токио.","model":"configured-model","weather":[],"usage":{}}"""))
        val response = client.answerQuestion("Столица Японии?")
        assertTrue(response is BackendResult.Success)
        assertEquals("Токио.", (response as BackendResult.Success).value.answer)
        val request = server.takeRequest()
        assertEquals("/prefix/api/v1/assistant/question", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        assertEquals("Столица Японии?", kotlinx.serialization.json.Json.parseToJsonElement(request.body.readUtf8()).jsonObject["question"]?.jsonPrimitive?.content)
        server.enqueue(MockResponse().setBody("""{"route":"execute_anything","answer":"Готово"}"""))
        assertTrue(client.answerQuestion("Вопрос") is BackendResult.Failure)
        server.takeRequest()

        val pdf = TurnAttachmentRequest(dataBase64 = "JVBERi0=", mimeType = "application/pdf", filename = "doc.pdf")
        server.enqueue(MockResponse().setBody("""{"route":"answer","answer":"Ок.","model":"configured-model","weather":[],"usage":{}}"""))
        val multiRes = client.answerQuestion("Разбери", attachments = listOf(pdf))
        assertTrue(multiRes is BackendResult.Success)
        val multiJson = kotlinx.serialization.json.Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue(multiJson.containsKey("attachments"))
        assertTrue(multiJson["attachments"].toString().contains("doc.pdf"))
    }

    @Test
    fun liveSessionImageSyncUsesPostToAttachAndDeleteToClear() = runBlocking {
        val img = AttachedImagePayload("ZmFrZQ==", "image/jpeg", 720, 1600, 4)
        server.enqueue(MockResponse().setBody("""{"status":"attached","has_image":true,"image_bytes":4}"""))
        val attached = client.syncLiveSessionImage("sess-9", img)
        assertTrue(attached is BackendResult.Success)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/prefix/api/v1/live-voice/sess-9/image", postReq.path)
        assertEquals("Bearer $token", postReq.getHeader("Authorization"))
        val postJson = kotlinx.serialization.json.Json.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals("ZmFrZQ==", postJson["image_base64"]?.jsonPrimitive?.content)
        assertEquals("image/jpeg", postJson["image_mime_type"]?.jsonPrimitive?.content)

        server.enqueue(MockResponse().setBody("""{"status":"cleared","has_image":false}"""))
        val cleared = client.syncLiveSessionImage("sess-9", null)
        assertTrue(cleared is BackendResult.Success)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/prefix/api/v1/live-voice/sess-9/image", delReq.path)
        assertEquals("Bearer $token", delReq.getHeader("Authorization"))

        assertTrue(client.syncLiveSessionImage("  ", img) is BackendResult.Failure)
    }

    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var client: BackendOrchestratorRestClient
    private val token = "test-device-token"
    private val valid = """{"interaction_id":"turn-2","spoken_reply":"Готово"}"""
    private val alarm = """{"task_id":"task-1","trigger_at_epoch_ms":1800000000000,"escalation_level":"fullscreen_lock","tts_kick_script":"Пора"}"""
    private val withAlarm get() = valid.dropLast(1) + ",\"alarm_directive\":$alarm}"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        http = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).build()
        client = BackendOrchestratorRestClient(server.url("/prefix/").toString(), token, http)
    }

    @After
    fun tearDown() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
        server.shutdown()
    }

    private suspend fun turn(onAlarm: (ai.lifemanager.escalator.net.dto.AndroidAlarmDirective) -> Unit = {}): BackendResult<VoiceTurnResponse> =
        client.sendVoiceTurn("Перенеси задачу", TriggerSource.ALARM_NEGOTIATION, "turn-1") { onAlarm(it) }

    @Test
    fun systemStatusUsesDeviceAuthenticationAndRejectsInvalidRevision() = runBlocking {
        val revision = "a".repeat(40)
        server.enqueue(MockResponse().setBody("""{"build":{"api_version":"2026.11.1","revision":"$revision","google_genai_version":"2.34.0"},"provider_status":"not_checked"}"""))
        val result = client.fetchSystemStatus() as BackendResult.Success
        assertEquals(revision, result.value.build.revision)
        assertEquals("not_checked", result.value.providerStatus)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/prefix/api/v1/system/status", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        server.enqueue(MockResponse().setBody("""{"build":{"api_version":"1","revision":"untrusted","google_genai_version":"2.34.0"},"provider_status":"not_checked"}"""))
        assertTrue(client.fetchSystemStatus() is BackendResult.Failure)
    }

    @Test fun timerStopRequiresMatchingTypedAcknowledgementAndDoesNotReplayFailures() = runBlocking {
        val id = java.util.UUID.randomUUID().toString()
        server.enqueue(MockResponse().setBody("""{"task_id":"$id","end_reason":"cancelled"}"""))
        assertTrue(client.stopTimer(id) is BackendResult.Success)
        val request = server.takeRequest()
        assertEquals("/prefix/api/v1/timers/$id/stop", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        assertEquals("cancelled", BackendJson.format.parseToJsonElement(request.body.readUtf8()).jsonObject["reason"]!!.jsonPrimitive.content)
        server.enqueue(MockResponse().setBody("""{"task_id":"${java.util.UUID.randomUUID()}","end_reason":"elapsed"}"""))
        assertTrue(client.stopTimer(id, "elapsed") is BackendResult.Failure)
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        assertTrue(client.stopTimer(id) is BackendResult.Failure)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun voiceRequestHasBearerAndOnlyContractFieldsAndAcceptsOptionalDefaults() = runBlocking {
        server.enqueue(MockResponse().setBody(valid.dropLast(1) + ",\"future_field\":true}"))
        val result = turn() as BackendResult.Success
        assertEquals("turn-2", result.value.interactionId)
        assertTrue(result.value.executedActions.isEmpty())
        assertNull(result.value.alarmDirective)
        assertNull(result.value.ttsAudioBase64)
        assertNull(result.warning)
        assertEquals("Готово", result.userMessage())
        val request = server.takeRequest(3, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/prefix/api/v1/orchestrator/voice-turn", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val payload = BackendJson.format.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(setOf("voice_transcript", "trigger_source", "previous_interaction_id"), payload.keys)
        assertEquals("Перенеси задачу", payload["voice_transcript"]!!.jsonPrimitive.content)
        assertEquals("alarm_negotiation", payload["trigger_source"]!!.jsonPrimitive.content)
        assertEquals("turn-1", payload["previous_interaction_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun firstTurnDoesNotSendSessionOrHistory() = runBlocking {
        server.enqueue(MockResponse().setBody(valid))
        client.sendVoiceTurn("Привет", TriggerSource.POWER_BUTTON, onAlarmDirective = {})
        val payload = BackendJson.format.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals(setOf("voice_transcript"), payload.keys)
    }

    @Test
    fun sendVoiceTurnSerializesMultipleAttachments() = runBlocking {
        server.enqueue(MockResponse().setBody(valid))
        val items = listOf(
            TurnAttachmentRequest(dataBase64 = "iVBORw==", mimeType = "image/png", filename = "photo.png"),
            TurnAttachmentRequest(dataBase64 = "JVBERi0=", mimeType = "application/pdf", filename = "notes.pdf")
        )
        val result = client.sendVoiceTurn(
            transcript = "Посмотри",
            triggerSource = TriggerSource.TEXT_INPUT,
            attachments = items,
            synthesizeReplyAudio = false,
            onAlarmDirective = {}
        )
        assertTrue(result is BackendResult.Success)
        val body = BackendJson.format.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue(body.containsKey("attachments"))
        val encoded = body["attachments"].toString()
        assertTrue(encoded.contains("photo.png"))
        assertTrue(encoded.contains("notes.pdf"))
    }

    @Test
    fun appliesEveryTimerDirectiveAndKeepsTryingAfterOneLocalFailure() = runBlocking {
        val first = alarm.replace("fullscreen_lock", "soft_push").dropLast(1) + ",\"auto_open_live_mic\":false,\"timer_seconds\":30}"
        val second = first.replace("task-1", "task-2").replace("\"timer_seconds\":30", "\"timer_seconds\":180")
        server.enqueue(MockResponse().setBody(valid.dropLast(1) + ",\"alarm_directive\":$second,\"alarm_directives\":[$first,$second]}"))
        val applied = mutableListOf<String>()
        val result = turn { directive ->
            applied.add(directive.taskId)
            if (directive.taskId == "task-1") throw IOException("Local scheduling failure")
        } as BackendResult.Success
        assertEquals(listOf("task-1", "task-2"), applied)
        assertEquals(BackendResult.Kind.LOCAL_ALARM, result.warning!!.kind)
        assertEquals(listOf(30, 180), result.value.alarmDirectives.map { it.timerSeconds })
    }

    @Test
    fun fullResponseDecodesNestedContractsBeforeArmingAlarmExactlyOnce() = runBlocking {
        val session = """{"subagent_interaction_id":"study-1","task_id":"task-1","model":"server-model","opening_question":"Вопрос?","time_limit_min":15}"""
        server.enqueue(MockResponse().setBody(withAlarm.dropLast(1) + ",\"subagent_session\":$session,\"executed_actions\":[{\"name\":\"sync_android_alarm_state\",\"ok\":true}],\"tts_audio_base64\":null}"))
        var armed = 0
        val result = turn {
            armed++
            assertEquals("task-1", it.taskId)
            assertEquals(1800000000000, it.triggerAtEpochMs)
            assertEquals(EscalationLevel.FULLSCREEN_LOCK, it.escalationLevel)
            assertTrue(it.autoOpenLiveMic)
            assertNull(it.ttsAudioBase64)
        } as BackendResult.Success
        assertEquals(1, armed)
        assertEquals("Вопрос?", result.value.subagentSession!!.openingQuestion)
        assertEquals("server-model", result.value.subagentSession!!.model)
        assertEquals(1, result.value.executedActions.size)
    }

    @Test
    fun httpErrorsCannotArmAlarmsOrLeakResponseBodies() = runBlocking {
        for (code in listOf(307, 401, 403, 408, 409, 422, 429, 500, 503)) {
            server.enqueue(MockResponse().setResponseCode(code).setHeader("Location", server.url("/elsewhere"))
                .setHeader("Retry-After", "0")
                .setBody(withAlarm.dropLast(1) + ",\"secret\":\"private-provider-detail\"}"))
            val result = turn { fail("An HTTP error must not schedule an alarm") } as BackendResult.Failure
            assertEquals(BackendResult.Kind.HTTP, result.kind)
            assertEquals(code, result.httpStatus)
            assertFalse(result.userMessage().contains("private-provider-detail"))
            assertFalse(result.message.contains(token))
        }
        assertEquals(9, server.requestCount)
    }

    @Test
    fun invalidSuccessfulBodiesNeverProduceSuccessOrSideEffects() = runBlocking {
        val bodies = listOf("", "{}", "null", "<html>Oops</html>", valid.dropLast(1),
            """{"interaction_id":"","spoken_reply":"Готово"}""",
            """{"interaction_id":"turn-2","spoken_reply":null}""",
            withAlarm.replace("fullscreen_lock", "unknown_level"),
            withAlarm.replace("1800000000000", "0"),
            withAlarm.dropLast(1) + ",\"subagent_session\":{}}")
        for (body in bodies) {
            server.enqueue(MockResponse().setBody(body))
            val result = turn { fail("Invalid response must not arm alarms") } as BackendResult.Failure
            assertEquals(body, BackendResult.Kind.INVALID_RESPONSE, result.kind)
            assertTrue(result.userMessage().contains("некорректный ответ"))
        }
    }

    @Test
    fun connectionFailureIsTypedAndUserVisible() = runBlocking {
        server.shutdown()
        val result = turn() as BackendResult.Failure
        assertEquals(BackendResult.Kind.NETWORK, result.kind)
        assertTrue(result.userMessage().contains("Проверьте интернет"))
    }

    @Test
    fun timeoutDoesNotClaimTheActionFailedOrRetryIt() = runBlocking {
        client = BackendOrchestratorRestClient(server.url("/").toString(), token,
            http.newBuilder().readTimeout(100, TimeUnit.MILLISECONDS).build())
        server.enqueue(MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setBody(valid))
        val result = turn() as BackendResult.Failure
        assertEquals(BackendResult.Kind.TIMEOUT, result.kind)
        assertTrue(result.message.contains("неизвестен"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun disconnectedBodyIsNetworkFailureWithoutArmingAlarm() = runBlocking {
        server.enqueue(MockResponse().setBody(withAlarm).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertEquals(BackendResult.Kind.NETWORK,
            (turn { fail("Truncated body") } as BackendResult.Failure).kind)
    }

    @Test
    fun localPermissionFailurePreservesConfirmedActionAndAddsWarning() = runBlocking {
        server.enqueue(MockResponse().setBody(withAlarm))
        val result = turn { throw SecurityException("private-platform-detail") } as BackendResult.Success
        assertEquals("turn-2", result.value.interactionId)
        assertEquals(BackendResult.Kind.LOCAL_ALARM, result.warning!!.kind)
        assertTrue(result.userMessage().startsWith("Готово\n\n"))
        assertTrue(result.userMessage().contains("не все сигналы установлены"))
        assertTrue(result.messageWithWarning("Вопрос?").contains(result.warning!!.message))
        assertFalse(result.userMessage().contains("private-platform-detail"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun alarmCallbackCancellationIsNotConvertedToWarning() = runBlocking {
        server.enqueue(MockResponse().setBody(withAlarm))
        try {
            turn { throw CancellationException("Caller cancelled") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            // Expected; no synthetic success or error message.
        }
    }

    @Test
    fun cancellingBeforeHeadersCancelsActualHttpCall() = runBlocking {
        val call = AtomicReference<Call>()
        client = BackendOrchestratorRestClient(server.url("/").toString(), token,
            Call.Factory { http.newCall(it).also(call::set) })
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = async(Dispatchers.Default) { turn { fail("Cancelled request") } }
        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        request.cancelAndJoin()
        assertTrue(call.get().isCanceled())
        assertTrue(request.isCancelled)
    }

    @Test
    fun cancellingDuringBodyReadCancelsCallAndCannotScheduleAlarm() = runBlocking {
        val bodyStarted = CountDownLatch(1)
        val call = AtomicReference<Call>()
        val observed = http.newBuilder().eventListener(object : EventListener() {
            override fun responseBodyStart(call: Call) { bodyStarted.countDown() }
        }).build()
        client = BackendOrchestratorRestClient(server.url("/").toString(), token,
            Call.Factory { observed.newCall(it).also(call::set) })
        // MockWebServer throttles the incoming request too; let it through in one chunk.
        val slowBody = withAlarm.dropLast(1) + ",\"padding\":\"${"x".repeat(8192)}\"}"
        server.enqueue(MockResponse().setBody(slowBody).throttleBody(512, 100, TimeUnit.MILLISECONDS))
        val request = async(Dispatchers.Default) { turn { fail("Cancelled body must not arm alarms") } }
        assertTrue(bodyStarted.await(3, TimeUnit.SECONDS))
        request.cancelAndJoin()
        assertTrue(call.get().isCanceled())
        assertTrue(request.isCancelled)
    }

    @Test
    fun studyTurnSendsTaskSessionAndAnswerAndDecodesReport() = runBlocking {
        val report = """{"status":"completed","mastery_score":80,"weak_spots":["Дроби"],"summary_for_orchestrator":"Завершено"}"""
        server.enqueue(MockResponse().setBody("""{"subagent_interaction_id":"study-2","tutor_reply":"Отлично","is_completed":true,"final_report":$report}"""))
        val taskId = "9af8cb4d-b7c3-4078-9b85-3799633097aa"
        val result = client.sendStudyTurn(SubagentTurnRequest(taskId, "study-1", "Ответ", true)) as BackendResult.Success
        assertTrue(result.value.isCompleted)
        assertEquals("study-2", result.value.subagentInteractionId)
        assertEquals(BackendJson.format.parseToJsonElement(report), result.value.finalReport)
        val request = server.takeRequest()
        assertEquals("/prefix/api/v1/subagent/study-turn", request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
        val payload = BackendJson.format.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(setOf("task_id", "subagent_interaction_id", "user_answer", "finish_sprint"), payload.keys)
        assertEquals(taskId, payload["task_id"]!!.jsonPrimitive.content)
        assertEquals("study-1", payload["subagent_interaction_id"]!!.jsonPrimitive.content)
        assertEquals("Ответ", payload["user_answer"]!!.jsonPrimitive.content)
        assertEquals("true", payload["finish_sprint"]!!.jsonPrimitive.content)
    }

    @Test
    fun studyDefaultsAndErrorsUseSameTransportRules() = runBlocking {
        val request = SubagentTurnRequest("task-1", "study-1", "Ответ")
        server.enqueue(MockResponse().setBody("""{"subagent_interaction_id":"study-2","tutor_reply":"Дальше"}"""))
        val result = client.sendStudyTurn(request) as BackendResult.Success
        assertFalse(result.value.isCompleted)
        assertNull(result.value.finalReport)
        server.enqueue(MockResponse().setBody("{}"))
        assertEquals(BackendResult.Kind.INVALID_RESPONSE, (client.sendStudyTurn(request) as BackendResult.Failure).kind)
        server.enqueue(MockResponse().setResponseCode(409))
        assertEquals(409, (client.sendStudyTurn(request) as BackendResult.Failure).httpStatus)
    }

    @Test
    fun studyCompletionRejectsMissingMistypedOrInvalidReports() = runBlocking {
        val report = """{"status":"completed","mastery_score":80,"weak_spots":["Дроби"],"summary_for_orchestrator":"Завершено"}"""
        val valid = """{"subagent_interaction_id":"study-2","tutor_reply":"Итог","is_completed":true,"final_report":$report}"""
        val request = SubagentTurnRequest("task-1", "study-1", "", true)
        val invalid = listOf(
            valid.replace("\"is_completed\":true", "\"is_completed\":\"true\""),
            valid.replace("\"is_completed\":true", "\"is_completed\":false"),
            valid.replace("\"is_completed\":true,", ""),
            valid.replace(report, "null"), valid.replace(report, "{}"),
            valid.replace("\"mastery_score\":80", "\"mastery_score\":\"80\""),
            valid.replace("\"mastery_score\":80", "\"mastery_score\":80.5"),
            valid.replace("\"mastery_score\":80", "\"mastery_score\":101"),
            valid.replace("\"completed\"", "\"pending\""),
            valid.replace("\"Дроби\"", "true"), valid.replace("\"Дроби\"", "\" \""),
            valid.replace("\"Завершено\"", "\" \""),
            valid.replace("\"status\":\"completed\"", "\"status\":\"completed\",\"extra\":1"),
            valid.replace("\"study-2\"", "true"))
        for (body in invalid) {
            server.enqueue(MockResponse().setBody(body))
            assertEquals(body, BackendResult.Kind.INVALID_RESPONSE, (client.sendStudyTurn(request) as BackendResult.Failure).kind)
        }
        // Unexpected completion on an answer is not permission to dismiss the lock either.
        server.enqueue(MockResponse().setBody(valid))
        assertEquals(BackendResult.Kind.INVALID_RESPONSE,
            (client.sendStudyTurn(request.copy(finishSprint = false)) as BackendResult.Failure).kind)
    }

    @Test
    fun malformedConfiguredUrlReturnsTypedFailureWithoutRequest() = runBlocking {
        client = BackendOrchestratorRestClient("not a URL", token, http)
        assertEquals(BackendResult.Kind.CONFIGURATION, (turn() as BackendResult.Failure).kind)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun studyMaterialsUploadAndListUseTypedContracts() = runBlocking {
        assertEquals("Компьютерные сети", SharedStudyMaterialDraft.normalizeHeader("  Компьютерные   сети \n"))
        assertEquals("Строка 1\nСтрока 2", SharedStudyMaterialDraft.normalizeContent("Строка 1  \r\nСтрока 2  \r\n"))

        val itemJson = """
            {
              "id": "mat-1",
              "subject_tag": "Компьютерные сети",
              "title": "Билеты BGP",
              "char_count": 4800,
              "token_estimate": 1200,
              "cache_eligible": true,
              "created_at_iso": "2026-11-07T14:00:00Z"
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(itemJson))
        val upload = client.uploadStudyMaterial(
            StudyMaterialUpsertRequest(
                subjectTag = "Компьютерные сети",
                title = "Билеты BGP",
                content = "Протокол BGP использует TCP порт 179."
            )
        ) as BackendResult.Success
        assertEquals("mat-1", upload.value.id)
        assertTrue(upload.value.cacheEligible)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/prefix/api/v1/study-materials", postReq.path)

        server.enqueue(MockResponse().setBody("""{"items":[$itemJson]}"""))
        val list = client.fetchStudyMaterials() as BackendResult.Success
        assertEquals(1, list.value.items.size)
        assertEquals("Билеты BGP", list.value.items[0].title)
        val getReq = server.takeRequest()
        assertEquals("GET", getReq.method)
        assertEquals("/prefix/api/v1/study-materials", getReq.path)
    }

    @Test
    fun todayTasksFetchParsesTasksSnoozeHistoryAndEscalation() = runBlocking {
        val todayJson = """
            {
              "timezone": "Europe/Moscow",
              "current_resistance_level": 4,
              "tasks": [
                {
                  "id": "task-1",
                  "title": "Сети: BGP",
                  "category": "study_exam",
                  "status": "snoozed",
                  "scheduled_at_local_iso": "2026-11-07T21:00+03:00",
                  "deadline_local_iso": "2026-11-08T12:00+03:00",
                  "duration_min": 45,
                  "escalation_level": "fullscreen_lock",
                  "snooze_count": 2,
                  "excuse_history": [
                    {
                      "timestamp": "2026-11-07T15:00:00Z",
                      "excuse": "Устал после пар",
                      "new_scheduled_at": "2026-11-07T21:00+03:00"
                    }
                  ],
                  "fallback_action": "15 минут разбора BGP",
                  "delegatable_to_ai": false,
                  "homework_ready": false
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(todayJson))
        val res = client.fetchTodayTasks() as BackendResult.Success
        assertEquals("Europe/Moscow", res.value.timezone)
        assertEquals(4, res.value.currentResistanceLevel)
        assertEquals(1, res.value.tasks.size)
        val item = res.value.tasks[0]
        assertEquals("Сети: BGP", item.title)
        assertEquals(EscalationLevel.FULLSCREEN_LOCK, item.escalationLevel)
        assertEquals(2, item.snoozeCount)
        assertEquals("Устал после пар", item.excuseHistory[0].excuse)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/prefix/api/v1/tasks/today", req.path)
    }

    @Test
    fun homeworkArtifactDownloadAndReviewUseTypedContracts() = runBlocking {
        server.enqueue(MockResponse().setBody("# Лабораторная работа\nГотовый черновик."))
        val draft = client.fetchHomeworkArtifact("task-hw-1") as BackendResult.Success
        assertEquals("# Лабораторная работа\nГотовый черновик.", draft.value)
        val getReq = server.takeRequest()
        assertEquals("GET", getReq.method)
        assertEquals("/prefix/api/v1/tasks/task-hw-1/artifact", getReq.path)

        server.enqueue(MockResponse().setBody("""{"task_id":"task-hw-1","status":"completed","reviewed":true}"""))
        val reviewed = client.markHomeworkReviewed("task-hw-1") as BackendResult.Success
        assertEquals("task-hw-1", reviewed.value.taskId)
        assertEquals("completed", reviewed.value.status)
        assertTrue(reviewed.value.reviewed)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/prefix/api/v1/tasks/task-hw-1/artifact/review", postReq.path)

        server.enqueue(
            MockResponse().setBody(
                """{"task_id":"task-1","title":"Зал","status":"completed","actual_duration_min":75,"already_terminal":false}"""
            )
        )
        val completed = client.completeTask("task-1", actualDurationMin = 75, completionNote = "Отлично потренил") as BackendResult.Success
        assertEquals("completed", completed.value.status)
        assertEquals(75, completed.value.actualDurationMin)
        val completeReq = server.takeRequest()
        assertEquals("POST", completeReq.method)
        assertEquals("/prefix/api/v1/tasks/task-1/complete", completeReq.path)
        val completePayload = BackendJson.format.parseToJsonElement(completeReq.body.readUtf8()).jsonObject
        assertEquals(75, completePayload["actual_duration_min"]?.jsonPrimitive?.content?.toInt())

        server.enqueue(
            MockResponse().setBody(
                """{"task_id":"task-2","title":"Встреча","status":"cancelled","already_terminal":false}"""
            )
        )
        val cancelled = client.cancelTask("task-2", reason = "Перенесли на пятницу") as BackendResult.Success
        assertEquals("cancelled", cancelled.value.status)
        val cancelReq = server.takeRequest()
        assertEquals("POST", cancelReq.method)
        assertEquals("/prefix/api/v1/tasks/task-2/cancel", cancelReq.path)
    }

    @Test
    fun fetchScheduleBriefingParsesCurrentNextAndNudgeMode() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "timezone": "Asia/Tokyo",
                  "generated_at_local_iso": "2026-11-16T13:30+09:00",
                  "in_quiet_hours": false,
                  "nudge_mode": "soft_nudge",
                  "current_task": {
                    "task_id": "t-now",
                    "title": "Project: API фиксация",
                    "category": "project",
                    "status": "pending",
                    "scheduled_at_local_iso": "2026-11-16T13:00+09:00",
                    "ends_at_local_iso": "2026-11-16T14:00+09:00",
                    "duration_min": 60,
                    "escalation_level": "soft_push",
                    "criticality": "ordinary"
                  },
                  "next_task": {
                    "task_id": "t-next",
                    "title": "Intermediate Microeconomics",
                    "category": "study_exam",
                    "status": "pending",
                    "scheduled_at_local_iso": "2026-11-16T14:05+09:00",
                    "ends_at_local_iso": "2026-11-16T15:20+09:00",
                    "duration_min": 75,
                    "escalation_level": "soft_push",
                    "criticality": "ordinary",
                    "recurrence_rule": "mon,wed"
                  },
                  "free_window_until_next_min": 5,
                  "upcoming_tasks": [],
                  "delegation_candidates": [],
                  "spoken_briefing": "Сейчас по плану: Project: API фиксация (до 14:00). Дальше в 14:05: Intermediate Microeconomics."
                }
                """.trimIndent()
            )
        )
        val res = client.fetchScheduleBriefing() as BackendResult.Success
        assertEquals("Asia/Tokyo", res.value.timezone)
        assertEquals("soft_nudge", res.value.nudgeMode)
        assertEquals("Project: API фиксация", res.value.currentTask?.title)
        assertEquals("Intermediate Microeconomics", res.value.nextTask?.title)
        assertEquals(5, res.value.freeWindowUntilNextMin)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/prefix/api/v1/schedule/briefing", req.path)
    }

    @Test
    fun clientDiagnosticsReporterSendsBearerAndPayload() {
        server.enqueue(MockResponse().setBody("""{"accepted":true}"""))
        val payload = ClientDiagnosticsReporter.buildPayload(
            source = "power_button_live",
            level = "error",
            code = "live_connection_error",
            message = "Голосовая связь прервана.",
            details = "code=1011"
        )
        val ok = ClientDiagnosticsReporter.sendSync(server.url("/prefix").toString(), token, payload, http)
        assertTrue(ok)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/prefix/api/v1/diagnostics/client-events", req.path)
        assertEquals("Bearer $token", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("power_button_live"))
        assertTrue(body.contains("live_connection_error"))
    }

    @Test
    fun multimodalQuestionAndTextOrchestratorTurnSendImageAndRespectCancellation() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"route":"orchestrator_required","kind":"action","answer":"Передать планировщику.","model":"configured","weather":[],"usage":{}}"""
            )
        )
        val qResult = client.answerQuestion("Поставь задачу", "AAAA", "image/png") as BackendResult.Success
        assertEquals("orchestrator_required", qResult.value.route)
        assertEquals("action", qResult.value.kind)
        val qReq = server.takeRequest()
        val qPayload = BackendJson.format.parseToJsonElement(qReq.body.readUtf8()).jsonObject
        assertEquals("Поставь задачу", qPayload["question"]?.jsonPrimitive?.content)
        assertEquals("AAAA", qPayload["image_base64"]?.jsonPrimitive?.content)
        assertEquals("image/png", qPayload["image_mime_type"]?.jsonPrimitive?.content)

        server.enqueue(MockResponse().setBody(valid))
        val turnResult = client.sendVoiceTurn(
            transcript = "Поставь задачу",
            triggerSource = TriggerSource.TEXT_INPUT,
            previousInteractionId = "prev-id-1",
            imageBase64 = "AAAA",
            imageMimeType = "image/png",
            synthesizeReplyAudio = false
        ) {} as BackendResult.Success
        assertEquals("turn-2", turnResult.value.interactionId)
        val tReq = server.takeRequest()
        val tPayload = BackendJson.format.parseToJsonElement(tReq.body.readUtf8()).jsonObject
        assertEquals("text_input", tPayload["trigger_source"]?.jsonPrimitive?.content)
        assertEquals("prev-id-1", tPayload["previous_interaction_id"]?.jsonPrimitive?.content)
        assertEquals("AAAA", tPayload["image_base64"]?.jsonPrimitive?.content)
        assertEquals("image/png", tPayload["image_mime_type"]?.jsonPrimitive?.content)
        assertEquals("false", tPayload["synthesize_reply_audio"]?.jsonPrimitive?.content)
        assertFalse(tPayload.containsKey("messages"))

        server.enqueue(MockResponse().setBody("""{"route":"answer","answer":"Ок"}""").setBodyDelay(800, TimeUnit.MILLISECONDS))
        val deferred = async(Dispatchers.IO) { client.answerQuestion("Долгий вопрос") }
        server.takeRequest(2, TimeUnit.SECONDS)
        deferred.cancelAndJoin()
        assertTrue(deferred.isCancelled)
    }

    @Test
    fun startTaskAndSnoozeTaskDecodeFollowUpAlarmDirectives() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{
                    "task_id":"task-hw",
                    "title":"Риск-менеджмент",
                    "status":"in_progress",
                    "alarm_directive":{
                        "task_id":"task-hw",
                        "trigger_at_epoch_ms":1800001800000,
                        "escalation_level":"fullscreen_lock",
                        "tts_kick_script":"Проверка выполнения: удалось закончить?",
                        "category":"study_routine",
                        "duration_min":60,
                        "has_deadline":true,
                        "task_status":"in_progress"
                    }
                }"""
            )
        )
        val started = client.startTask("task-hw", checkInAfterMin = 25) as BackendResult.Success
        assertEquals("in_progress", started.value.status)
        assertEquals("in_progress", started.value.alarmDirective?.taskStatus)
        assertEquals(60, started.value.alarmDirective?.durationMin)
        assertEquals(true, started.value.alarmDirective?.hasDeadline)
        val startReq = server.takeRequest()
        assertEquals("/prefix/api/v1/tasks/task-hw/start", startReq.path)
        assertEquals("25", kotlinx.serialization.json.Json.parseToJsonElement(startReq.body.readUtf8()).jsonObject["check_in_after_min"]?.jsonPrimitive?.content)

        server.enqueue(
            MockResponse().setBody(
                """{
                    "task_id":"task-hw",
                    "title":"Риск-менеджмент",
                    "status":"snoozed",
                    "alarm_directive":{
                        "task_id":"task-hw",
                        "trigger_at_epoch_ms":1800000900000,
                        "escalation_level":"fullscreen_lock",
                        "tts_kick_script":"Пора: Риск-менеджмент",
                        "category":"study_routine",
                        "duration_min":60,
                        "has_deadline":true,
                        "task_status":"snoozed"
                    }
                }"""
            )
        )
        val snoozed = client.snoozeTask("task-hw", minutes = 15) as BackendResult.Success
        assertEquals("snoozed", snoozed.value.status)
        assertEquals("snoozed", snoozed.value.alarmDirective?.taskStatus)
        val snoozeReq = server.takeRequest()
        assertEquals("/prefix/api/v1/tasks/task-hw/snooze", snoozeReq.path)
        assertEquals("15", kotlinx.serialization.json.Json.parseToJsonElement(snoozeReq.body.readUtf8()).jsonObject["minutes"]?.jsonPrimitive?.content)
    }

    @Test
    fun ideasCrudEndpointsSendExpectedMethodsHeadersAndPayloads() = runBlocking {
        val id = java.util.UUID.randomUUID().toString()
        val ideaJson = """{"id":"$id","title":"Подкаст","body":"Про рынок труда","tag":"Контент","pinned":false,"archived":false,"created_at_iso":"2026-11-27T12:00:00+00:00","updated_at_iso":"2026-11-27T12:00:00+00:00"}"""

        server.enqueue(MockResponse().setBody("""{"items":[$ideaJson]}"""))
        val listed = client.fetchIdeas(includeArchived = false) as BackendResult.Success
        assertEquals(1, listed.value.items.size)
        val listReq = server.takeRequest()
        assertEquals("GET", listReq.method)
        assertEquals("/prefix/api/v1/ideas?include_archived=false", listReq.path)
        assertEquals("Bearer $token", listReq.getHeader("Authorization"))

        server.enqueue(MockResponse().setBody(ideaJson))
        val created = client.createIdea(IdeaCreateRequest(title = "Подкаст", body = "Про рынок труда", tag = "Контент")) as BackendResult.Success
        assertEquals(id, created.value.id)
        val createReq = server.takeRequest()
        assertEquals("POST", createReq.method)
        assertEquals("/prefix/api/v1/ideas", createReq.path)

        server.enqueue(MockResponse().setBody(ideaJson.replace("\"pinned\":false", "\"pinned\":true").replace("\"tag\":\"Контент\"", "\"tag\":null")))
        val updated = client.updateIdea(id, IdeaUpdateRequest(clearTag = true, pinned = true)) as BackendResult.Success
        assertTrue(updated.value.pinned)
        assertNull(updated.value.tag)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/prefix/api/v1/ideas/$id", patchReq.path)
        val patchJson = BackendJson.format.parseToJsonElement(patchReq.body.readUtf8()).jsonObject
        assertEquals("true", patchJson["clear_tag"]?.jsonPrimitive?.content)
        assertEquals("true", patchJson["pinned"]?.jsonPrimitive?.content)

        server.enqueue(MockResponse().setBody("""{"id":"$id","deleted":true}"""))
        val deleted = client.deleteIdea(id) as BackendResult.Success
        assertTrue(deleted.value.deleted)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/prefix/api/v1/ideas/$id", delReq.path)

        assertTrue(client.updateIdea("not-a-uuid", IdeaUpdateRequest(pinned = true)) is BackendResult.Failure)
        assertTrue(client.deleteIdea("not-a-uuid") is BackendResult.Failure)
        server.enqueue(MockResponse().setResponseCode(404))
        val missing = client.deleteIdea(id) as BackendResult.Failure
        assertEquals(404, missing.httpStatus)
    }

    @Test
    fun updateTaskAndCancelSeriesSendPatchAndSeriesFlags() = runBlocking {
        val id = java.util.UUID.randomUUID().toString()
        server.enqueue(
            MockResponse().setBody(
                """{
                    "task_id":"$id",
                    "title":"Лаба",
                    "status":"pending",
                    "scheduled_at_iso":"2026-11-28T16:00:00+09:00",
                    "escalation_level":"voice_nag",
                    "alarm_directive":{
                        "task_id":"$id",
                        "trigger_at_epoch_ms":1800000000000,
                        "escalation_level":"voice_nag",
                        "tts_kick_script":"Пора: Лаба",
                        "task_status":"pending"
                    }
                }"""
            )
        )
        val upd = client.updateTask(
            id,
            TaskUpdateRequest(
                scheduledAtIso = "2026-11-28T16:00:00+09:00",
                notes = "Моё примечание",
                clearDeadline = true
            )
        ) as BackendResult.Success
        assertEquals(id, upd.value.alarmDirective?.taskId)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/prefix/api/v1/tasks/$id", patchReq.path)
        val patchJson = BackendJson.format.parseToJsonElement(patchReq.body.readUtf8()).jsonObject
        assertEquals("Моё примечание", patchJson["notes"]?.jsonPrimitive?.content)
        assertEquals("true", patchJson["clear_deadline"]?.jsonPrimitive?.content)

        assertTrue(client.updateTask("bad-id", TaskUpdateRequest(notes = "x")) is BackendResult.Failure)

        server.enqueue(
            MockResponse().setBody(
                """{"task_id":"$id","title":"Зал","status":"cancelled","series_cancelled":true,"cancelled_count":3}"""
            )
        )
        val cancelled = client.cancelTask(id, cancelSeries = true) as BackendResult.Success
        assertTrue(cancelled.value.seriesCancelled)
        val cancelReq = server.takeRequest()
        val cancelJson = BackendJson.format.parseToJsonElement(cancelReq.body.readUtf8()).jsonObject
        assertEquals("true", cancelJson["cancel_series"]?.jsonPrimitive?.content)
    }

    @Test
    fun analyticsSummaryAndHistoryEncodeFiltersAndParseDtos() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{
                    "timezone":"Asia/Tokyo",
                    "range":"custom",
                    "start_iso":"2026-11-27",
                    "end_iso":"2026-11-28",
                    "bucket_size":"1d",
                    "price_version":"2026-11-28-v1",
                    "price_source_url":"https://ai.google.dev/gemini-api/docs/pricing",
                    "billing_disclaimer":"Оценка по публичным тарифам Gemini API.",
                    "summary":{
                        "requests_total":4,
                        "requests_completed":3,
                        "requests_failed":1,
                        "error_rate_pct":25.0,
                        "latency_p50_ms":900,
                        "latency_p95_ms":2100,
                        "latency_avg_ms":1100,
                        "input_tokens":5000,
                        "cached_tokens":2000,
                        "output_tokens":400,
                        "missing_counter_requests":1,
                        "cache_hit_ratio_pct":40.0,
                        "estimated_cost_usd":0.00765,
                        "cost_completeness":"partial",
                        "unpriced_requests":1
                    },
                    "today_total":{
                        "requests":2,
                        "errors":0,
                        "input_tokens":2200,
                        "cached_tokens":1000,
                        "output_tokens":200,
                        "estimated_cost_usd":0.003375,
                        "cost_completeness":"complete",
                        "unpriced_requests":0
                    },
                    "month_total":{
                        "requests":12,
                        "errors":1,
                        "input_tokens":18000,
                        "cached_tokens":6000,
                        "output_tokens":1400,
                        "estimated_cost_usd":0.02895,
                        "cost_completeness":"partial",
                        "unpriced_requests":1
                    },
                    "buckets":[
                        {
                            "bucket_start_iso":"2026-11-28T00:00:00+09:00",
                            "label":"28.11",
                            "requests":4,
                            "errors":1,
                            "latency_p50_ms":900,
                            "latency_p95_ms":2100,
                            "input_tokens":5000,
                            "cached_tokens":2000,
                            "output_tokens":400,
                            "cache_hit_ratio_pct":40.0,
                            "estimated_cost_usd":0.00765,
                            "cost_completeness":"partial"
                        }
                    ],
                    "by_model":[
                        {
                            "key":"gemini-4-hydrogen",
                            "label":"gemini-4-hydrogen",
                            "requests":4,
                            "errors":1,
                            "latency_p50_ms":900,
                            "input_tokens":5000,
                            "cached_tokens":2000,
                            "output_tokens":400,
                            "estimated_cost_usd":0.00765,
                            "cost_completeness":"partial",
                            "unpriced_requests":1
                        }
                    ],
                    "by_purpose":[
                        {
                            "key":"orchestrator",
                            "label":"Оркестратор (планирование и действия)",
                            "requests":4,
                            "errors":1,
                            "latency_p50_ms":900,
                            "input_tokens":5000,
                            "cached_tokens":2000,
                            "output_tokens":400,
                            "estimated_cost_usd":0.00765,
                            "cost_completeness":"partial",
                            "unpriced_requests":1
                        }
                    ],
                    "by_tool":[
                        {"tool":"plan_commute","calls":2,"errors":0,"avg_turn_latency_ms":1400}
                    ]
                }"""
            )
        )
        val summaryRes = client.getUsageAnalyticsSummary(
            range = "custom",
            startIso = "2026-11-27",
            endIso = "2026-11-28",
            model = "gemini-4-hydrogen",
            purpose = "orchestrator"
        ) as BackendResult.Success
        assertEquals("partial", summaryRes.value.summary.costCompleteness)
        assertEquals(0.00765, summaryRes.value.summary.estimatedCostUsd!!, 1e-6)
        assertEquals(1, summaryRes.value.byTool.size)
        val sumReq = server.takeRequest()
        assertEquals("GET", sumReq.method)
        assertEquals(
            "/prefix/api/v1/analytics/usage/summary?range=custom&start_iso=2026-11-27&end_iso=2026-11-28&model=gemini-4-hydrogen&purpose=orchestrator",
            sumReq.path
        )

        server.enqueue(
            MockResponse().setBody(
                """{
                    "timezone":"Asia/Tokyo",
                    "start_iso":"2026-11-27",
                    "end_iso":"2026-11-28",
                    "total_count":35,
                    "limit":15,
                    "offset":15,
                    "has_more":true,
                    "billing_disclaimer":"Оценка по публичным тарифам Gemini API.",
                    "items":[
                        {
                            "id":"ev-1",
                            "created_at_utc":"2026-11-28T03:00:00+00:00",
                            "created_at_local":"2026-11-28T12:00:00+09:00",
                            "purpose":"orchestrator",
                            "purpose_label":"Оркестратор (планирование и действия)",
                            "endpoint":"POST /api/v1/orchestrator/turn",
                            "configured_model":"gemini-4-hydrogen",
                            "reported_model":"gemini-4-hydrogen",
                            "modality":"text",
                            "outcome":"completed",
                            "latency_ms":1200,
                            "tools_invoked":["plan_commute","google_maps"],
                            "request_id":"req-1",
                            "session_id":null,
                            "round_index":1,
                            "input_tokens":1000,
                            "cached_tokens":500,
                            "output_tokens":100,
                            "estimated_cost_usd":0.0015375,
                            "pricing_status":"priced",
                            "price_version":"2026-11-28-v1"
                        }
                    ]
                }"""
            )
        )
        val histRes = client.getUsageAnalyticsHistory(
            range = "24h",
            model = "gemini-4-hydrogen",
            purpose = "orchestrator",
            limit = 15,
            offset = 15
        ) as BackendResult.Success
        assertTrue(histRes.value.hasMore)
        assertEquals(35, histRes.value.totalCount)
        assertEquals(listOf("plan_commute", "google_maps"), histRes.value.items.single().toolsInvoked)
        val histReq = server.takeRequest()
        assertEquals(
            "/prefix/api/v1/analytics/usage/history?range=24h&model=gemini-4-hydrogen&purpose=orchestrator&limit=15&offset=15",
            histReq.path
        )

        server.enqueue(
            MockResponse().setBody(
                """{
                    "timezone":"Asia/Tokyo",
                    "start_iso":"2026-11-28T00:00+09:00",
                    "end_iso":"2026-11-29T15:00+09:00",
                    "total_count":1,
                    "limit":20,
                    "offset":0,
                    "has_more":false,
                    "billing_disclaimer":"Оценка по публичным тарифам Gemini API.",
                    "items":[
                        {
                            "turn_id":"req:req-1",
                            "started_at_utc":"2026-11-29T05:57:05+00:00",
                            "started_at_local":"2026-11-29T14:57:05+09:00",
                            "finished_at_utc":"2026-11-29T05:57:13+00:00",
                            "finished_at_local":"2026-11-29T14:57:13+09:00",
                            "primary_purpose":"orchestrator",
                            "primary_purpose_label":"Оркестратор (планирование и действия)",
                            "endpoint":"/api/v1/orchestrator/voice-turn",
                            "models":["gemini-4-hydrogen","gemini-embedding-001"],
                            "modality":"text",
                            "outcome":"completed",
                            "step_count":2,
                            "total_latency_ms":3980,
                            "input_tokens":8292,
                            "cached_tokens":0,
                            "output_tokens":66,
                            "missing_counter_steps":1,
                            "estimated_cost_usd":0.012933,
                            "cost_completeness":"partial",
                            "unpriced_steps":1,
                            "input_preview":"Какие планы на завтра?",
                            "output_preview":"Пары с 9:00 и зал в 18:00.",
                            "tools_invoked":["list_schedule"],
                            "tool_details":[
                                {
                                    "name":"list_schedule",
                                    "status":"ok",
                                    "duration_ms":12,
                                    "args_summary":"{\"days_ahead\": 2}",
                                    "result_summary":"Найдено 4 события"
                                }
                            ],
                            "steps":[
                                {
                                    "id":"ce1e",
                                    "created_at_utc":"2026-11-29T05:57:05+00:00",
                                    "created_at_local":"2026-11-29T14:57:05+09:00",
                                    "purpose":"orchestrator",
                                    "purpose_label":"Оркестратор (планирование и действия)",
                                    "endpoint":"/api/v1/orchestrator/voice-turn",
                                    "configured_model":"gemini-4-hydrogen",
                                    "reported_model":"gemini-4-hydrogen",
                                    "modality":"text",
                                    "outcome":"completed",
                                    "latency_ms":3477,
                                    "tools_invoked":["list_schedule"],
                                    "request_id":"req-1",
                                    "session_id":"s1",
                                    "round_index":1,
                                    "input_tokens":8292,
                                    "cached_tokens":0,
                                    "output_tokens":66,
                                    "estimated_cost_usd":0.012933,
                                    "pricing_status":"priced",
                                    "price_version":"2026-11-28-v1",
                                    "input_preview":"Какие планы на завтра?",
                                    "output_preview":null,
                                    "tool_details":[
                                        {
                                            "name":"list_schedule",
                                            "status":"ok",
                                            "duration_ms":12,
                                            "args_summary":"{\"days_ahead\": 2}",
                                            "result_summary":"Найдено 4 события"
                                        }
                                    ]
                                }
                            ]
                        }
                    ]
                }"""
            )
        )
        val turnsRes = client.getUsageAnalyticsTurns(
            range = "24h",
            model = "gemini-4-hydrogen",
            purpose = "orchestrator",
            limit = 20,
            offset = 0
        ) as BackendResult.Success
        val turnItem = turnsRes.value.items.single()
        assertEquals("req:req-1", turnItem.turnId)
        assertEquals(2, turnItem.stepCount)
        assertEquals("Какие планы на завтра?", turnItem.inputPreview)
        assertEquals("list_schedule", turnItem.toolDetails.single().name)
        assertEquals(12, turnItem.toolDetails.single().durationMs)
        assertEquals(1, turnItem.steps.size)
        val turnsReq = server.takeRequest()
        assertEquals(
            "/prefix/api/v1/analytics/usage/turns?range=24h&model=gemini-4-hydrogen&purpose=orchestrator&limit=20&offset=0",
            turnsReq.path
        )
    }

    @Test
    fun appUsageSyncSummaryAndDeleteEncodeAndParseDtos() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"accepted_buckets":1,"upserted_rows":1}"""))
        val syncRes = client.syncAppUsage(
            AppUsageSyncRequest(
                buckets = listOf(
                    AppUsageBucketInput(
                        bucketStartUtc = "2026-11-29T10:00:00Z",
                        packageName = "org.telegram.messenger",
                        appLabel = "Telegram",
                        category = "social",
                        foregroundMs = 900_000,
                        launchCount = 4
                    )
                )
            )
        ) as BackendResult.Success
        assertEquals(1, syncRes.value.acceptedBuckets)
        assertEquals(1, syncRes.value.upsertedRows)
        val syncReq = server.takeRequest()
        assertEquals("POST", syncReq.method)
        assertEquals("/prefix/api/v1/analytics/app-usage/sync", syncReq.path)
        assertTrue(syncReq.body.readUtf8().contains("org.telegram.messenger"))

        server.enqueue(
            MockResponse().setBody(
                """{
                  "timezone":"Asia/Tokyo",
                  "range":"today",
                  "start_iso":"2026-11-29T00:00:00+09:00",
                  "end_iso":"2026-11-29T23:59:59+09:00",
                  "bucket_size":"hour",
                  "privacy_notice":"Только время и длительность в приложениях",
                  "summary":{"total_foreground_ms":900000,"daily_avg_ms":900000,"total_launches":4,"active_apps_count":1,"night_foreground_ms":0,"peak_hour_local":19,"top_app_label":"Telegram"},
                  "today_total_ms":900000,
                  "today_launches":4,
                  "week_total_ms":900000,
                  "week_daily_avg_ms":128571,
                  "buckets":[{"bucket_start_iso":"2026-11-29T19:00:00+09:00","label":"19:00","foreground_ms":900000,"launch_count":4}],
                  "hourly_profile":[{"hour":19,"label":"19:00","foreground_ms":900000,"launch_count":4}],
                  "by_app":[{"package_name":"org.telegram.messenger","app_label":"Telegram","category":"social","category_label":"Общение","foreground_ms":900000,"launch_count":4,"share_pct":100.0,"last_active_local":"2026-11-29 19:00"}],
                  "by_category":[{"category":"social","category_label":"Общение","foreground_ms":900000,"launch_count":4,"apps_count":1,"share_pct":100.0}]
                }"""
            )
        )
        val sumRes = client.getAppUsageSummary(
            range = "today",
            packageName = "org.telegram.messenger",
            category = "social"
        ) as BackendResult.Success
        assertEquals(900_000L, sumRes.value.todayTotalMs)
        assertEquals("Telegram", sumRes.value.byApp.single().appLabel)
        assertEquals(1, sumRes.value.buckets.size)
        val sumReq = server.takeRequest()
        assertEquals("GET", sumReq.method)
        assertEquals(
            "/prefix/api/v1/analytics/app-usage/summary?range=today&package_name=org.telegram.messenger&category=social",
            sumReq.path
        )

        server.enqueue(MockResponse().setBody("""{"deleted_rows":1}"""))
        val delRes = client.deleteAllAppUsage() as BackendResult.Success
        assertEquals(1, delRes.value.deletedRows)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/prefix/api/v1/analytics/app-usage", delReq.path)
    }

    @Test
    fun distinguishes401Vs403AndParsesAppUpdateInfo() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val err401 = client.fetchSystemStatus() as BackendResult.Failure
        assertEquals(401, err401.httpStatus)
        assertTrue(err401.message.contains("токен", ignoreCase = true))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"detail":"Сессия недоступна"}"""))
        val err403 = client.sendVoiceTurn("Привет", TriggerSource.TEXT_INPUT, "expired-id") {} as BackendResult.Failure
        assertEquals(403, err403.httpStatus)
        assertTrue(err403.message.contains("истекла", ignoreCase = true))
        server.takeRequest()

        val sha = "b".repeat(64)
        server.enqueue(
            MockResponse().setBody(
                """{
                  "available":true,
                  "version_code":2,
                  "version_name":"2026.11.2",
                  "revision":"1234567abcdef",
                  "sha256":"$sha",
                  "size_bytes":40123456,
                  "release_notes":"Фикс 403 и обновление",
                  "published_at_iso":"2026-11-30T13:50:00+00:00",
                  "download_path":"/api/v1/system/app-update/apk"
                }"""
            )
        )
        val updateRes = client.getAppUpdateInfo() as BackendResult.Success
        assertTrue(updateRes.value.available)
        assertEquals(2, updateRes.value.versionCode)
        assertEquals(sha, updateRes.value.sha256)
        assertEquals("/api/v1/system/app-update/apk", updateRes.value.downloadPath)
        val updateReq = server.takeRequest()
        assertEquals("GET", updateReq.method)
        assertEquals("/prefix/api/v1/system/app-update", updateReq.path)
        assertEquals("Bearer $token", updateReq.getHeader("Authorization"))
    }

    @Test
    fun financeOverviewAndCrudRoundTripDtos() = runBlocking {
        val txId = "00000000-0000-0000-0000-000000000777"
        server.enqueue(
            MockResponse().setBody(
                """{
                  "timezone":"Asia/Tokyo",
                  "range":"month",
                  "period_label_ru":"Декабрь 2026",
                  "generated_at_local_iso":"2026-12-02T20:00+09:00",
                  "base_currency":"JPY",
                  "hero_mode":"budget_limit",
                  "hero_amount_base":49520.0,
                  "effective_limit_base":50000.0,
                  "reserved_plans_base":0.0,
                  "total_income_base":0.0,
                  "total_expense_base":480.0,
                  "net_balance_base":-480.0,
                  "spent_fraction":0.0096,
                  "elapsed_fraction":0.0645,
                  "days_left":30,
                  "daily_safe_pace_base":1651.0,
                  "settings":{"base_currency":"JPY","monthly_spending_limit":50000.0,"nightly_advice_enabled":false},
                  "expense_categories":[{"category":"food","label_ru":"Еда и кофе","amount_base":480.0,"tx_count":1,"share_pct":100.0}],
                  "income_categories":[],
                  "transactions":[{"id":"$txId","kind":"debit","category":"food","category_label_ru":"Еда и кофе","title":"Кофе","amount":480.0,"currency":"JPY","base_amount":480.0,"base_currency":"JPY","fx_rate":1.0,"fx_source":"identity","note":"","source":"assistant","occurred_at_local_iso":"2026-12-02T19:50+09:00"}]
                }"""
            )
        )
        val ovRes = client.fetchFinanceOverview("month") as BackendResult.Success
        assertEquals(49520.0, ovRes.value.heroAmountBase, 0.01)
        assertEquals("Кофе", ovRes.value.transactions.single().title)
        val ovReq = server.takeRequest()
        assertEquals("GET", ovReq.method)
        assertEquals("/prefix/api/v1/finance/overview?range=month", ovReq.path)

        server.enqueue(
            MockResponse().setBody(
                """{"id":"$txId","kind":"debit","category":"food","category_label_ru":"Еда и кофе","title":"Рамен","amount":950.0,"currency":"JPY","base_amount":950.0,"base_currency":"JPY","fx_rate":1.0,"fx_source":"identity","note":"","source":"manual","occurred_at_local_iso":"2026-12-02T20:00+09:00"}"""
            )
        )
        val createRes = client.createFinanceTransaction(
            FinanceTransactionCreateRequest(kind = "debit", category = "food", title = "Рамен", amount = 950.0, currency = "JPY")
        ) as BackendResult.Success
        assertEquals("Рамен", createRes.value.title)
        val createReq = server.takeRequest()
        assertEquals("POST", createReq.method)
        assertEquals("/prefix/api/v1/finance/transactions", createReq.path)

        server.enqueue(
            MockResponse().setBody(
                """{"id":"$txId","kind":"debit","category":"food","category_label_ru":"Еда и кофе","title":"Рамен","amount":1050.0,"currency":"JPY","base_amount":1050.0,"base_currency":"JPY","fx_rate":1.0,"fx_source":"identity","note":"","source":"manual","occurred_at_local_iso":"2026-12-02T20:00+09:00"}"""
            )
        )
        val patchRes = client.updateFinanceTransaction(txId, FinanceTransactionUpdateRequest(amount = 1050.0)) as BackendResult.Success
        assertEquals(1050.0, patchRes.value.amount, 0.01)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/prefix/api/v1/finance/transactions/$txId", patchReq.path)

        server.enqueue(MockResponse().setBody("""{"base_currency":"USD","monthly_spending_limit":1000.0,"nightly_advice_enabled":true}"""))
        val setRes = client.updateFinanceSettings(
            FinanceSettingsUpdateRequest(baseCurrency = "USD", monthlySpendingLimit = 1000.0, nightlyAdviceEnabled = true)
        ) as BackendResult.Success
        assertEquals("USD", setRes.value.baseCurrency)
        assertTrue(setRes.value.nightlyAdviceEnabled)
        val setReq = server.takeRequest()
        assertEquals("PUT", setReq.method)
        assertEquals("/prefix/api/v1/finance/settings", setReq.path)

        server.enqueue(MockResponse().setBody("""{"id":"$txId","deleted":true}"""))
        val delRes = client.deleteFinanceTransaction(txId) as BackendResult.Success
        assertTrue(delRes.value.deleted)
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/prefix/api/v1/finance/transactions/$txId", delReq.path)
    }

    @Test
    fun adaptiveClientFailsOverCleanlyOn502AndConnectFailureWithoutReplayingTimedOutPost() = runBlocking {
        val pcServer = MockWebServer()
        val gcpServer = MockWebServer()
        pcServer.start()
        gcpServer.start()
        try {
            val events = mutableListOf<String>()
            val fastHttp = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(250, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .build()
            val provider = object : RouterEndpointProvider {
                override fun candidatesFor(path: String, forceFallbackOnly: Boolean): List<RouteCandidate> = listOf(
                    RouteCandidate(BackendNode.PC, pcServer.url("/").toString().trimEnd('/')),
                    RouteCandidate(BackendNode.GCP, gcpServer.url("/").toString().trimEnd('/'))
                )

                override fun recordSuccess(node: BackendNode, latencyMs: Long?) {
                    events.add("ok:${node.id}")
                }

                override fun recordPcFailure(reason: String) {
                    events.add("pc_fail:$reason")
                }
            }
            val adaptive = BackendOrchestratorRestClient(
                baseUrl = gcpServer.url("/").toString().trimEnd('/'),
                deviceToken = token,
                callFactory = fastHttp,
                routeProvider = provider
            )

            // 1. POST receives 502 from PC -> safely fails over to GCP with a fresh MutationBody
            pcServer.enqueue(MockResponse().setResponseCode(502))
            gcpServer.enqueue(MockResponse().setBody(valid))
            val r1 = adaptive.sendVoiceTurn("Создай задачу", TriggerSource.TEXT_INPUT) {} as BackendResult.Success
            assertEquals("Готово", r1.value.spokenReply)
            assertEquals(1, pcServer.requestCount)
            assertEquals(1, gcpServer.requestCount)
            assertEquals(listOf("pc_fail:HTTP 502", "ok:gcp"), events)
            val fallbackBody = gcpServer.takeRequest().body.readUtf8()
            assertTrue(fallbackBody.contains("Создай задачу"))

            // 2. POST stalls reading response after PC accepted request -> must NOT double-submit to GCP!
            events.clear()
            pcServer.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val r2 = adaptive.sendVoiceTurn("Оплатил кофе", TriggerSource.TEXT_INPUT) {}
            assertTrue(r2 is BackendResult.Failure)
            assertEquals(1, gcpServer.requestCount)
            assertTrue(events.single().startsWith("pc_fail:"))

            // 3. Shutdown PC port -> ConnectException fails over to GCP even for POST
            events.clear()
            val deadPortUrl = pcServer.url("/").toString().trimEnd('/')
            pcServer.shutdown()
            gcpServer.enqueue(MockResponse().setBody(valid))
            val providerWithDeadPc = object : RouterEndpointProvider {
                override fun candidatesFor(path: String, forceFallbackOnly: Boolean) = listOf(
                    RouteCandidate(BackendNode.PC, deadPortUrl),
                    RouteCandidate(BackendNode.GCP, gcpServer.url("/").toString().trimEnd('/'))
                )
                override fun recordSuccess(node: BackendNode, latencyMs: Long?) { events.add("ok:${node.id}") }
                override fun recordPcFailure(reason: String) { events.add("pc_fail:$reason") }
            }
            val adaptiveDead = BackendOrchestratorRestClient(
                baseUrl = gcpServer.url("/").toString().trimEnd('/'),
                deviceToken = token,
                callFactory = fastHttp,
                routeProvider = providerWithDeadPc
            )
            val r3 = adaptiveDead.sendVoiceTurn("Отбой", TriggerSource.TEXT_INPUT) {} as BackendResult.Success
            assertEquals("Готово", r3.value.spokenReply)
            assertEquals(2, gcpServer.requestCount)
            assertTrue(events.first().startsWith("pc_fail:"))
            assertEquals("ok:gcp", events.last())
        } finally {
            runCatching { pcServer.shutdown() }
            runCatching { gcpServer.shutdown() }
        }
    }
}

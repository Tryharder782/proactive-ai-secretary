package ai.lifemanager.escalator.study

import ai.lifemanager.escalator.net.*
import ai.lifemanager.escalator.net.dto.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class StudySprintControllerTest {
    private val session = ActiveSubagentSession("study-1", "task-1", "test-model", "Первый вопрос", 15)
    private val report = BackendJson.format.parseToJsonElement("""{"status":"completed","mastery_score":75,"weak_spots":["Дроби"],"summary_for_orchestrator":"Итог спринта"}""").jsonObject
    private fun controller(restored: StudySprintState = StudySprintState(),
        send: suspend (SubagentTurnRequest) -> BackendResult<SubagentTurnResponse>) =
        StudySprintController(send, { 1000 }, { 1000000 }, { 5 }, restored)

    @Test
    fun answersChainLatestSessionWithoutHistoryAndFinishKeepsValidatedReport() = runBlocking {
        val sent = mutableListOf<SubagentTurnRequest>()
        val sprint = controller { request ->
            sent.add(request)
            BackendResult.Success(SubagentTurnResponse("study-${sent.size + 1}", "Ответ преподавателя ${sent.size}",
                request.finishSprint, if (request.finishSprint) report else null))
        }
        sprint.acceptSession(session)
        sprint.edit("  Ответ один  ")
        sprint.submit(false)
        sprint.edit("Ответ два")
        sprint.submit(false)
        sprint.submit(true)
        assertEquals(listOf("study-1", "study-2", "study-3"), sent.map { it.subagentInteractionId })
        assertEquals(listOf("Ответ один", "Ответ два", ""), sent.map { it.userAnswer })
        assertEquals(75, sprint.state.value.report!!.masteryScore)
        assertEquals("Ответ два", sprint.state.value.lastAnswer)
        assertEquals(901000, sprint.state.value.deadlineElapsedMs)
        sprint.edit("После завершения")
        sprint.submit(true)
        assertEquals(3, sent.size)
        assertEquals("", sprint.state.value.draft)
    }

    @Test
    fun failedAnswerPreservesDraftAndOriginalInteractionForExplicitRetry() = runBlocking {
        var count = 0
        val sent = mutableListOf<SubagentTurnRequest>()
        val sprint = controller {
            sent.add(it)
            if (++count == 1) BackendResult.Failure(BackendResult.Kind.HTTP, "Ошибка HTTP", 502)
            else BackendResult.Success(SubagentTurnResponse("study-2", "Следующий вопрос"))
        }
        sprint.acceptSession(session)
        sprint.edit("Мой ответ")
        sprint.submit(false)
        assertEquals("Ошибка HTTP", sprint.state.value.error)
        assertEquals("Мой ответ", sprint.state.value.draft)
        assertEquals("study-1", sprint.state.value.session!!.subagentInteractionId)
        sprint.submit(false)
        assertEquals(sent[0], sent[1])
        assertEquals("Следующий вопрос", sprint.state.value.session!!.openingQuestion)
        assertNull(sprint.state.value.error)
    }

    @Test
    fun concurrentClicksAndEditsCannotStartAnotherMutation() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var count = 0
        val sprint = controller {
            count++
            entered.complete(Unit)
            release.await()
            BackendResult.Success(SubagentTurnResponse("study-2", "Дальше"))
        }
        sprint.acceptSession(session)
        sprint.edit("Ответ")
        val pending = launch { sprint.submit(false) }
        entered.await()
        sprint.edit("Изменение")
        sprint.submit(false)
        sprint.submit(true)
        assertEquals(1, count)
        assertEquals("Ответ", sprint.state.value.draft)
        release.complete(Unit)
        pending.join()
        assertFalse(sprint.state.value.busy)
    }

    @Test
    fun emptyAnswerAndUnsentDraftCannotBeSilentlyDiscardedByFinish() = runBlocking {
        val sprint = controller { fail("Unexpected request"); error("unreachable") }
        sprint.acceptSession(session)
        sprint.submit(false)
        assertNotNull(sprint.state.value.error)
        sprint.edit("Неотправленный ответ")
        sprint.submit(true)
        assertEquals("Неотправленный ответ", sprint.state.value.draft)
        assertNull(sprint.state.value.report)
    }

    @Test
    fun incompleteOrInvalidFinishNeverCompletesOrAdvancesSession() = runBlocking {
        val replies = ArrayDeque(listOf(
            SubagentTurnResponse("bad-1", "Не завершено"),
            SubagentTurnResponse("bad-2", "Нет отчёта", true),
            SubagentTurnResponse("bad-3", "Некорректный отчёт", true,
                BackendJson.format.parseToJsonElement("""{"status":"completed"}""").jsonObject),
            SubagentTurnResponse("study-done", "Готово", true, report)))
        val sprint = controller { BackendResult.Success(replies.removeFirst()) }
        sprint.acceptSession(session)
        repeat(3) {
            sprint.submit(true)
            assertNull(sprint.state.value.report)
            assertEquals("study-1", sprint.state.value.session!!.subagentInteractionId)
            assertNotNull(sprint.state.value.error)
        }
        sprint.submit(true)
        assertNotNull(sprint.state.value.report)
    }

    @Test
    fun startRejectsDifferentTaskAndKeepsWarningForConfirmedSession() = runBlocking {
        val sprint = controller { error("No turn") }
        sprint.start("other") { BackendResult.Success(session) }
        assertNull(sprint.state.value.session)
        assertNotNull(sprint.state.value.error)
        sprint.start("task-1") { BackendResult.Success(session,
            BackendResult.Failure(BackendResult.Kind.LOCAL_ALARM, "Не удалось отменить будильник")) }
        assertEquals("Не удалось отменить будильник", sprint.state.value.notice)
        sprint.start("task-1") { fail("Duplicate start"); error("unreachable") }
        sprint.acceptSession(session.copy(subagentInteractionId = "other"))
        assertEquals(session, sprint.state.value.session)
    }

    @Test
    fun savedStateRetainsIdDraftAndOriginalDeadlineWithoutReplay() {
        val original = controller { error("No automatic request") }
        original.acceptSession(session)
        original.edit("Черновик")
        val json = BackendJson.format.encodeToString(original.state.value.copy(busy = true))
        val restored = controller(BackendJson.format.decodeFromString<StudySprintState>(json)) { error("No automatic request") }
        assertEquals("Черновик", restored.state.value.draft)
        assertEquals(901000, restored.state.value.deadlineElapsedMs)
        assertEquals(session, restored.state.value.session)
        assertFalse(restored.state.value.busy)
        assertTrue(restored.state.value.error!!.contains("неизвестен"))
    }

    @Test
    fun timerUsesMonotonicClockAndDoesNotAuthorizeCompletionOnExpiry() {
        val sprint = controller { error("No automatic request") }
        sprint.acceptSession(session)
        val state = sprint.state.value
        assertEquals(899000, state.remainingMs(2000, 9000000, 5))
        assertEquals(0, state.remainingMs(9999999, 9000000, 5))
        assertEquals(500, state.remainingMs(2, state.deadlineEpochMs - 500, 6))
        assertNull(sprint.state.value.report)
    }

    @Test
    fun resetClearsCompletedTaskStateAndFencesLateResponseFromPreviousTask() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val sprint = controller {
            entered.complete(Unit)
            release.await()
            BackendResult.Success(SubagentTurnResponse("study-late", "Запоздалый ответ первой задачи"))
        }
        sprint.acceptSession(session)
        sprint.edit("Черновик первой задачи")
        val inFlight = launch { sprint.submit(false) }
        entered.await()
        sprint.reset()
        assertNull(sprint.state.value.session)
        assertEquals("", sprint.state.value.draft)
        assertFalse(sprint.state.value.busy)
        release.complete(Unit)
        inFlight.join()
        assertNull(sprint.state.value.session)
        assertEquals("", sprint.state.value.draft)
        assertFalse(sprint.state.value.busy)
    }
}

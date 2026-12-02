package ai.lifemanager.escalator.live

import ai.lifemanager.escalator.assist.LiveActionFormatter
import ai.lifemanager.escalator.net.BackendJson
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LiveProtocolTest {
    private val task = "0468d782-b171-493a-b416-ed36f9b88e32"
    private val reschedule = """{"status":"rescheduled","task_id":"$task","new_scheduled_at":"2030-01-01T12:00:00+09:00","snooze_count":1,"next_escalation_level":"fullscreen_lock","fallback_action":"15 минут учёбы"}"""
    private fun event(result: String, name: String = "reschedule_task", ok: Boolean = true) =
        LiveEvent.ToolResult("call-1", name, ok, BackendJson.format.parseToJsonElement(result).jsonObject)

    @Test fun cancellationRequiresMatchingServerEffectAndCannotReleaseLockedStudy() {
        val payload = """{"status":"server_stopped","task_id":"$task","end_reason":"cancelled","timer_cancellation":{"task_id":"$task","end_reason":"cancelled"}}"""
        val action = LiveToolAction.parse(event(payload, "cancel_timer"), null)
        assertTrue(action is LiveToolAction.TimerCancelled)
        assertEquals("cancelled", DeviceEffectReceipt.from("cancel", action).reminderStatus)
        assertTrue(LiveToolAction.parse(event(payload, "cancel_timer"), task) is LiveToolAction.Rejected)
        val mismatch = payload.replace("\"timer_cancellation\":{\"task_id\":\"$task\"", "\"timer_cancellation\":{\"task_id\":\"${java.util.UUID.randomUUID()}\"")
        assertTrue(LiveToolAction.parse(event(mismatch, "cancel_timer"), null) is LiveToolAction.Rejected)
        assertTrue(LiveToolAction.parse(event("{}", "cancel_timer"), null) is LiveToolAction.Rejected)
    }

    @Test
    fun rawAndLegacyCallsCannotProduceConfirmedToolResults() {
        for (type in listOf("tool_call_executed", "function_call", "tool_call", "future_event")) {
            assertEquals(LiveEvent.Ignored, LiveProtocol.decode("""{"type":"$type","name":"reschedule_task","ok":true,"args":$reschedule}"""))
        }
    }

    @Test
    fun onlyCommittedMatchingRescheduleWithNonemptyFallbackAuthorizesRelease() {
        val action = LiveToolAction.parse(event(reschedule), task) as LiveToolAction.Rescheduled
        assertEquals("15 минут учёбы", action.confirmation.fallbackAction)
        assertEquals(1893466800000L, action.confirmation.triggerAtEpochMs)
        assertTrue(LiveToolAction.parse(event(reschedule, ok = false), task) is LiveToolAction.Rejected)
        assertTrue(LiveToolAction.parse(event(reschedule), "another-task") is LiveToolAction.Rejected)
        for (bad in listOf(
            reschedule.replace("15 минут учёбы", " "),
            reschedule.replace("\"fallback_action\":\"15 минут учёбы\"", "\"unused\":true"),
            reschedule.replace("rescheduled", "pending"),
            reschedule.replace("+09:00", ""),
            reschedule.replace("fullscreen_lock", "invented_level"),
            reschedule.replace("\"snooze_count\":1", "\"snooze_count\":-1"),
            reschedule.replace("\"fallback_action\":\"15 минут учёбы\"", "\"fallback_action\":true")
        )) assertTrue(bad, LiveToolAction.parse(event(bad), task) is LiveToolAction.Rejected)
    }

    @Test
    fun shiftWithoutFallbackIsAcceptedOutsideLockScreenAndRejectedOnLockScreen() {
        val shifted = """{"status":"shifted","mode":"shift","task_id":"$task","new_scheduled_at":"2030-01-01T12:00:00+09:00","snooze_count":0,"next_escalation_level":"soft_push","fallback_action":null}"""
        val action = LiveToolAction.parse(event(shifted), lockedTaskId = null) as LiveToolAction.TaskShifted
        assertTrue(action.confirmation.isShift)
        assertNull(action.confirmation.fallbackAction)
        assertEquals(1893466800000L, action.confirmation.triggerAtEpochMs)
        assertEquals("armed", DeviceEffectReceipt.from("shift-1", action).reminderStatus)
        assertEquals("Задача перенесена", LiveActionFormatter.formatBadge(action))
        assertTrue(LiveToolAction.parse(event(shifted), lockedTaskId = task) is LiveToolAction.Rejected)
        assertTrue(
            LiveToolAction.parse(
                event(shifted.replace("\"fallback_action\":null", "\"fallback_action\":true")),
                lockedTaskId = null
            ) is LiveToolAction.Rejected
        )
        assertTrue(
            LiveToolAction.parse(
                event(shifted.replace("\"snooze_count\":0", "\"snooze_count\":-1")),
                lockedTaskId = null
            ) is LiveToolAction.Rejected
        )
    }

    @Test
    fun alarmSyncIsTypedButNeverARescheduleConfirmation() {
        val payload = """{"status":"alarm_synced_to_device","trigger_at_epoch_ms":1800000000000,"alarm_directive":{"task_id":"$task","trigger_at_epoch_ms":1800000000000,"escalation_level":"voice_nag","tts_kick_script":"Пора"}}"""
        val action = LiveToolAction.parse(event(payload, "sync_android_alarm_state"), task)
        assertTrue(action is LiveToolAction.AlarmSynced)
        assertFalse(action is LiveToolAction.Rescheduled)
        assertTrue(LiveToolAction.parse(event(payload, "sync_android_alarm_state"), "other-task") is LiveToolAction.Rejected)
        assertTrue(LiveToolAction.parse(event(payload, "sync_android_alarm_state"), null) is LiveToolAction.AlarmSynced)
        assertTrue(LiveToolAction.parse(event(payload.replace("1800000000000", "0"), "sync_android_alarm_state"), task) is LiveToolAction.Rejected)
        assertTrue(LiveToolAction.parse(event("{}", "sync_android_alarm_state"), task) is LiveToolAction.Rejected)
    }

    @Test
    fun studyQuestionComesFromValidatedSessionInsteadOfRawArguments() {
        val session = """{"task_id":"$task","subagent_interaction_id":"study-1","model":"test-model","opening_question":"Вопрос?","time_limit_min":15}"""
        val payload = """{"status":"subagent_spawned","subagent_interaction_id":"study-1","opening_question":"Вопрос?","subagent_session":$session}"""
        val action = LiveToolAction.parse(event(payload, "spawn_study_subagent"), task) as LiveToolAction.StudyStarted
        assertEquals("Вопрос?", action.session.openingQuestion)
        assertTrue(LiveToolAction.parse(event(payload, "spawn_study_subagent"), "other") is LiveToolAction.Rejected)
        assertTrue(LiveToolAction.parse(event("""{"opening_question":"Не подтверждено"}""", "spawn_study_subagent"), task) is LiveToolAction.Rejected)
    }

    @Test
    fun cancellationNotificationIsNotRollbackAndLaterCommittedResultRemainsAuthoritative() {
        val cancelled = LiveProtocol.decode("""{"type":"tool_cancelled","calls":[{"call_id":"call-1","execution_state":"running"}]}""")
        assertTrue(cancelled is LiveEvent.ToolCancelled)
        assertTrue(LiveToolAction.fromCancellation(cancelled as LiveEvent.ToolCancelled) is LiveToolAction.Rejected)
        val committed = LiveProtocol.decode("""{"type":"tool_result","call_id":"call-1","name":"reschedule_task","ok":true,"cancel_requested":true,"result":$reschedule}""") as LiveEvent.ToolResult
        assertTrue(committed.cancelRequested)
        assertTrue(LiveToolAction.parse(committed, task) is LiveToolAction.Rescheduled)
    }

    @Test
    fun readOnlyToolCancellationIsNeutralWhileMutatingOrMixedRemainRejected() {
        val roFlag = LiveProtocol.decode(
            """{"type":"tool_cancelled","calls":[{"call_id":"c1","execution_state":"running","name":"answer_question","readonly_aborted":true}]}"""
        ) as LiveEvent.ToolCancelled
        assertEquals("answer_question", roFlag.calls.single().name)
        assertTrue(roFlag.calls.single().readonlyAborted)
        assertSame(LiveToolAction.ReadOnlyCancelled, LiveToolAction.fromCancellation(roFlag))

        val roByName = LiveProtocol.decode(
            """{"type":"tool_cancelled","calls":[{"call_id":"c2","execution_state":"running","name":"answer_question"}]}"""
        ) as LiveEvent.ToolCancelled
        assertSame(LiveToolAction.ReadOnlyCancelled, LiveToolAction.fromCancellation(roByName))

        val roByTopLevelIds = LiveProtocol.decode(
            """{"type":"tool_cancelled","calls":[{"call_id":"c2b","execution_state":"running"}],"readonly_aborted_ids":["c2b"]}"""
        ) as LiveEvent.ToolCancelled
        assertEquals(setOf("c2b"), roByTopLevelIds.readonlyAbortedIds)
        assertSame(LiveToolAction.ReadOnlyCancelled, LiveToolAction.fromCancellation(roByTopLevelIds))

        val mixed = LiveProtocol.decode(
            """{"type":"tool_cancelled","calls":[{"call_id":"c3","execution_state":"running","name":"answer_question","readonly_aborted":true},{"call_id":"c4","execution_state":"running","name":"reschedule_task","readonly_aborted":false}]}"""
        ) as LiveEvent.ToolCancelled
        assertTrue(LiveToolAction.fromCancellation(mixed) is LiveToolAction.Rejected)
    }

    @Test
    fun malformedAndMistypedKnownFramesAreRejected() {
        for (text in listOf("{", "[]", """{"type":"tool_result","name":"reschedule_task","ok":"true","result":{}}""",
            """{"type":"tool_result","name":"reschedule_task","result":{}}""",
            """{"type":"transcript","source":"unknown","text":"text"}""")) {
            try { LiveProtocol.decode(text); fail("Malformed frame accepted: $text") } catch (_: Exception) { }
        }
        val transcript = LiveProtocol.decode("""{"type":"transcript","source":"assistant","text":"","interrupted":true}""") as LiveEvent.Transcript
        assertTrue(transcript.interrupted)
    }

    @Test
    fun createTaskBuildsAlarmDirectiveAndOptionalTimerSecondsWithoutUnlocking() {
        val payload = """{"status":"created","task_id":"$task","delegated":false,"title":"Таймер на 7 минут","scheduled_at":"2030-01-01T12:07:00+09:00","duration_min":7,"escalation_level":"soft_push","timer_seconds":420}"""
        val action = LiveToolAction.parse(event(payload, "create_task"), null) as LiveToolAction.TaskCreated
        assertEquals(task, action.taskId)
        assertEquals("Таймер на 7 минут", action.title)
        assertEquals(420, action.timerSeconds)
        assertNotNull(action.directive)
        assertEquals(1893467220000L, action.directive!!.triggerAtEpochMs)
    }

    @Test
    fun typedTimerUsesAuthoritativeDirectiveAndRejectsInconsistentIdentity() {
        val directive = """{"task_id":"$task","trigger_at_epoch_ms":1893467220000,"escalation_level":"soft_push","tts_kick_script":"Чай","auto_open_live_mic":false,"timer_seconds":30}"""
        val payload = """{"status":"created","task_id":"$task","kind":"timer","title":"Чай","timer_seconds":30,"alarm_directive":$directive}"""
        val action = LiveToolAction.parse(event(payload, "create_task"), null) as LiveToolAction.TaskCreated
        assertEquals(30, action.directive!!.timerSeconds)
        assertFalse(action.directive.autoOpenLiveMic)
        for (bad in listOf(payload.replace("\"timer_seconds\":30,\"alarm_directive\"", "\"timer_seconds\":180,\"alarm_directive\""),
            payload.replace("\"kind\":\"timer\"", "\"kind\":\"task\""),
            payload.replace("\"auto_open_live_mic\":false", "\"auto_open_live_mic\":true"))) {
            assertTrue(LiveToolAction.parse(event(bad, "create_task"), null) is LiveToolAction.Rejected)
        }
    }

    @Test
    fun completeCancelUpdateAndToolRunningStageDecodeCorrectly() {
        val toolTurn = LiveProtocol.decode("""{"type":"turn_state","state":"tool_running","source":"provider"}""") as LiveEvent.TurnState
        assertEquals("tool_running", toolTurn.state)

        assertEquals(
            VoiceTurnStage.THINKING,
            VoiceTurnStage.fromState(LiveConnectionState.Phase.CONNECTED, "Обрабатываю запрос…", inputPaused = true, captureStarted = true)
        )
        assertEquals(
            VoiceTurnStage.TOOL_RUNNING,
            VoiceTurnStage.fromState(LiveConnectionState.Phase.CONNECTED, "Выполняю команду…", inputPaused = false, captureStarted = true)
        )

        val completed = LiveToolAction.parse(
            event("""{"status":"completed","task_id":"$task","title":"Растяжка"}""", "complete_task"),
            null
        ) as LiveToolAction.TaskCompleted
        assertEquals("Растяжка", completed.title)
        assertEquals("cancelled", DeviceEffectReceipt.from("c1", completed).reminderStatus)

        val cancelled = LiveToolAction.parse(
            event("""{"status":"cancelled","task_id":"$task","title":"Растяжка"}""", "cancel_task"),
            null
        ) as LiveToolAction.TaskCancelled
        assertEquals("cancelled", DeviceEffectReceipt.from("c2", cancelled).reminderStatus)

        val createdLife = LiveToolAction.parse(
            event("""{"status":"created","task_id":"$task","delegated":false,"category":"life","title":"Растяжка","scheduled_at":"2030-01-01T12:00:00+09:00","escalation_level":"soft_push"}""", "create_task"),
            null
        ) as LiveToolAction.TaskCreated
        assertEquals("life", createdLife.directive!!.category)

        val updated = LiveToolAction.parse(
            event("""{"status":"pending","task_id":"$task","title":"Растяжка 2","category":"life"}""", "update_task"),
            null
        ) as LiveToolAction.TaskUpdated
        assertEquals("Растяжка 2", updated.title)
    }

    @Test
    fun sessionReadyLiveIdAndAnswerQuestionDecodeCleanly() {
        val withId = LiveProtocol.decode("""{"type":"session_ready","protocol":1,"setup_ms":42,"live_session_id":"live-123"}""") as LiveEvent.Ready
        assertEquals("live-123", withId.liveSessionId)
        val withoutId = LiveProtocol.decode("""{"type":"session_ready","protocol":1,"setup_ms":42}""") as LiveEvent.Ready
        assertNull(withoutId.liveSessionId)

        val answeredImg = LiveToolAction.parse(
            event("""{"route":"answer","answer":"На экране YouTube.","has_image":true}""", "answer_question"),
            null
        ) as LiveToolAction.QuestionAnswered
        assertEquals("На экране YouTube.", answeredImg.answer)
        assertTrue(answeredImg.hasImage)
        assertEquals("Ответ по скриншоту", LiveActionFormatter.formatBadge(answeredImg))
        assertEquals("not_requested", DeviceEffectReceipt.from("aq-1", answeredImg).reminderStatus)

        val answeredText = LiveToolAction.parse(
            event("""{"route":"answer","answer":"Сейчас 18:20.","has_image":false}""", "answer_question"),
            null
        ) as LiveToolAction.QuestionAnswered
        assertFalse(answeredText.hasImage)
        assertEquals("Ответ получен", LiveActionFormatter.formatBadge(answeredText))

        assertTrue(
            LiveToolAction.parse(event("""{"route":"answer","answer":"  "}""", "answer_question"), null)
                is LiveToolAction.Other
        )
    }

    @Test
    fun manageIdeasParsesSaveAsIdeaSavedAndListAsOther() {
        val saved = LiveToolAction.parse(
            event("""{"status":"idea_saved","idea_id":"$task","title":"Аналитика затрат"}""", "manage_ideas"),
            null
        ) as LiveToolAction.IdeaSaved
        assertEquals(task, saved.ideaId)
        assertEquals("Аналитика затрат", saved.title)

        val listed = LiveToolAction.parse(
            event("""{"status":"ok","count":2,"ideas":[]}""", "manage_ideas"),
            null
        )
        assertTrue(listed is LiveToolAction.Other)
    }

    @Test
    fun manageFinanceParsesMutationsAsFinanceUpdatedAndSummaryAsOther() {
        val logged = LiveToolAction.parse(
            event("""{"status":"finance_logged","transaction_id":"$task","title":"Рамен"}""", "manage_finance"),
            null
        ) as LiveToolAction.FinanceUpdated
        assertTrue(logged.summary.contains("Рамен"))

        val deleted = LiveToolAction.parse(
            event("""{"status":"finance_deleted","transaction_id":"$task","title":"Кофе"}""", "manage_finance"),
            null
        ) as LiveToolAction.FinanceUpdated
        assertTrue(deleted.summary.contains("Удалено"))

        val summary = LiveToolAction.parse(
            event("""{"status":"ok","period":"month","tx_count":3}""", "manage_finance"),
            null
        )
        assertTrue(summary is LiveToolAction.Other)
    }
}

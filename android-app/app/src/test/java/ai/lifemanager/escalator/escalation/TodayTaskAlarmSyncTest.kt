package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.AndroidAlarmDirective
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class TodayTaskAlarmSyncTest {
    @Test
    fun resolvesCheckInTimestampForInProgressTasksAndScheduledAtOtherwise() {
        val pending = TodayTaskItem(
            id = "task-1",
            title = "Derivatives",
            category = "study_exam",
            status = "pending",
            scheduledAtLocalIso = "2026-11-26T10:25+09:00",
            checkInAtLocalIso = "2026-11-26T11:40+09:00",
            durationMin = 75,
            escalationLevel = EscalationLevel.SOFT_PUSH
        )
        assertEquals("2026-11-26T10:25+09:00", TodayTaskAlarmSync.resolveAlarmTriggerIso(pending))

        val inProgress = pending.copy(status = "in_progress")
        assertEquals("2026-11-26T11:40+09:00", TodayTaskAlarmSync.resolveAlarmTriggerIso(inProgress))

        val legacyInProgress = pending.copy(status = "in_progress", checkInAtLocalIso = null)
        assertEquals("2026-11-26T10:25+09:00", TodayTaskAlarmSync.resolveAlarmTriggerIso(legacyInProgress))
    }

    @Test
    fun deserializesCheckInAtLocalIsoFromOverviewPayload() {
        val json = """
            {
              "id": "task-2",
              "title": "Risk Management",
              "category": "study_routine",
              "status": "in_progress",
              "scheduled_at_local_iso": "2026-11-26T14:05+09:00",
              "check_in_at_local_iso": "2026-11-26T15:20+09:00",
              "duration_min": 75,
              "escalation_level": "soft_push"
            }
        """.trimIndent()
        val parsed = BackendJson.format.decodeFromString<TodayTaskItem>(json)
        assertEquals("2026-11-26T14:05+09:00", parsed.scheduledAtLocalIso)
        assertEquals("2026-11-26T15:20+09:00", parsed.checkInAtLocalIso)
        assertEquals("2026-11-26T15:20+09:00", TodayTaskAlarmSync.resolveAlarmTriggerIso(parsed))
    }

    @Test
    fun findOrphanTaskIdsPrunesForeignAndCompletedAlarmsButKeepsActiveAndTimers() {
        val stored = mapOf(
            "foreign-1" to StoredAlarm(
                directive = AndroidAlarmDirective(
                    taskId = "foreign-1",
                    triggerAtEpochMs = 1_000L,
                    escalationLevel = EscalationLevel.FULLSCREEN_LOCK,
                    ttsKickScript = "Advanced Strategic Management"
                ),
                generation = UUID.randomUUID().toString()
            ),
            "done-1" to StoredAlarm(
                directive = AndroidAlarmDirective(
                    taskId = "done-1",
                    triggerAtEpochMs = 2_000L,
                    escalationLevel = EscalationLevel.SOFT_PUSH,
                    ttsKickScript = "Derivatives"
                ),
                generation = UUID.randomUUID().toString()
            ),
            "active-1" to StoredAlarm(
                directive = AndroidAlarmDirective(
                    taskId = "active-1",
                    triggerAtEpochMs = 3_000L,
                    escalationLevel = EscalationLevel.VOICE_NAG,
                    ttsKickScript = "Active task"
                ),
                generation = UUID.randomUUID().toString()
            ),
            "timer-1" to StoredAlarm(
                directive = AndroidAlarmDirective(
                    taskId = "timer-1",
                    triggerAtEpochMs = 4_000L,
                    escalationLevel = EscalationLevel.SOFT_PUSH,
                    ttsKickScript = "15m timer",
                    autoOpenLiveMic = false,
                    timerSeconds = 900
                ),
                generation = UUID.randomUUID().toString()
            )
        )
        val serverTasks = listOf(
            TodayTaskItem(
                id = "active-1",
                title = "Active task",
                category = "work",
                status = "pending",
                scheduledAtLocalIso = "2026-12-01T14:00+09:00",
                durationMin = 30,
                escalationLevel = EscalationLevel.VOICE_NAG
            ),
            TodayTaskItem(
                id = "done-1",
                title = "Derivatives",
                category = "study_exam",
                status = "completed",
                scheduledAtLocalIso = "2026-12-01T11:00+09:00",
                durationMin = 60,
                escalationLevel = EscalationLevel.SOFT_PUSH
            )
        )

        assertEquals(setOf("foreign-1", "done-1"), TodayTaskAlarmSync.findOrphanTaskIds(stored, serverTasks))
        assertEquals(setOf("foreign-1", "done-1", "active-1"), TodayTaskAlarmSync.findOrphanTaskIds(stored, emptyList()))
    }
}

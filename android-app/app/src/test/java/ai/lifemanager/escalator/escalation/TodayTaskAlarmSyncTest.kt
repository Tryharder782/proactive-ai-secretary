package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.BackendJson
import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Test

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
}

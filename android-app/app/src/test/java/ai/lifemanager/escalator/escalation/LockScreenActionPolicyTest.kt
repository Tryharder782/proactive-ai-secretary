package ai.lifemanager.escalator.escalation

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenActionPolicyTest {

    private fun overviewWith(vararg items: TodayTaskItem) = TasksOverviewResponse(
        timezone = "Asia/Tokyo",
        generatedAtLocalIso = "2026-12-02T10:32:00+09:00",
        expiredCount = 0,
        tasks = items.toList()
    )

    private fun task(id: String, status: String) = TodayTaskItem(
        id = id,
        title = "Будильник на 09:00",
        category = "daily_routine",
        status = status,
        scheduledAtLocalIso = "2026-12-02T09:00:00+09:00",
        durationMin = 15,
        escalationLevel = EscalationLevel.FULLSCREEN_LOCK
    )

    @Test
    fun isTaskStaleOrClosedOnServer_returnsTrueWhenAbsent() {
        val overview = overviewWith(task(id = "other-task", status = "pending"))
        assertTrue(LockScreenActionPolicy.isTaskStaleOrClosedOnServer("missing-task", overview))
    }

    @Test
    fun isTaskStaleOrClosedOnServer_returnsTrueForTerminalStatuses() {
        assertTrue(
            LockScreenActionPolicy.isTaskStaleOrClosedOnServer(
                "t1",
                overviewWith(task(id = "t1", status = "completed"))
            )
        )
        assertTrue(
            LockScreenActionPolicy.isTaskStaleOrClosedOnServer(
                "t2",
                overviewWith(task(id = "t2", status = "cancelled"))
            )
        )
        assertTrue(
            LockScreenActionPolicy.isTaskStaleOrClosedOnServer(
                "t3",
                overviewWith(task(id = "t3", status = "failed_abandoned"))
            )
        )
        assertTrue(
            LockScreenActionPolicy.isTaskStaleOrClosedOnServer(
                "t4",
                overviewWith(task(id = "t4", status = "FAILED_ABANDONED"))
            )
        )
    }

    @Test
    fun isTaskStaleOrClosedOnServer_returnsFalseForActiveStatuses() {
        for (status in listOf("pending", "in_progress", "snoozed", "delegated")) {
            assertFalse(
                "Expected active status $status to keep lock",
                LockScreenActionPolicy.isTaskStaleOrClosedOnServer(
                    "active-1",
                    overviewWith(task(id = "active-1", status = status))
                )
            )
        }
    }

    @Test
    fun failureClassification_matches404And409Rules() {
        assertTrue(LockScreenActionPolicy.isImmediatelyMissingFailure(404))
        assertFalse(LockScreenActionPolicy.isImmediatelyMissingFailure(409))
        assertFalse(LockScreenActionPolicy.isImmediatelyMissingFailure(null))

        assertTrue(LockScreenActionPolicy.shouldVerifyClosureAfterFailure(409))
        assertFalse(LockScreenActionPolicy.shouldVerifyClosureAfterFailure(404))
        assertFalse(LockScreenActionPolicy.shouldVerifyClosureAfterFailure(500))
        assertFalse(LockScreenActionPolicy.shouldVerifyClosureAfterFailure(null))
    }

    @Test
    fun parseCustomSnoozeMinutes_acceptsBoundedIntegersAndRejectsInvalidInput() {
        assertEquals(1, LockScreenActionPolicy.parseCustomSnoozeMinutes("1"))
        assertEquals(15, LockScreenActionPolicy.parseCustomSnoozeMinutes("15"))
        assertEquals(45, LockScreenActionPolicy.parseCustomSnoozeMinutes(" 45 "))
        assertEquals(240, LockScreenActionPolicy.parseCustomSnoozeMinutes("240"))

        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes(""))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("   "))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("0"))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("-5"))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("241"))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("999"))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("15m"))
        assertNull(LockScreenActionPolicy.parseCustomSnoozeMinutes("abc"))
    }
}

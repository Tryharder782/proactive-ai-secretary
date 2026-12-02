package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime

class TaskDetailEditorTest {
    private fun sampleTask(
        notes: String? = "Взять зарядку",
        deadline: String? = "2026-11-29T23:59+09:00",
        fallback: String? = "15 минут блица"
    ) = TodayTaskItem(
        id = "11111111-1111-1111-1111-111111111111",
        title = "Лабораторная работа",
        category = "study_exam",
        status = "pending",
        scheduledAtLocalIso = "2026-11-28T10:00+09:00",
        deadlineLocalIso = deadline,
        durationMin = 90,
        escalationLevel = EscalationLevel.FULLSCREEN_LOCK,
        fallbackAction = fallback,
        notes = notes
    )

    @Test
    fun shiftIsoByMinutesUsesMaxOfScheduledAndNowSoOverdueMovesForward() {
        val now = OffsetDateTime.parse("2026-11-28T14:12:30+09:00")
        val overdue = "2026-11-28T09:00+09:00"
        assertEquals("2026-11-28T14:27+09:00", TaskDetailEditor.shiftIsoByMinutes(overdue, 15, now))

        val future = "2026-11-28T16:00+09:00"
        assertEquals("2026-11-28T17:00+09:00", TaskDetailEditor.shiftIsoByMinutes(future, 60, now))
    }

    @Test
    fun shiftToTomorrowAndCombineLocalDateAndTimePreserveOffset() {
        val now = OffsetDateTime.parse("2026-11-28T14:00+09:00")
        assertEquals(
            "2026-11-29T10:00+09:00",
            TaskDetailEditor.shiftIsoToTomorrowSameTime("2026-11-28T10:00+09:00", now)
        )
        assertEquals(
            "2026-12-01T18:45+09:00",
            TaskDetailEditor.combineLocalDateAndTime(LocalDate.of(2026, 12, 1), 18, 45, "2026-11-28T10:00+09:00")
        )
    }

    @Test
    fun buildUpdateRequestReturnsNullWhenUnchangedAndSetsClearFlagsWhenEmptied() {
        val original = sampleTask()
        assertNull(
            TaskDetailEditor.buildUpdateRequest(
                original = original,
                title = "  Лабораторная   работа ",
                category = "study_exam",
                scheduledAtIso = "2026-11-28T10:00:00+09:00",
                deadlineIso = "2026-11-29T23:59:00+09:00",
                durationMin = 90,
                escalationLevel = EscalationLevel.FULLSCREEN_LOCK,
                notes = " Взять зарядку ",
                fallbackAction = " 15 минут блица "
            )
        )

        val cleared = TaskDetailEditor.buildUpdateRequest(
            original = original,
            title = "Лабораторная #2",
            category = "study_routine",
            scheduledAtIso = "2026-11-28T12:30+09:00",
            deadlineIso = null,
            durationMin = 60,
            escalationLevel = EscalationLevel.VOICE_NAG,
            notes = "",
            fallbackAction = "  "
        )!!
        assertEquals("Лабораторная #2", cleared.title)
        assertEquals("study_routine", cleared.category)
        assertEquals("2026-11-28T12:30+09:00", cleared.scheduledAtIso)
        assertTrue(cleared.clearDeadline)
        assertEquals(60, cleared.durationMin)
        assertEquals(EscalationLevel.VOICE_NAG, cleared.escalationLevel)
        assertTrue(cleared.clearNotes)
        assertTrue(cleared.clearFallbackAction)
    }

    @Test
    fun labelsAndTimeRangesFormatCleanlyInRussian() {
        assertEquals("Через день", TaskDetailEditor.recurrenceLabel("every:2d"))
        assertEquals("Пн, Ср", TaskDetailEditor.recurrenceLabel("mon,wed"))
        assertEquals("10:00 – 11:30", TaskDetailEditor.formatTimeRange("2026-11-28T10:00+09:00", 90))
        assertEquals("Запланировано", TaskDetailEditor.statusLabel("pending"))
        assertEquals("Экзамен", TaskDetailEditor.categoryLabel("study_exam"))
    }
}

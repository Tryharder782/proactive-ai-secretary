package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TaskOverviewOrganizerTest {
    private fun task(
        id: String,
        title: String,
        status: String,
        scheduledAt: String,
        deadline: String? = null,
        completedAt: String? = null,
        durationMin: Int = 45,
        level: EscalationLevel = EscalationLevel.SOFT_PUSH
    ) = TodayTaskItem(
        id = id,
        title = title,
        category = "project",
        status = status,
        scheduledAtLocalIso = scheduledAt,
        deadlineLocalIso = deadline,
        completedAtLocalIso = completedAt,
        durationMin = durationMin,
        escalationLevel = level
    )

    @Test
    fun splitsActiveUpcomingDoneMissedAndBuildsSevenDayChips() {
        val nowIso = "2026-11-22T18:00+09:00"
        val items = listOf(
            // Overdue open-deadline task scheduled yesterday -> stays in Active and maps to Today chip.
            task("1", "Дедлайн до ночи", "pending", "2026-11-21T20:00+09:00", deadline = "2026-11-22T23:59+09:00"),
            // Currently running task -> Active even if scheduled slightly in future check-in.
            task("2", "Проверка кода", "in_progress", "2026-11-22T18:20+09:00"),
            // Future today -> Upcoming
            task("3", "Собрать рюкзак", "pending", "2026-11-22T21:00+09:00"),
            // Tomorrow -> Upcoming (next weekday Mon)
            task("4", "Microeconomics", "pending", "2026-11-23T14:05+09:00", durationMin = 75),
            // Completed -> Done (ignores scheduled vs completed ordering cleanly)
            task("5", "Проверить тест", "completed", "2026-11-22T17:00+09:00", completedAt = "2026-11-22T17:15+09:00"),
            // Missed -> Missed
            task("6", "Утренняя растяжка", "failed_abandoned", "2026-11-22T09:00+09:00"),
            // Cancelled -> Excluded from all tabs
            task("7", "Лишнее", "cancelled", "2026-11-22T22:00+09:00")
        )
        val response = TasksOverviewResponse(
            timezone = "Asia/Tokyo",
            generatedAtLocalIso = nowIso,
            expiredCount = 1,
            tasks = items
        )

        val organized = TaskOverviewOrganizer.organize(response)
        assertEquals(4, organized.planCount)
        assertEquals(2, organized.activeCount)
        assertEquals(2, organized.upcomingCount)
        assertEquals(1, organized.doneCount)
        assertEquals(1, organized.missedCount)

        assertEquals(listOf("1", "2"), organized.activeTasks.map { it.id })
        assertEquals(listOf(LocalDate.of(2026, 11, 22), LocalDate.of(2026, 11, 23)), organized.upcomingByDay.map { it.date })
        assertEquals("Сегодня · Воскресенье, 22 ноя", organized.upcomingByDay[0].header)
        assertEquals("Завтра · Понедельник, 23 ноя", organized.upcomingByDay[1].header)
        assertEquals(listOf("5"), organized.doneByDay.single().tasks.map { it.id })
        assertEquals(listOf("6"), organized.missedByDay.single().tasks.map { it.id })

        // 8 chips: "Все" + 7 consecutive days starting Sun Nov 22
        assertEquals(8, organized.dayChips.size)
        assertEquals("Все", organized.dayChips[0].weekdayShort)
        assertEquals(4, organized.dayChips[0].count)
        assertEquals("Вс", organized.dayChips[1].weekdayShort)
        assertEquals("22", organized.dayChips[1].dayNumber)
        assertEquals(3, organized.dayChips[1].count) // id 1, 2, 3
        assertEquals("Пн", organized.dayChips[2].weekdayShort)
        assertEquals(1, organized.dayChips[2].count) // id 4

        // Selecting today keeps both active tasks (including overdue-deadline from yesterday) + today's upcoming.
        val todayOnly = TaskOverviewOrganizer.organize(response, selectedPlanDate = LocalDate.of(2026, 11, 22))
        assertEquals(listOf("1", "2"), todayOnly.activeTasks.map { it.id })
        assertEquals(listOf("3"), todayOnly.upcomingByDay.single().tasks.map { it.id })

        // Selecting Monday filters out Today's active & upcoming items.
        val monOnly = TaskOverviewOrganizer.organize(response, selectedPlanDate = LocalDate.of(2026, 11, 23))
        assertEquals(emptyList<TodayTaskItem>(), monOnly.activeTasks)
        assertEquals(listOf("4"), monOnly.upcomingByDay.single().tasks.map { it.id })
    }

    @Test
    fun formatsDayHeadersTimesDurationsAndDeadlinesCleanly() {
        val today = LocalDate.of(2026, 11, 22)
        assertEquals("Вчера · Суббота, 21 ноя", TaskOverviewOrganizer.formatDayHeader(today.minusDays(1), today))
        assertEquals("Среда, 25 ноя", TaskOverviewOrganizer.formatDayHeader(today.plusDays(3), today))
        assertEquals("16:55", TaskOverviewOrganizer.formatTimeOnly("2026-11-22T16:55+09:00"))
        assertEquals("45м", TaskOverviewOrganizer.formatDuration(45))
        assertEquals("1ч", TaskOverviewOrganizer.formatDuration(60))
        assertEquals("1ч 15м", TaskOverviewOrganizer.formatDuration(75))
        assertEquals("До 23:59", TaskOverviewOrganizer.formatDeadlineTag("2026-11-22T23:59+09:00", today))
        assertEquals("До 24 ноя 12:00", TaskOverviewOrganizer.formatDeadlineTag("2026-11-24T12:00+09:00", today))
        assertNull(TaskOverviewOrganizer.formatDeadlineTag(null, today))
    }
}

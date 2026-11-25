package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class HomeTaskSpotlightTest {
    private fun task(
        id: String,
        title: String,
        status: String,
        scheduledAt: String,
        completedAt: String? = null,
        deadline: String? = null
    ) = TodayTaskItem(
        id = id,
        title = title,
        category = "project",
        status = status,
        scheduledAtLocalIso = scheduledAt,
        deadlineLocalIso = deadline,
        completedAtLocalIso = completedAt,
        durationMin = 45,
        escalationLevel = EscalationLevel.SOFT_PUSH
    )

    @Test
    fun greetingReflectsTimeOfDayInRussian() {
        assertEquals("Доброе утро", HomeTaskSpotlight.greetingForHour(8))
        assertEquals("Добрый день", HomeTaskSpotlight.greetingForHour(14))
        assertEquals("Добрый вечер", HomeTaskSpotlight.greetingForHour(20))
        assertEquals("Доброй ночи", HomeTaskSpotlight.greetingForHour(2))
        assertEquals("Доброй ночи", HomeTaskSpotlight.greetingForHour(23))
    }

    @Test
    fun prioritizesActiveTaskOverUpcomingAndCountsOnlyTodayDone() {
        val nowIso = "2026-11-26T19:00+09:00"
        val response = TasksOverviewResponse(
            timezone = "Asia/Tokyo",
            generatedAtLocalIso = nowIso,
            expiredCount = 0,
            tasks = listOf(
                task("active-1", "Разобрать эссе", "in_progress", "2026-11-26T18:30+09:00"),
                task("up-today", "Проверить почту", "pending", "2026-11-26T20:00+09:00"),
                task("up-tomorrow", "Лекция по микроэкономике", "pending", "2026-11-27T10:30+09:00"),
                task("done-today", "Утренняя пробежка", "completed", "2026-11-26T08:00+09:00", completedAt = "2026-11-26T08:40+09:00"),
                task("done-yesterday", "Старая задача", "completed", "2026-11-25T15:00+09:00", completedAt = "2026-11-25T15:30+09:00"),
                task("missed-today", "Пропущенная", "failed_abandoned", "2026-11-26T11:00+09:00")
            )
        )

        val summary = HomeTaskSpotlight.build(response)
        assertEquals("Добрый вечер", summary.greeting)
        assertEquals("Четверг, 26 ноя", summary.todayShortLabel)
        assertEquals("active-1", summary.spotlightTask?.id)
        assertTrue(summary.isSpotlightActive)
        assertNull(summary.spotlightDatePrefix)
        assertEquals(1, summary.activeCount)
        assertEquals(3, summary.planCount)
        assertEquals(1, summary.doneTodayCount)
        assertEquals(3, summary.totalTodayCount) // 1 done today + 1 active + 1 upcoming today
    }

    @Test
    fun fallsBackToTomorrowTaskWithPrefixAndHandlesNullOverviewSafely() {
        val emptySummary = HomeTaskSpotlight.build(null, OffsetDateTime.parse("2026-11-26T10:15+09:00"))
        assertEquals("Доброе утро", emptySummary.greeting)
        assertNull(emptySummary.spotlightTask)
        assertFalse(emptySummary.isSpotlightActive)
        assertEquals(0, emptySummary.planCount)

        val tomorrowOnly = TasksOverviewResponse(
            timezone = "Asia/Tokyo",
            generatedAtLocalIso = "2026-11-26T22:00+09:00",
            expiredCount = 0,
            tasks = listOf(
                task("tmrw-1", "Эконометрика", "pending", "2026-11-27T09:00+09:00")
            )
        )
        val tomorrowSummary = HomeTaskSpotlight.build(tomorrowOnly)
        assertEquals("tmrw-1", tomorrowSummary.spotlightTask?.id)
        assertFalse(tomorrowSummary.isSpotlightActive)
        assertEquals("Завтра", tomorrowSummary.spotlightDatePrefix)
    }
}

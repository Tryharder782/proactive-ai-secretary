package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Pure helper extracting the next actionable spotlight task and daily progress for Focus/Paper Home. */
object HomeTaskSpotlight {
    data class Summary(
        val spotlightTask: TodayTaskItem?,
        val isSpotlightActive: Boolean,
        val spotlightDatePrefix: String?,
        val activeCount: Int,
        val planCount: Int,
        val doneTodayCount: Int,
        val totalTodayCount: Int,
        val greeting: String,
        val todayShortLabel: String,
        val nonRoutinePlanCount: Int = planCount,
        val routinePlanCount: Int = 0
    )

    fun greetingForHour(hour: Int): String = when (hour) {
        in 5..11 -> "Доброе утро"
        in 12..17 -> "Добрый день"
        in 18..22 -> "Добрый вечер"
        else -> "Доброй ночи"
    }

    fun build(
        overview: TasksOverviewResponse?,
        nowOverride: OffsetDateTime? = null
    ): Summary {
        val zone = overview?.timezone?.let { tz ->
            runCatching { ZoneId.of(tz) }.getOrNull()
        } ?: ZoneId.systemDefault()
        val now = nowOverride
            ?: overview?.generatedAtLocalIso?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
            ?: ZonedDateTime.now(zone).toOffsetDateTime()
        val today = now.toLocalDate()
        val greeting = greetingForHour(now.hour)
        val todayShortLabel = formatShortDate(today)

        if (overview == null) {
            return Summary(
                spotlightTask = null,
                isSpotlightActive = false,
                spotlightDatePrefix = null,
                activeCount = 0,
                planCount = 0,
                doneTodayCount = 0,
                totalTodayCount = 0,
                greeting = greeting,
                todayShortLabel = todayShortLabel,
                nonRoutinePlanCount = 0,
                routinePlanCount = 0
            )
        }

        val organized = TaskOverviewOrganizer.organize(overview, selectedPlanDate = null)
        val activeFirst = organized.activeTasks.firstOrNull()
        val todayUpcomingGroup = organized.upcomingByDay.firstOrNull { it.date == today }
        val nearestUpcomingGroup = todayUpcomingGroup ?: organized.upcomingByDay.firstOrNull()

        val spotlightTask = activeFirst ?: nearestUpcomingGroup?.tasks?.firstOrNull()
        val isSpotlightActive = activeFirst != null
        val spotlightDatePrefix = when {
            spotlightTask == null -> null
            isSpotlightActive -> null
            nearestUpcomingGroup == null || nearestUpcomingGroup.date == today -> null
            nearestUpcomingGroup.date == today.plusDays(1) -> "Завтра"
            else -> weekdayShort(nearestUpcomingGroup.date.dayOfWeek)
        }

        val doneTodayCount = organized.doneByDay
            .firstOrNull { it.date == today }
            ?.tasks
            ?.size
            ?: 0
        val remainingTodayCount = organized.activeTasks.size + (todayUpcomingGroup?.tasks?.size ?: 0)

        return Summary(
            spotlightTask = spotlightTask,
            isSpotlightActive = isSpotlightActive,
            spotlightDatePrefix = spotlightDatePrefix,
            activeCount = organized.activeCount,
            planCount = organized.planCount,
            doneTodayCount = doneTodayCount,
            totalTodayCount = doneTodayCount + remainingTodayCount,
            greeting = greeting,
            todayShortLabel = todayShortLabel,
            nonRoutinePlanCount = organized.nonRoutinePlanCount,
            routinePlanCount = organized.routinePlanCount
        )
    }

    private fun formatShortDate(date: LocalDate): String =
        "${weekdayFull(date.dayOfWeek)}, ${date.dayOfMonth} ${monthShortGenitive(date.month)}"

    private fun weekdayShort(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "Пн"
        DayOfWeek.TUESDAY -> "Вт"
        DayOfWeek.WEDNESDAY -> "Ср"
        DayOfWeek.THURSDAY -> "Чт"
        DayOfWeek.FRIDAY -> "Пт"
        DayOfWeek.SATURDAY -> "Сб"
        DayOfWeek.SUNDAY -> "Вс"
    }

    private fun weekdayFull(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "Понедельник"
        DayOfWeek.TUESDAY -> "Вторник"
        DayOfWeek.WEDNESDAY -> "Среда"
        DayOfWeek.THURSDAY -> "Четверг"
        DayOfWeek.FRIDAY -> "Пятница"
        DayOfWeek.SATURDAY -> "Суббота"
        DayOfWeek.SUNDAY -> "Воскресенье"
    }

    private fun monthShortGenitive(month: Month): String = when (month) {
        Month.JANUARY -> "янв"
        Month.FEBRUARY -> "фев"
        Month.MARCH -> "мар"
        Month.APRIL -> "апр"
        Month.MAY -> "мая"
        Month.JUNE -> "июн"
        Month.JULY -> "июл"
        Month.AUGUST -> "авг"
        Month.SEPTEMBER -> "сен"
        Month.OCTOBER -> "окт"
        Month.NOVEMBER -> "ноя"
        Month.DECEMBER -> "дек"
    }
}

package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Groups backend task overview items into weekly chips, active/upcoming plan, done, and missed tabs. */
object TaskOverviewOrganizer {
    enum class MainTab {
        PLAN,
        DONE,
        MISSED
    }

    data class DayChip(
        val date: LocalDate?,
        val weekdayShort: String,
        val dayNumber: String?,
        val count: Int,
        val isToday: Boolean
    )

    data class DayGroup(
        val date: LocalDate,
        val header: String,
        val tasks: List<TodayTaskItem>
    )

    data class Organized(
        val planCount: Int,
        val activeCount: Int,
        val upcomingCount: Int,
        val doneCount: Int,
        val missedCount: Int,
        val dayChips: List<DayChip>,
        val activeTasks: List<TodayTaskItem>,
        val upcomingByDay: List<DayGroup>,
        val doneByDay: List<DayGroup>,
        val missedByDay: List<DayGroup>
    )

    private val ACTIVE_STATUSES = setOf("pending", "in_progress", "snoozed", "delegated")
    private val HH_MM_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

    fun organize(
        response: TasksOverviewResponse,
        selectedPlanDate: LocalDate? = null
    ): Organized {
        val zone = runCatching { ZoneId.of(response.timezone) }.getOrElse { ZoneId.systemDefault() }
        val now = parseOffsetTime(response.generatedAtLocalIso) ?: ZonedDateTime.now(zone).toOffsetDateTime()
        val today = now.toLocalDate()

        val planTasks = response.tasks
            .filter { it.status in ACTIVE_STATUSES }
            .sortedBy { parseOffsetTime(it.scheduledAtLocalIso) ?: OffsetDateTime.MAX }
        val doneTasks = response.tasks
            .filter { it.status == "completed" }
            .sortedByDescending { parseOffsetTime(it.completedAtLocalIso ?: it.scheduledAtLocalIso) ?: OffsetDateTime.MIN }
        val missedTasks = response.tasks
            .filter { it.status == "failed_abandoned" }
            .sortedByDescending { parseOffsetTime(it.scheduledAtLocalIso) ?: OffsetDateTime.MIN }

        val allActive = mutableListOf<TodayTaskItem>()
        val allUpcoming = mutableListOf<TodayTaskItem>()
        for (task in planTasks) {
            val start = parseOffsetTime(task.scheduledAtLocalIso)
            val isActiveNow = task.status == "in_progress" || (start != null && !start.isAfter(now))
            if (isActiveNow) {
                allActive.add(task)
            } else {
                allUpcoming.add(task)
            }
        }

        val countByDay = HashMap<LocalDate, Int>()
        for (task in planTasks) {
            val d = effectivePlanDate(task, today) ?: continue
            countByDay[d] = (countByDay[d] ?: 0) + 1
        }

        val chips = buildList {
            add(
                DayChip(
                    date = null,
                    weekdayShort = "Все",
                    dayNumber = null,
                    count = planTasks.size,
                    isToday = false
                )
            )
            for (offset in 0L..6L) {
                val date = today.plusDays(offset)
                add(
                    DayChip(
                        date = date,
                        weekdayShort = weekdayShort(date.dayOfWeek),
                        dayNumber = date.dayOfMonth.toString(),
                        count = countByDay[date] ?: 0,
                        isToday = offset == 0L
                    )
                )
            }
        }

        val filteredActive = if (selectedPlanDate == null) {
            allActive
        } else {
            allActive.filter { effectivePlanDate(it, today) == selectedPlanDate }
        }
        val filteredUpcoming = if (selectedPlanDate == null) {
            allUpcoming
        } else {
            allUpcoming.filter { effectivePlanDate(it, today) == selectedPlanDate }
        }

        val upcomingByDay = filteredUpcoming
            .groupBy { parseOffsetTime(it.scheduledAtLocalIso)?.toLocalDate() ?: today }
            .entries
            .sortedBy { it.key }
            .map { (date, list) -> DayGroup(date, formatDayHeader(date, today), list) }

        val doneByDay = doneTasks
            .groupBy { parseOffsetTime(it.completedAtLocalIso ?: it.scheduledAtLocalIso)?.toLocalDate() ?: today }
            .entries
            .sortedByDescending { it.key }
            .map { (date, list) -> DayGroup(date, formatDayHeader(date, today), list) }

        val missedByDay = missedTasks
            .groupBy { parseOffsetTime(it.scheduledAtLocalIso)?.toLocalDate() ?: today }
            .entries
            .sortedByDescending { it.key }
            .map { (date, list) -> DayGroup(date, formatDayHeader(date, today), list) }

        return Organized(
            planCount = planTasks.size,
            activeCount = allActive.size,
            upcomingCount = allUpcoming.size,
            doneCount = doneTasks.size,
            missedCount = missedTasks.size,
            dayChips = chips,
            activeTasks = filteredActive,
            upcomingByDay = upcomingByDay,
            doneByDay = doneByDay,
            missedByDay = missedByDay
        )
    }

    fun formatDayHeader(date: LocalDate, today: LocalDate): String {
        val base = "${weekdayFull(date.dayOfWeek)}, ${date.dayOfMonth} ${monthShortGenitive(date.month)}"
        return when (date) {
            today -> "Сегодня · $base"
            today.plusDays(1) -> "Завтра · $base"
            today.minusDays(1) -> "Вчера · $base"
            else -> base
        }
    }

    fun formatTimeOnly(iso: String): String {
        parseOffsetTime(iso)?.let { return it.format(HH_MM_FORMATTER) }
        val tIndex = iso.indexOf('T')
        if (tIndex >= 0 && iso.length >= tIndex + 6) {
            return iso.substring(tIndex + 1, tIndex + 6)
        }
        return iso
    }

    fun formatDuration(minutes: Int): String {
        if (minutes < 60) return "${minutes}м"
        val hours = minutes / 60
        val rem = minutes % 60
        return if (rem == 0) "${hours}ч" else "${hours}ч ${rem}м"
    }

    fun formatDeadlineTag(deadlineIso: String?, taskDate: LocalDate?): String? {
        if (deadlineIso.isNullOrBlank()) return null
        val parsed = parseOffsetTime(deadlineIso) ?: return "До ${formatTimeOnly(deadlineIso)}"
        val time = parsed.format(HH_MM_FORMATTER)
        return if (taskDate != null && parsed.toLocalDate() == taskDate) {
            "До $time"
        } else {
            "До ${parsed.dayOfMonth} ${monthShortGenitive(parsed.month)} $time"
        }
    }

    fun parseTaskLocalDate(iso: String): LocalDate? = parseOffsetTime(iso)?.toLocalDate()

    private fun effectivePlanDate(task: TodayTaskItem, today: LocalDate): LocalDate? {
        val scheduledDate = parseOffsetTime(task.scheduledAtLocalIso)?.toLocalDate() ?: return null
        return if (scheduledDate.isBefore(today)) today else scheduledDate
    }

    private fun parseOffsetTime(iso: String): OffsetDateTime? =
        runCatching { OffsetDateTime.parse(iso) }.getOrNull()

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

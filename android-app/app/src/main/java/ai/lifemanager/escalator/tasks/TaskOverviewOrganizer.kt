package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import androidx.compose.runtime.Immutable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Groups backend task overview items into weekly chips, task vs routine split, chronological day timelines, done, and missed tabs. */
object TaskOverviewOrganizer {
    enum class MainTab {
        PLAN,
        DONE,
        MISSED
    }

    enum class PlanScopeFilter {
        ALL,
        TASKS_ONLY,
        ROUTINE_ONLY
    }

    enum class TimelineNodeState {
        COMPLETED_TODAY,
        CURRENT,
        UPCOMING
    }

    @Immutable
    data class DayChip(
        val date: LocalDate?,
        val weekdayShort: String,
        val dayNumber: String?,
        val count: Int,
        val isToday: Boolean,
        val nonRoutineCount: Int = count,
        val routineCount: Int = 0
    )

    @Immutable
    data class DayGroup(
        val date: LocalDate,
        val header: String,
        val tasks: List<TodayTaskItem>
    )

    @Immutable
    data class PlanTimelineEntry(
        val task: TodayTaskItem,
        val isRoutine: Boolean,
        val isCompletedToday: Boolean,
        val isActiveNow: Boolean,
        val nodeState: TimelineNodeState,
        val scheduledTimeLabel: String = formatTimeOnly(task.scheduledAtLocalIso),
        val completedTimeLabel: String? = if (isCompletedToday) {
            formatTimeOnly(task.completedAtLocalIso ?: task.scheduledAtLocalIso)
        } else {
            null
        },
        val durationLabel: String = formatDuration(task.durationMin),
        val deadlineTag: String? = if (!isCompletedToday) {
            formatDeadlineTag(task.deadlineLocalIso, parseTaskLocalDate(task.scheduledAtLocalIso))
        } else {
            null
        },
        val checkInLabel: String? = if (!isCompletedToday && task.status == "in_progress") {
            task.checkInAtLocalIso?.takeIf { it.isNotBlank() }?.let { "Проверка ${formatTimeOnly(it)}" } ?: "В работе"
        } else {
            null
        }
    )

    @Immutable
    data class PlanDayTimeline(
        val date: LocalDate,
        val header: String,
        val isToday: Boolean,
        val nonRoutineCount: Int,
        val routineCount: Int,
        val completedTodayCount: Int,
        val entries: List<PlanTimelineEntry>,
        val currentBeaconTaskId: String?
    )

    @Immutable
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
        val missedByDay: List<DayGroup>,
        val todayDate: LocalDate = LocalDate.now(),
        val nonRoutinePlanCount: Int = planCount,
        val routinePlanCount: Int = 0,
        val filteredNonRoutineCount: Int = nonRoutinePlanCount,
        val filteredRoutineCount: Int = routinePlanCount,
        val planDays: List<PlanDayTimeline> = emptyList(),
        val todayBeaconTaskId: String? = null
    )

    private val ACTIVE_STATUSES = setOf("pending", "in_progress", "snoozed", "delegated")
    private val HH_MM_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

    fun isRoutine(task: TodayTaskItem): Boolean = !task.recurrenceRule.isNullOrBlank()

    fun organize(
        response: TasksOverviewResponse,
        selectedPlanDate: LocalDate? = null,
        scopeFilter: PlanScopeFilter = PlanScopeFilter.ALL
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
        val activeIds = HashSet<String>(planTasks.size)
        for (task in planTasks) {
            val start = parseOffsetTime(task.scheduledAtLocalIso)
            val isActiveNow = task.status == "in_progress" || (start != null && !start.isAfter(now))
            if (isActiveNow) {
                allActive.add(task)
                activeIds.add(task.id)
            } else {
                allUpcoming.add(task)
            }
        }

        val nonRoutinePlanCount = planTasks.count { !isRoutine(it) }
        val routinePlanCount = planTasks.size - nonRoutinePlanCount

        val countByDay = HashMap<LocalDate, Int>()
        val nonRoutineByDay = HashMap<LocalDate, Int>()
        val routineByDay = HashMap<LocalDate, Int>()
        for (task in planTasks) {
            val d = effectivePlanDate(task, today) ?: continue
            countByDay[d] = (countByDay[d] ?: 0) + 1
            if (isRoutine(task)) {
                routineByDay[d] = (routineByDay[d] ?: 0) + 1
            } else {
                nonRoutineByDay[d] = (nonRoutineByDay[d] ?: 0) + 1
            }
        }

        val chips = buildList {
            add(
                DayChip(
                    date = null,
                    weekdayShort = "Все",
                    dayNumber = null,
                    count = planTasks.size,
                    isToday = false,
                    nonRoutineCount = nonRoutinePlanCount,
                    routineCount = routinePlanCount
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
                        isToday = offset == 0L,
                        nonRoutineCount = nonRoutineByDay[date] ?: 0,
                        routineCount = routineByDay[date] ?: 0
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

        val todayCompletedTasks = doneTasks
            .filter { task ->
                val scheduledDate = parseOffsetTime(task.scheduledAtLocalIso)?.toLocalDate()
                val completedDate = task.completedAtLocalIso?.let { parseOffsetTime(it)?.toLocalDate() }
                scheduledDate == today || completedDate == today
            }
            .sortedBy { parseOffsetTime(it.scheduledAtLocalIso) ?: OffsetDateTime.MAX }

        val planByDate = planTasks.groupBy { effectivePlanDate(it, today) ?: today }
        val allDatesForPlan = linkedSetOf<LocalDate>().apply {
            if (selectedPlanDate == null || selectedPlanDate == today) {
                if ((planByDate[today]?.isNotEmpty() == true) || todayCompletedTasks.isNotEmpty()) {
                    add(today)
                }
            }
            planByDate.keys.sorted().forEach { date ->
                if (selectedPlanDate == null || date == selectedPlanDate) {
                    add(date)
                }
            }
        }

        val todayPlanTasks = planByDate[today].orEmpty()
        val todayBeaconTaskId = todayPlanTasks.firstOrNull { it.status == "in_progress" }?.id
            ?: todayPlanTasks.firstOrNull { it.id in activeIds }?.id
            ?: todayPlanTasks.firstOrNull()?.id

        val uncompletedInDateScope = planTasks.filter { selectedPlanDate == null || (effectivePlanDate(it, today) ?: today) == selectedPlanDate }
        val filteredNonRoutineCount = uncompletedInDateScope.count { !isRoutine(it) }
        val filteredRoutineCount = uncompletedInDateScope.size - filteredNonRoutineCount

        val planDays = allDatesForPlan
            .sorted()
            .mapNotNull { date ->
                val dayUncompleted = planByDate[date].orEmpty()
                val combined = if (date == today) {
                    (dayUncompleted + todayCompletedTasks).distinctBy { it.id }
                } else {
                    dayUncompleted
                }
                val entries = combined
                    .asSequence()
                    .filter { task ->
                        val routine = isRoutine(task)
                        when (scopeFilter) {
                            PlanScopeFilter.ALL -> true
                            PlanScopeFilter.TASKS_ONLY -> !routine
                            PlanScopeFilter.ROUTINE_ONLY -> routine
                        }
                    }
                    .sortedBy { parseOffsetTime(it.scheduledAtLocalIso) ?: OffsetDateTime.MAX }
                    .map { task ->
                        val completedToday = task.status == "completed"
                        val routine = isRoutine(task)
                        val activeNow = !completedToday && task.id in activeIds
                        val nodeState = when {
                            completedToday -> TimelineNodeState.COMPLETED_TODAY
                            date == today && task.id == todayBeaconTaskId -> TimelineNodeState.CURRENT
                            else -> TimelineNodeState.UPCOMING
                        }
                        val scheduledOffset = parseOffsetTime(task.scheduledAtLocalIso)
                        val scheduledTime = scheduledOffset?.format(HH_MM_FORMATTER) ?: formatTimeOnly(task.scheduledAtLocalIso)
                        val completedTime = if (completedToday) {
                            task.completedAtLocalIso?.let(::formatTimeOnly) ?: scheduledTime
                        } else {
                            null
                        }
                        val deadlineText = if (!completedToday) {
                            formatDeadlineTag(task.deadlineLocalIso, scheduledOffset?.toLocalDate())
                        } else {
                            null
                        }
                        val checkInText = if (!completedToday && task.status == "in_progress") {
                            task.checkInAtLocalIso?.takeIf { it.isNotBlank() }?.let { "Проверка ${formatTimeOnly(it)}" }
                                ?: "В работе"
                        } else {
                            null
                        }
                        PlanTimelineEntry(
                            task = task,
                            isRoutine = routine,
                            isCompletedToday = completedToday,
                            isActiveNow = activeNow,
                            nodeState = nodeState,
                            scheduledTimeLabel = scheduledTime,
                            completedTimeLabel = completedTime,
                            durationLabel = formatDuration(task.durationMin),
                            deadlineTag = deadlineText,
                            checkInLabel = checkInText
                        )
                    }
                    .toList()

                if (entries.isEmpty()) {
                    null
                } else {
                    val uncompletedEntries = entries.filterNot { it.isCompletedToday }
                    val dayNonRoutine = uncompletedEntries.count { !it.isRoutine }
                    val dayRoutine = uncompletedEntries.size - dayNonRoutine
                    val completedCount = entries.count { it.isCompletedToday }
                    val beaconHere = todayBeaconTaskId?.takeIf { beaconId ->
                        date == today && entries.any { !it.isCompletedToday && it.task.id == beaconId }
                    }
                    PlanDayTimeline(
                        date = date,
                        header = formatDayHeader(date, today),
                        isToday = date == today,
                        nonRoutineCount = dayNonRoutine,
                        routineCount = dayRoutine,
                        completedTodayCount = completedCount,
                        entries = entries,
                        currentBeaconTaskId = beaconHere
                    )
                }
            }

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
            missedByDay = missedByDay,
            todayDate = today,
            nonRoutinePlanCount = nonRoutinePlanCount,
            routinePlanCount = routinePlanCount,
            filteredNonRoutineCount = filteredNonRoutineCount,
            filteredRoutineCount = filteredRoutineCount,
            planDays = planDays,
            todayBeaconTaskId = todayBeaconTaskId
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

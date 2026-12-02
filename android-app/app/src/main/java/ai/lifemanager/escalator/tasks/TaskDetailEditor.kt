package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object TaskDetailEditor {
    private val ruLocale = Locale.forLanguageTag("ru")
    private val fullDateTimeFormatter = DateTimeFormatter.ofPattern("EE, d MMM · HH:mm", ruLocale)
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", ruLocale)
    private val shortDateFormatter = DateTimeFormatter.ofPattern("EE, d MMM", ruLocale)

    private val dayMap = mapOf(
        "mon" to "Пн",
        "tue" to "Вт",
        "wed" to "Ср",
        "thu" to "Чт",
        "fri" to "Пт",
        "sat" to "Сб",
        "sun" to "Вс"
    )

    fun categoryLabel(category: String): String = when (category) {
        "study_exam" -> "Экзамен"
        "study_routine" -> "Учёба"
        "project" -> "Проект"
        "life" -> "Жизнь"
        else -> "Задача"
    }

    fun statusLabel(status: String): String = when (status) {
        "pending" -> "Запланировано"
        "in_progress" -> "В работе"
        "snoozed" -> "Перенесено"
        "delegated" -> "Делегировано"
        "completed" -> "Выполнено"
        "failed_abandoned" -> "Пропущено"
        "cancelled" -> "Отменено"
        else -> status
    }

    fun escalationLabel(level: EscalationLevel): String = when (level) {
        EscalationLevel.SOFT_PUSH -> "Мягко"
        EscalationLevel.VOICE_NAG -> "Настойчиво"
        EscalationLevel.FULLSCREEN_LOCK -> "Блокировка"
    }

    fun recurrenceLabel(rule: String?): String? {
        val clean = rule?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            clean == "daily" -> "Ежедневно"
            clean == "weekdays" -> "По будням"
            clean == "weekends" -> "По выходным"
            clean == "weekly" -> "Еженедельно"
            clean.startsWith("every:") && clean.endsWith("d") -> {
                val days = clean.removePrefix("every:").removeSuffix("d").toIntOrNull()
                when {
                    days == null -> clean
                    days == 1 -> "Ежедневно"
                    days == 2 -> "Через день"
                    else -> "Каждые $days дн."
                }
            }
            else -> {
                val tokens = clean.split(',').mapNotNull { token -> dayMap[token.trim()] }
                if (tokens.isNotEmpty()) tokens.joinToString(", ") else rule.trim()
            }
        }
    }

    fun parseOffsetDateTime(iso: String?): OffsetDateTime? {
        val raw = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { OffsetDateTime.parse(raw) }.getOrElse {
            runCatching {
                LocalDateTime.parse(raw).atOffset(OffsetDateTime.now().offset)
            }.getOrNull()
        }
    }

    fun formatFullDateTime(iso: String?): String {
        val dt = parseOffsetDateTime(iso) ?: return ""
        return fullDateTimeFormatter.format(dt)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(ruLocale) else it.toString() }
    }

    fun formatShortDate(iso: String?): String {
        val dt = parseOffsetDateTime(iso) ?: return ""
        return shortDateFormatter.format(dt)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(ruLocale) else it.toString() }
    }

    fun formatTimeOnly(iso: String?): String {
        val dt = parseOffsetDateTime(iso) ?: return ""
        return timeFormatter.format(dt)
    }

    fun formatTimeRange(scheduledIso: String, durationMin: Int): String {
        val start = parseOffsetDateTime(scheduledIso) ?: return ""
        val end = start.plusMinutes(durationMin.coerceAtLeast(1).toLong())
        return "${timeFormatter.format(start)} – ${timeFormatter.format(end)}"
    }

    fun shiftIsoByMinutes(
        iso: String,
        minutes: Long,
        now: OffsetDateTime = OffsetDateTime.now()
    ): String {
        val scheduled = parseOffsetDateTime(iso) ?: now
        val anchor = if (scheduled.isAfter(now)) scheduled else now.withOffsetSameInstant(scheduled.offset)
        return anchor.plusMinutes(minutes).withSecond(0).withNano(0).toString()
    }

    fun shiftIsoToTomorrowSameTime(
        iso: String,
        now: OffsetDateTime = OffsetDateTime.now()
    ): String {
        val scheduled = parseOffsetDateTime(iso) ?: now
        val todayInOffset = now.withOffsetSameInstant(scheduled.offset).toLocalDate()
        val tomorrow = todayInOffset.plusDays(1)
        val localTime = scheduled.toLocalTime().withSecond(0).withNano(0)
        return OffsetDateTime.of(tomorrow, localTime, scheduled.offset).toString()
    }

    fun combineLocalDateAndTime(
        date: LocalDate,
        hour: Int,
        minute: Int,
        referenceIso: String?
    ): String {
        val offset = parseOffsetDateTime(referenceIso)?.offset ?: OffsetDateTime.now().offset
        val time = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        return OffsetDateTime.of(date, time, offset).toString()
    }

    fun utcDateMillisToLocalDate(millis: Long): LocalDate =
        java.time.Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    fun localDateToUtcMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun buildUpdateRequest(
        original: TodayTaskItem,
        title: String,
        category: String,
        scheduledAtIso: String,
        deadlineIso: String?,
        durationMin: Int,
        escalationLevel: EscalationLevel,
        notes: String,
        fallbackAction: String
    ): TaskUpdateRequest? {
        val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
        val cleanNotes = notes.trim()
        val origNotes = original.notes?.trim().orEmpty()
        val cleanFallback = fallbackAction.trim()
        val origFallback = original.fallbackAction?.trim().orEmpty()
        val cleanDeadline = deadlineIso?.trim()?.takeIf { it.isNotEmpty() }

        val titlePatch = cleanTitle.takeIf { it.isNotEmpty() && it != original.title }
        val categoryPatch = category.takeIf { it != original.category }
        val scheduledPatch = scheduledAtIso.takeIf { !sameInstant(it, original.scheduledAtLocalIso) }

        val deadlineCleared = original.deadlineLocalIso != null && cleanDeadline == null
        val deadlinePatch = if (!deadlineCleared && cleanDeadline != null) {
            cleanDeadline.takeIf { original.deadlineLocalIso == null || !sameInstant(it, original.deadlineLocalIso) }
        } else {
            null
        }

        val durationPatch = durationMin.takeIf { it != original.durationMin }
        val escalationPatch = escalationLevel.takeIf { it != original.escalationLevel }

        val notesCleared = origNotes.isNotEmpty() && cleanNotes.isEmpty()
        val notesPatch = if (!notesCleared && cleanNotes != origNotes && cleanNotes.isNotEmpty()) cleanNotes else null

        val fallbackCleared = origFallback.isNotEmpty() && cleanFallback.isEmpty()
        val fallbackPatch = if (!fallbackCleared && cleanFallback != origFallback && cleanFallback.isNotEmpty()) {
            cleanFallback
        } else {
            null
        }

        if (titlePatch == null &&
            categoryPatch == null &&
            scheduledPatch == null &&
            deadlinePatch == null &&
            !deadlineCleared &&
            durationPatch == null &&
            escalationPatch == null &&
            notesPatch == null &&
            !notesCleared &&
            fallbackPatch == null &&
            !fallbackCleared
        ) {
            return null
        }

        return TaskUpdateRequest(
            title = titlePatch,
            category = categoryPatch,
            scheduledAtIso = scheduledPatch,
            deadlineIso = deadlinePatch,
            clearDeadline = deadlineCleared,
            durationMin = durationPatch,
            escalationLevel = escalationPatch,
            fallbackAction = fallbackPatch,
            clearFallbackAction = fallbackCleared,
            notes = notesPatch,
            clearNotes = notesCleared
        )
    }

    private fun sameInstant(a: String, b: String): Boolean {
        val pa = parseOffsetDateTime(a)
        val pb = parseOffsetDateTime(b)
        return if (pa != null && pb != null) pa.toInstant() == pb.toInstant() else a == b
    }
}

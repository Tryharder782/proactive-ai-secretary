package ai.lifemanager.escalator.ideas

import ai.lifemanager.escalator.net.dto.IdeaItem
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object IdeasOrganizer {
    val SUGGESTED_TAGS: List<String> = listOf("Проект", "Учёба", "Контент", "Жизнь", "Покупки")

    data class Feed(
        val activeCount: Int,
        val archivedCount: Int,
        val availableTags: List<String>,
        val visibleItems: List<IdeaItem>
    )

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("ru"))
    private val dayMonthFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))
    private val dayMonthYearFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru"))

    fun organize(
        items: List<IdeaItem>,
        selectedTag: String? = null,
        showArchived: Boolean = false,
        query: String = ""
    ): Feed {
        val activeCount = items.count { !it.archived }
        val archivedCount = items.size - activeCount

        val scoped = items.filter { it.archived == showArchived }
        val tagCounts = linkedMapOf<String, Pair<String, Int>>()
        for (item in scoped) {
            val rawTag = item.tag?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val key = rawTag.lowercase(Locale.ROOT)
            val prev = tagCounts[key]
            tagCounts[key] = if (prev == null) rawTag to 1 else prev.first to (prev.second + 1)
        }
        val availableTags = tagCounts.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase(Locale.ROOT) })
            .map { it.first }

        val cleanTagFilter = selectedTag?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        val cleanQuery = query.trim().lowercase(Locale.ROOT)

        val visible = scoped
            .filter { item ->
                val matchesTag = cleanTagFilter == null ||
                    item.tag?.trim()?.lowercase(Locale.ROOT) == cleanTagFilter
                val matchesQuery = cleanQuery.isEmpty() ||
                    item.title.lowercase(Locale.ROOT).contains(cleanQuery) ||
                    item.body.lowercase(Locale.ROOT).contains(cleanQuery) ||
                    (item.tag?.lowercase(Locale.ROOT)?.contains(cleanQuery) == true)
                matchesTag && matchesQuery
            }
            .sortedWith(
                compareByDescending<IdeaItem> { it.pinned }
                    .thenByDescending { parseInstant(it.updatedAtIso)?.epochSecond ?: Long.MIN_VALUE }
                    .thenByDescending { parseInstant(it.updatedAtIso)?.nano ?: 0 }
                    .thenByDescending { it.updatedAtIso }
                    .thenBy { it.id }
            )

        return Feed(
            activeCount = activeCount,
            archivedCount = archivedCount,
            availableTags = availableTags,
            visibleItems = visible
        )
    }

    fun mergeQuickTags(existingTags: List<String>): List<String> {
        val seen = linkedMapOf<String, String>()
        for (tag in existingTags + SUGGESTED_TAGS) {
            val clean = tag.trim().takeIf { it.isNotEmpty() } ?: continue
            seen.putIfAbsent(clean.lowercase(Locale.ROOT), clean)
        }
        return seen.values.toList()
    }

    fun formatDate(
        iso: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
        now: LocalDate = LocalDate.now(zoneId)
    ): String {
        val instant = parseInstant(iso) ?: return ""
        val zoned = instant.atZone(zoneId)
        val date = zoned.toLocalDate()
        return when {
            date == now -> "Сегодня, ${timeFormatter.format(zoned)}"
            date == now.minusDays(1) -> "Вчера"
            date.year == now.year -> dayMonthFormatter.format(zoned).trimEnd('.')
            else -> dayMonthYearFormatter.format(zoned).trimEnd('.')
        }
    }

    private fun parseInstant(iso: String): Instant? {
        val trimmed = iso.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { Instant.parse(trimmed) }.getOrElse {
            runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
        }
    }
}

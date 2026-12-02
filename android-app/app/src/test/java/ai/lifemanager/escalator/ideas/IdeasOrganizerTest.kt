package ai.lifemanager.escalator.ideas

import ai.lifemanager.escalator.net.dto.IdeaItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class IdeasOrganizerTest {
    private fun idea(
        id: String,
        title: String,
        body: String = "",
        tag: String? = null,
        pinned: Boolean = false,
        archived: Boolean = false,
        updatedAtIso: String = "2026-11-27T12:00:00Z"
    ) = IdeaItem(
        id = id,
        title = title,
        body = body,
        tag = tag,
        pinned = pinned,
        archived = archived,
        createdAtIso = updatedAtIso,
        updatedAtIso = updatedAtIso
    )

    @Test
    fun organizeSortsPinnedFirstThenNewestAndCountsActiveVsArchived() {
        val older = idea("1", "Старая идея", updatedAtIso = "2026-11-25T09:00:00Z", tag = "Проект")
        val newer = idea("2", "Новая идея", updatedAtIso = "2026-11-27T15:00:00Z", tag = "Учёба")
        val pinnedOld = idea("3", "Важная закреплённая", pinned = true, updatedAtIso = "2026-11-20T09:00:00Z", tag = "Проект")
        val archived = idea("4", "Архивная", archived = true, updatedAtIso = "2026-11-27T18:00:00Z", tag = "Архив")

        val activeFeed = IdeasOrganizer.organize(listOf(older, newer, pinnedOld, archived))
        assertEquals(3, activeFeed.activeCount)
        assertEquals(1, activeFeed.archivedCount)
        assertEquals(listOf("3", "2", "1"), activeFeed.visibleItems.map { it.id })
        assertEquals(listOf("Проект", "Учёба"), activeFeed.availableTags)

        val archivedFeed = IdeasOrganizer.organize(listOf(older, newer, pinnedOld, archived), showArchived = true)
        assertEquals(listOf("4"), archivedFeed.visibleItems.map { it.id })
    }

    @Test
    fun organizeFiltersCaseInsensitivelyByTagAndSearchQuery() {
        val items = listOf(
            idea("1", "Подкаст по экономике", body = "Труд и зарплаты", tag = "Контент"),
            idea("2", "Телеграм-бот", body = "Экспорт CSV", tag = "Проект")
        )
        val byTag = IdeasOrganizer.organize(items, selectedTag = "контент")
        assertEquals(listOf("1"), byTag.visibleItems.map { it.id })

        val byQuery = IdeasOrganizer.organize(items, query = "csv")
        assertEquals(listOf("2"), byQuery.visibleItems.map { it.id })
    }

    @Test
    fun formatDateFormatsTodayYesterdayAndOlderDatesInTargetZone() {
        val zone = ZoneId.of("Asia/Tokyo")
        val now = LocalDate.of(2026, 11, 27)
        assertEquals("Сегодня, 18:30", IdeasOrganizer.formatDate("2026-11-27T09:30:00Z", zone, now))
        assertEquals("Вчера", IdeasOrganizer.formatDate("2026-11-26T09:30:00Z", zone, now))
    }
}

package ai.lifemanager.escalator.ui.theme

/**
 * Full-fledged UI styles selectable in Settings. Each style defines its own visual tokens,
 * navigation placement, card geometry, and task-screen hierarchy.
 */
enum class AppUiStyle(
    val storageKey: String,
    val displayName: String,
    val shortSubtitle: String,
    val uxDescription: String,
    val isDark: Boolean
) {
    OBSIDIAN(
        storageKey = "obsidian",
        displayName = "Обсидиан",
        shortSubtitle = "Классический тёмный",
        uxDescription = "Текущий тёмный интерфейс в стиле Gemini: иконки навигации сверху, свободный главный экран и карточки с тонкой обводкой.",
        isDark = true
    ),
    FOCUS(
        storageKey = "focus",
        displayName = "Фокус",
        shortSubtitle = "OLED-командный центр",
        uxDescription = "Чистый OLED-чёрный под одну руку: нижняя панель навигации, карточка текущей задачи и быстрые команды на главном экране, таймлайн-рейка в задачах.",
        isDark = true
    ),
    PAPER(
        storageKey = "paper",
        displayName = "Бумага",
        shortSubtitle = "Дневной минимализм",
        uxDescription = "Тёплая дневная бумага с высоким контрастом: редакционные заголовки, плавающая нижняя капсула навигации и чекбоксы слева в списке дел.",
        isDark = false
    );

    companion object {
        fun fromStorageKey(raw: String?): AppUiStyle =
            entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: OBSIDIAN
    }
}

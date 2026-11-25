package ai.lifemanager.escalator.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class AssistantThemeTokensTest {
    @Test
    fun storageKeysRoundTripSafelyAndDefaultToObsidian() {
        assertEquals(AppUiStyle.OBSIDIAN, AppUiStyle.fromStorageKey(null))
        assertEquals(AppUiStyle.OBSIDIAN, AppUiStyle.fromStorageKey(""))
        assertEquals(AppUiStyle.OBSIDIAN, AppUiStyle.fromStorageKey("unknown_theme"))
        for (style in AppUiStyle.entries) {
            assertEquals(style, AppUiStyle.fromStorageKey(style.storageKey))
            assertEquals(style, AppUiStyle.fromStorageKey(style.storageKey.uppercase()))
        }

        AppUiStyleStore.resetForTest()
        assertEquals(AppUiStyle.OBSIDIAN, AppUiStyleStore.style.value)
        AppUiStyleStore.resetForTest(AppUiStyle.PAPER)
        assertEquals(AppUiStyle.PAPER, AppUiStyleStore.style.value)
        AppUiStyleStore.resetForTest()
    }

    @Test
    fun allThreeStylesHaveDistinctPalettesGeometryAndModes() {
        val allTokens = AppUiStyle.entries.map { AssistantThemeTokens.forStyle(it) }
        assertEquals(3, AppUiStyle.entries.size)
        assertEquals(3, AppUiStyle.entries.map { it.displayName }.distinct().size)
        assertEquals(3, allTokens.map { it.canvas }.distinct().size)
        assertEquals(3, allTokens.map { it.accentPrimary }.distinct().size)

        val obsidian = AssistantThemeTokens.forStyle(AppUiStyle.OBSIDIAN)
        assertEquals(Color(0xFF07080B), obsidian.canvas)
        assertEquals(20.dp, obsidian.cardCorner)
        assertTrue(obsidian.isDark)
        assertFalse(obsidian.useMonospaceTime)
        assertFalse(obsidian.useEditorialSerifHeaders)

        val focus = AssistantThemeTokens.forStyle(AppUiStyle.FOCUS)
        assertEquals(Color.Black, focus.canvas)
        assertEquals(12.dp, focus.cardCorner)
        assertTrue(focus.isDark)
        assertTrue(focus.useMonospaceTime)
        assertFalse(focus.useEditorialSerifHeaders)

        val paper = AssistantThemeTokens.forStyle(AppUiStyle.PAPER)
        assertFalse(paper.isDark)
        assertTrue(paper.cardElevation > 0.dp)
        assertTrue(paper.useEditorialSerifHeaders)
        assertFalse(paper.useMonospaceTime)
    }

    @Test
    fun textAndInteractivePairsMeetWcagContrastThresholds() {
        for (style in AppUiStyle.entries) {
            val tokens = AssistantThemeTokens.forStyle(style)
            val backgrounds = listOf(tokens.canvas, tokens.surface, tokens.surfaceElevated)
            for (bg in backgrounds) {
                assertMinContrast("${style.name} textPrimary on bg", tokens.textPrimary, bg, 4.5)
                assertMinContrast("${style.name} textSecondary on bg", tokens.textSecondary, bg, 4.5)
                if (style != AppUiStyle.OBSIDIAN) {
                    assertMinContrast("${style.name} textMuted on bg", tokens.textMuted, bg, 4.5)
                }
            }
            assertMinContrast("${style.name} onAccent on accentPrimary", tokens.onAccent, tokens.accentPrimary, 4.5)
            assertMinContrast("${style.name} onSuccess on success", tokens.onSuccess, tokens.success, 4.5)

            if (style != AppUiStyle.OBSIDIAN) {
                assertMinContrast("${style.name} accentPrimary on surface", tokens.accentPrimary, tokens.surface, 4.5)
                assertMinContrast("${style.name} success on surface", tokens.success, tokens.surface, 4.5)
                assertMinContrast("${style.name} danger on surface", tokens.danger, tokens.surface, 4.5)
            }
        }
    }

    private fun assertMinContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$label contrast $ratio < $minRatio", ratio >= minRatio)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val d = c.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }
}

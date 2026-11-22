package ai.lifemanager.escalator.assist

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    private val codeBg = Color(0xFF222222)

    @Test
    fun parsesHeadingsBulletsOrderedListsInlineAndCodeBlocks() {
        val input = """
            ## План
            * **Кадр из видео:** геймплей аркадной гонки по мотивам *Initial D* (`AE86`).
            * **Секция под видео:** *«Knew this song from osu! yax03 is such a hidden gem»*.
            1. ***Первый* шаг** с _акцентом_ и snake_case_name
            ```
            val x = 1 * 2
            ```
            Незакрытая *звёздочка и 2 * 3 останутся как есть.
        """.trimIndent()

        val rendered = MarkdownParser.parse(input, codeBg)
        val text = rendered.text

        assertTrue(text.startsWith("План\n"))
        assertTrue(text.contains("• Кадр из видео: геймплей аркадной гонки по мотивам Initial D (AE86)."))
        assertTrue(text.contains("• Секция под видео: «Knew this song from osu! yax03 is such a hidden gem»."))
        assertTrue(text.contains("1. Первый шаг с акцентом и snake_case_name"))
        assertTrue(text.contains("val x = 1 * 2"))
        assertTrue(text.contains("Незакрытая *звёздочка и 2 * 3 останутся как есть."))
        assertFalse(text.contains("**"))

        val boldRanges = rendered.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        val italicRanges = rendered.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }
        val monoRanges = rendered.spanStyles.filter { it.item.fontFamily == FontFamily.Monospace }

        assertTrue(boldRanges.any { text.substring(it.start, it.end) == "Кадр из видео:" })
        assertTrue(boldRanges.any { text.substring(it.start, it.end) == "План" })
        assertTrue(italicRanges.any { text.substring(it.start, it.end) == "Initial D" })
        assertTrue(
            italicRanges.any {
                text.substring(it.start, it.end) == "«Knew this song from osu! yax03 is such a hidden gem»"
            }
        )
        assertTrue(italicRanges.any { text.substring(it.start, it.end) == "акцентом" })
        assertTrue(italicRanges.none { text.substring(it.start, it.end).contains("case") })
        assertEquals(listOf("AE86", "val x = 1 * 2"), monoRanges.map { text.substring(it.start, it.end) })
    }

    @Test
    fun handlesEscapesAndUnclosedFencesSafely() {
        val raw = "\\*буквально\\* и __жирный__\n```\nunclosed_code"
        val rendered = MarkdownParser.parse(raw, codeBg)
        assertEquals("*буквально* и жирный\nunclosed_code", rendered.text)
        assertTrue(rendered.spanStyles.any { it.item.fontWeight == FontWeight.Bold && rendered.text.substring(it.start, it.end) == "жирный" })
        assertTrue(rendered.spanStyles.any { it.item.fontFamily == FontFamily.Monospace && rendered.text.substring(it.start, it.end) == "unclosed_code" })
    }
}

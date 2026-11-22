package ai.lifemanager.escalator.assist

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em

object MarkdownParser {
    private val headingRegex = Regex("""^\s*(#{1,4})\s+(.+?)\s*$""")
    private val bulletRegex = Regex("""^(\s*)[*+-]\s+(.+)$""")
    private val orderedRegex = Regex("""^(\s*)(\d+\.)\s+(.+)$""")

    fun parse(markdown: String, codeBackground: Color): AnnotatedString {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        return buildAnnotatedString {
            var inCodeBlock = false
            val codeLines = mutableListOf<String>()

            fun flushCodeBlock() {
                if (codeLines.isEmpty()) return
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                    append(codeLines.joinToString("\n"))
                }
                codeLines.clear()
            }

            lines.forEachIndexed { index, rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.startsWith("```")) {
                    if (inCodeBlock) {
                        flushCodeBlock()
                        inCodeBlock = false
                        if (index < lines.lastIndex) append('\n')
                    } else {
                        inCodeBlock = true
                    }
                    return@forEachIndexed
                }

                if (inCodeBlock) {
                    codeLines += rawLine
                    return@forEachIndexed
                }

                val heading = headingRegex.matchEntire(rawLine)
                val bullet = if (heading == null) bulletRegex.matchEntire(rawLine) else null
                val ordered = if (heading == null && bullet == null) orderedRegex.matchEntire(rawLine) else null

                when {
                    heading != null -> {
                        val level = heading.groupValues[1].length
                        val fontSize = when (level) {
                            1 -> 1.18.em
                            2 -> 1.12.em
                            else -> 1.06.em
                        }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = fontSize)) {
                            appendInline(heading.groupValues[2], codeBackground)
                        }
                    }
                    bullet != null -> {
                        val indent = "  ".repeat((bullet.groupValues[1].length / 2).coerceIn(0, 3))
                        append(indent)
                        append("• ")
                        appendInline(bullet.groupValues[2], codeBackground)
                    }
                    ordered != null -> {
                        val indent = "  ".repeat((ordered.groupValues[1].length / 2).coerceIn(0, 3))
                        append(indent)
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(ordered.groupValues[2])
                            append(' ')
                        }
                        appendInline(ordered.groupValues[3], codeBackground)
                    }
                    else -> appendInline(rawLine, codeBackground)
                }

                if (index < lines.lastIndex) {
                    append('\n')
                }
            }

            if (inCodeBlock) {
                flushCodeBlock()
            }
        }
    }

    private fun AnnotatedString.Builder.appendInline(text: String, codeBackground: Color) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length && text[i + 1] in "\\*_`~[]()") {
                append(text[i + 1])
                i += 2
                continue
            }
            if (ch == '`') {
                val close = text.indexOf('`', startIndex = i + 1)
                if (close > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                        append(text.substring(i + 1, close))
                    }
                    i = close + 1
                    continue
                }
            }
            if ((text.startsWith("***", i) || (text.startsWith("___", i) && hasLeftBoundary(text, i)))) {
                val marker = text.substring(i, i + 3)
                val close = findClosingMarker(text, i + 3, marker, wordBoundary = marker == "___")
                if (close != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                        appendInline(text.substring(i + 3, close), codeBackground)
                    }
                    i = close + 3
                    continue
                }
            }
            if (text.startsWith("**", i) || (text.startsWith("__", i) && hasLeftBoundary(text, i))) {
                val marker = text.substring(i, i + 2)
                val close = findClosingMarker(text, i + 2, marker, wordBoundary = marker == "__")
                if (close != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        appendInline(text.substring(i + 2, close), codeBackground)
                    }
                    i = close + 2
                    continue
                }
            }
            if (ch == '*' || (ch == '_' && hasLeftBoundary(text, i))) {
                val marker = ch.toString()
                val close = findClosingMarker(text, i + 1, marker, wordBoundary = ch == '_')
                if (close != -1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        appendInline(text.substring(i + 1, close), codeBackground)
                    }
                    i = close + 1
                    continue
                }
            }
            append(ch)
            i += 1
        }
    }

    private fun findClosingMarker(
        text: String,
        contentStart: Int,
        marker: String,
        wordBoundary: Boolean
    ): Int {
        if (contentStart >= text.length || text[contentStart].isWhitespace()) return -1
        var idx = contentStart
        while (idx <= text.length - marker.length) {
            val ch = text[idx]
            if (ch == '\\' && idx + 1 < text.length) {
                idx += 2
                continue
            }
            if (ch == '`' && marker != "`") {
                val codeEnd = text.indexOf('`', startIndex = idx + 1)
                if (codeEnd > idx + 1) {
                    idx = codeEnd + 1
                    continue
                }
            }
            if (idx > contentStart && text.startsWith(marker, idx)) {
                val beforeClose = text[idx - 1]
                val afterIdx = idx + marker.length
                val boundaryOk = !wordBoundary || afterIdx >= text.length || !text[afterIdx].isLetterOrDigit()
                val distinctStarRun = marker != "*" || (
                    text.getOrNull(idx + 1) != '*' &&
                        (idx == contentStart || text[idx - 1] != '*')
                    )
                if (!beforeClose.isWhitespace() && boundaryOk && distinctStarRun) {
                    return idx
                }
            }
            idx += 1
        }
        return -1
    }

    private fun hasLeftBoundary(text: String, index: Int): Boolean =
        index == 0 || !text[index - 1].isLetterOrDigit()
}

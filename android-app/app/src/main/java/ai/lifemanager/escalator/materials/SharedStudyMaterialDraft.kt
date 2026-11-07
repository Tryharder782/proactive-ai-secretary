package ai.lifemanager.escalator.materials

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

data class SharedStudyMaterialDraft(
    val subjectTag: String,
    val title: String,
    val content: String
) {
    companion object {
        const val MAX_CHARS = 200_000

        fun fromIntent(context: Context, intent: Intent?): SharedStudyMaterialDraft? {
            if (intent == null || intent.action != Intent.ACTION_SEND) return null
            val rawText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: readStreamText(context, extractStreamUri(intent))
                ?: return null
            val content = normalizeContent(rawText)
            if (content.isEmpty()) return null

            val rawSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.let(::normalizeHeader).orEmpty()
            val rawTitle = intent.getStringExtra(Intent.EXTRA_TITLE)?.let(::normalizeHeader).orEmpty()
            val firstLine = content.lineSequence().map(::normalizeHeader).firstOrNull { it.isNotEmpty() }.orEmpty()

            val subjectTag = when {
                rawSubject.isNotEmpty() -> rawSubject.take(100)
                firstLine.isNotEmpty() -> firstLine.take(100)
                else -> "Учебный материал"
            }
            val title = when {
                rawTitle.isNotEmpty() -> rawTitle.take(255)
                rawSubject.isNotEmpty() -> rawSubject.take(255)
                firstLine.isNotEmpty() -> firstLine.take(255)
                else -> "Конспект"
            }
            return SharedStudyMaterialDraft(
                subjectTag = subjectTag,
                title = title,
                content = content.take(MAX_CHARS)
            )
        }

        fun normalizeHeader(value: String): String =
            value.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

        fun normalizeContent(value: String): String =
            value.replace("\r\n", "\n")
                .replace("\r", "\n")
                .lines()
                .joinToString("\n") { it.trimEnd() }
                .trim()

        private fun extractStreamUri(intent: Intent): Uri? =
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }

        private fun readStreamText(context: Context, uri: Uri?): String? {
            if (uri == null) return null
            return try {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buffer = CharArray(8192)
                    val builder = StringBuilder()
                    while (builder.length < MAX_CHARS) {
                        val read = reader.read(buffer, 0, minOf(buffer.size, MAX_CHARS - builder.length))
                        if (read <= 0) break
                        builder.append(buffer, 0, read)
                    }
                    builder.toString()
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}

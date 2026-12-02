package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.roundToInt

object AttachmentEncoder {
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")
    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "log",
        "yaml", "yml", "xml", "html", "htm", "py", "kt", "java",
        "js", "ts", "sql", "ini", "conf", "sh"
    )
    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    data class BatchResult(
        val added: List<ComposerAttachment>,
        val firstError: String?
    )

    fun encodeBatch(
        context: Context,
        uris: List<Uri>,
        existing: List<ComposerAttachment>,
        sourceTag: String
    ): BatchResult {
        if (uris.isEmpty()) return BatchResult(emptyList(), null)
        val working = existing.toMutableList()
        val added = mutableListOf<ComposerAttachment>()
        var firstError: String? = null
        for (uri in uris) {
            if (working.size >= ComposerAttachment.MAX_ATTACHMENTS) {
                if (firstError == null) {
                    firstError = "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
                }
                break
            }
            when (val res = encodeUri(context, uri, sourceTag)) {
                is AttachmentEncodeResult.Failed -> {
                    if (firstError == null) firstError = res.message
                }
                is AttachmentEncodeResult.Ready -> {
                    val limitError = checkCanAdd(working, res.attachment.byteCount)
                    if (limitError != null) {
                        res.attachment.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                        if (firstError == null) firstError = limitError
                    } else {
                        working.add(res.attachment)
                        added.add(res.attachment)
                    }
                }
            }
        }
        return BatchResult(added = added, firstError = firstError)
    }

    fun encodeUri(context: Context, uri: Uri, sourceTag: String): AttachmentEncodeResult {
        val (displayName, declaredSize) = queryDisplayMeta(context, uri)
        val rawMime = context.contentResolver.getType(uri)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val ext = displayName.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)

        return when {
            rawMime.startsWith("image/") || ext in IMAGE_EXTENSIONS ->
                encodeImageUri(context, uri, displayName, sourceTag)
            rawMime == "application/pdf" || ext == "pdf" ->
                encodePdfUri(context, uri, displayName, declaredSize, sourceTag)
            rawMime == DOCX_MIME || ext == "docx" ->
                encodeDocxUri(context, uri, displayName, declaredSize, sourceTag)
            rawMime.startsWith("text/") ||
                rawMime == "application/json" ||
                rawMime == "application/xml" ||
                rawMime == "application/x-yaml" ||
                ext in TEXT_EXTENSIONS ->
                encodeTextUri(context, uri, displayName, rawMime, declaredSize, sourceTag)
            else -> {
                ClientDiagnosticsReporter.report(
                    source = sourceTag,
                    code = "attachment_unsupported_type",
                    message = "Unsupported attachment MIME/extension",
                    level = "info"
                )
                AttachmentEncodeResult.Failed(
                    code = "attachment_unsupported_type",
                    message = "Формат файла не поддерживается. Можно прикрепить фото, PDF, DOCX или текст (TXT, MD, CSV, JSON)."
                )
            }
        }
    }

    private fun encodeImageUri(
        context: Context,
        uri: Uri,
        displayName: String,
        sourceTag: String
    ): AttachmentEncodeResult {
        return when (val res = ImageEncoder.decodeUriAndEncode(context, uri, sourceTag)) {
            is ImageAttachmentResult.Failed -> AttachmentEncodeResult.Failed(res.code, res.message)
            is ImageAttachmentResult.Ready -> {
                val thumb = downscalePreview(res.preview, ComposerAttachment.THUMBNAIL_MAX_PX)
                val safeName = ensureExtension(displayName, res.payload.mimeType)
                AttachmentEncodeResult.Ready(
                    ComposerAttachment(
                        id = UUID.randomUUID().toString(),
                        displayName = safeName,
                        mimeType = res.payload.mimeType,
                        base64 = res.payload.base64,
                        byteCount = res.payload.byteCount,
                        source = ComposerAttachment.Source.PHOTO,
                        previewBitmap = thumb,
                        width = res.payload.width,
                        height = res.payload.height
                    )
                )
            }
        }
    }

    private fun encodePdfUri(
        context: Context,
        uri: Uri,
        displayName: String,
        declaredSize: Long?,
        sourceTag: String
    ): AttachmentEncodeResult {
        if (declaredSize != null && declaredSize > ComposerAttachment.MAX_PDF_BYTES) {
            return AttachmentEncodeResult.Failed("pdf_too_large", "PDF превышает лимит 4 МБ.")
        }
        val raw = readBounded(context, uri, ComposerAttachment.MAX_PDF_BYTES, sourceTag, "pdf")
            ?: return AttachmentEncodeResult.Failed("pdf_too_large", "PDF превышает лимит 4 МБ.")
        if (raw.isEmpty()) {
            return AttachmentEncodeResult.Failed("attachment_read_failed", "Не удалось прочитать PDF-файл.")
        }
        validatePdfBytes(raw)?.let { err ->
            ClientDiagnosticsReporter.report(sourceTag, "attachment_invalid_pdf", err, level = "warning")
            return AttachmentEncodeResult.Failed("attachment_invalid_pdf", err)
        }
        val b64 = Base64.getEncoder().encodeToString(raw)
        val safeName = if (displayName.lowercase(Locale.ROOT).endsWith(".pdf")) displayName else "$displayName.pdf"
        ClientDiagnosticsReporter.report(
            source = sourceTag,
            code = "attachment_encoded",
            message = "PDF attachment encoded (${raw.size} bytes)",
            level = "info"
        )
        return AttachmentEncodeResult.Ready(
            ComposerAttachment(
                id = UUID.randomUUID().toString(),
                displayName = safeName,
                mimeType = "application/pdf",
                base64 = b64,
                byteCount = raw.size,
                source = ComposerAttachment.Source.DOCUMENT
            )
        )
    }

    private fun encodeDocxUri(
        context: Context,
        uri: Uri,
        displayName: String,
        declaredSize: Long?,
        sourceTag: String
    ): AttachmentEncodeResult {
        if (declaredSize != null && declaredSize > ComposerAttachment.MAX_DOCX_SOURCE_BYTES) {
            return AttachmentEncodeResult.Failed("docx_too_large", "DOCX-файл превышает лимит 3 МБ.")
        }
        val raw = readBounded(context, uri, ComposerAttachment.MAX_DOCX_SOURCE_BYTES, sourceTag, "docx")
            ?: return AttachmentEncodeResult.Failed("docx_too_large", "DOCX-файл превышает лимит 3 МБ.")
        if (raw.isEmpty()) {
            return AttachmentEncodeResult.Failed("attachment_read_failed", "Не удалось прочитать DOCX-файл.")
        }
        val extracted = extractDocxText(raw)
        if (extracted.isNullOrBlank()) {
            ClientDiagnosticsReporter.report(sourceTag, "attachment_invalid_docx", "Empty or invalid DOCX", level = "warning")
            return AttachmentEncodeResult.Failed("attachment_invalid_docx", "Не удалось извлечь текст из DOCX-документа.")
        }
        val utf8Bytes = truncateUtf8(extracted, ComposerAttachment.MAX_TEXT_BYTES)
        val b64 = Base64.getEncoder().encodeToString(utf8Bytes)
        ClientDiagnosticsReporter.report(
            source = sourceTag,
            code = "attachment_encoded",
            message = "DOCX text extracted (${utf8Bytes.size} bytes)",
            level = "info"
        )
        return AttachmentEncodeResult.Ready(
            ComposerAttachment(
                id = UUID.randomUUID().toString(),
                displayName = displayName,
                mimeType = "text/plain",
                base64 = b64,
                byteCount = utf8Bytes.size,
                source = ComposerAttachment.Source.DOCUMENT
            )
        )
    }

    private fun encodeTextUri(
        context: Context,
        uri: Uri,
        displayName: String,
        rawMime: String,
        declaredSize: Long?,
        sourceTag: String
    ): AttachmentEncodeResult {
        if (declaredSize != null && declaredSize > ComposerAttachment.MAX_TEXT_BYTES) {
            return AttachmentEncodeResult.Failed("text_too_large", "Текстовый файл превышает лимит 500 КБ.")
        }
        val raw = readBounded(context, uri, ComposerAttachment.MAX_TEXT_BYTES, sourceTag, "text")
            ?: return AttachmentEncodeResult.Failed("text_too_large", "Текстовый файл превышает лимит 500 КБ.")
        if (raw.isEmpty()) {
            return AttachmentEncodeResult.Failed("attachment_empty", "Выбранный файл пуст.")
        }
        val normalized = validateAndNormalizeTextBytes(raw, rawMime, displayName)
            ?: return AttachmentEncodeResult.Failed("attachment_invalid_text", "Файл не является корректным текстом UTF-8.")
        val (cleanBytes, canonicalMime) = normalized
        val b64 = Base64.getEncoder().encodeToString(cleanBytes)
        ClientDiagnosticsReporter.report(
            source = sourceTag,
            code = "attachment_encoded",
            message = "Text attachment encoded (${cleanBytes.size} bytes, $canonicalMime)",
            level = "info"
        )
        return AttachmentEncodeResult.Ready(
            ComposerAttachment(
                id = UUID.randomUUID().toString(),
                displayName = displayName,
                mimeType = canonicalMime,
                base64 = b64,
                byteCount = cleanBytes.size,
                source = ComposerAttachment.Source.DOCUMENT
            )
        )
    }

    internal fun validatePdfBytes(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return "Выбранный PDF-файл пуст."
        if (bytes.size > ComposerAttachment.MAX_PDF_BYTES) return "PDF превышает лимит 4 МБ."
        val headerOk = bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()
        return if (headerOk) null else "Файл не является корректным PDF-документом."
    }

    internal fun validateAndNormalizeTextBytes(
        bytes: ByteArray,
        declaredMime: String?,
        displayName: String
    ): Pair<ByteArray, String>? {
        if (bytes.isEmpty() || bytes.size > ComposerAttachment.MAX_TEXT_BYTES) return null
        if (bytes.any { it == 0.toByte() }) return null
        val decoded = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull() ?: return null
        val stripped = decoded.removePrefix("\uFEFF")
        val cleanBytes = stripped.toByteArray(Charsets.UTF_8)
        if (cleanBytes.isEmpty()) return null
        val ext = displayName.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
        val mimeLower = declaredMime.orEmpty().trim().lowercase(Locale.ROOT)
        val canonicalMime = when {
            mimeLower == "text/markdown" || ext == "md" || ext == "markdown" -> "text/markdown"
            mimeLower == "text/csv" || ext == "csv" -> "text/csv"
            mimeLower == "application/json" || ext == "json" -> "application/json"
            else -> "text/plain"
        }
        return cleanBytes to canonicalMime
    }

    internal fun extractDocxText(zipBytes: ByteArray): String? {
        if (zipBytes.isEmpty() || zipBytes.size > ComposerAttachment.MAX_DOCX_SOURCE_BYTES) return null
        var documentXml: ByteArray? = null
        val parsed = runCatching {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == "word/document.xml") {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8 * 1024)
                        var total = 0
                        while (true) {
                            val read = zis.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > ComposerAttachment.MAX_DOCX_XML_BYTES) return null
                            out.write(buf, 0, read)
                        }
                        documentXml = out.toByteArray()
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        }
        if (parsed.isFailure) return null
        val xmlBytes = documentXml ?: return null
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
            val sb = StringBuilder()
            appendDocxNodeText(doc.documentElement, sb)
            sb.toString().trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun appendDocxNodeText(node: Node?, out: StringBuilder) {
        if (node == null) return
        val name = node.nodeName
        when (name) {
            "w:t" -> {
                val content = node.textContent
                if (!content.isNullOrEmpty()) out.append(content)
                return
            }
            "w:tab" -> {
                out.append('\t')
                return
            }
            "w:br", "w:cr" -> {
                out.append('\n')
                return
            }
        }
        val beforeLen = out.length
        val children = node.childNodes
        for (i in 0 until children.length) {
            appendDocxNodeText(children.item(i), out)
        }
        if ((name == "w:p" || name == "w:tr") && out.length > beforeLen && out.lastOrNull() != '\n') {
            out.append('\n')
        }
    }

    internal fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val full = text.toByteArray(Charsets.UTF_8)
        if (full.size <= maxBytes) return full
        var endIndex = text.length
        while (endIndex > 0) {
            if (Character.isLowSurrogate(text[endIndex - 1]) && endIndex >= 2) {
                endIndex -= 1
            }
            val candidate = text.substring(0, endIndex).toByteArray(Charsets.UTF_8)
            if (candidate.size <= maxBytes) return candidate
            val step = max(1, (candidate.size - maxBytes) / 3)
            endIndex = max(0, endIndex - step)
        }
        return ByteArray(0)
    }

    fun checkCanAdd(existing: List<ComposerAttachment>, candidateBytes: Int): String? {
        if (existing.size >= ComposerAttachment.MAX_ATTACHMENTS) {
            return "Максимум ${ComposerAttachment.MAX_ATTACHMENTS} вложения в одном запросе."
        }
        val currentTotal = existing.sumOf { it.byteCount }
        if (currentTotal.toLong() + candidateBytes.toLong() > ComposerAttachment.MAX_TOTAL_BYTES) {
            return "Суммарный размер вложений превышает 6 МБ."
        }
        return null
    }

    fun formatFileSizeRu(bytes: Int): String {
        val safe = bytes.coerceAtLeast(0)
        return when {
            safe < 1024 -> "$safe Б"
            safe < 1024 * 1024 -> "${(safe + 512) / 1024} КБ"
            else -> String.format(Locale.US, "%.1f МБ", safe / (1024.0 * 1024.0))
        }
    }

    fun sanitizeDisplayName(raw: String?): String {
        val cleaned = raw.orEmpty()
            .replace(Regex("[\\r\\n\\t/\\\\\\u0000-\\u001F]+"), " ")
            .trim()
            .take(120)
        return cleaned.ifBlank { "Вложение" }
    }

    fun defaultPromptForAttachments(attachments: List<ComposerAttachment>): String {
        if (attachments.isEmpty()) return ""
        return when {
            attachments.size == 1 && attachments[0].source == ComposerAttachment.Source.SCREENSHOT -> "Вопрос по экрану"
            attachments.size == 1 && attachments[0].isImage() -> "Вопрос по изображению"
            attachments.size == 1 -> "Файл: ${attachments[0].displayName}"
            else -> "Вложения (${attachments.size})"
        }
    }

    private fun queryDisplayMeta(context: Context, uri: Uri): Pair<String, Long?> {
        var name: String? = null
        var size: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        val cleanName = sanitizeDisplayName(name ?: uri.lastPathSegment?.substringAfterLast('/'))
        return cleanName to size
    }

    private fun readBounded(
        context: Context,
        uri: Uri,
        maxBytes: Int,
        sourceTag: String,
        kindTag: String
    ): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: ByteArray(0)
        } catch (_: SecurityException) {
            ClientDiagnosticsReporter.report(sourceTag, "${kindTag}_permission_denied", "No permission for attachment URI", level = "warning")
            ByteArray(0)
        } catch (_: Exception) {
            ClientDiagnosticsReporter.report(sourceTag, "${kindTag}_read_failed", "Failed reading attachment URI", level = "warning")
            ByteArray(0)
        }
    }

    private fun downscalePreview(preview: Bitmap, maxDimPx: Int): Bitmap {
        val longest = max(preview.width, preview.height)
        if (longest <= maxDimPx) return preview
        val scale = maxDimPx.toDouble() / longest.toDouble()
        val targetW = max(1, (preview.width * scale).roundToInt())
        val targetH = max(1, (preview.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(preview, targetW, targetH, true)
        if (scaled !== preview && !preview.isRecycled) {
            preview.recycle()
        }
        return scaled
    }

    private fun ensureExtension(displayName: String, mimeType: String): String {
        if (displayName.contains('.')) return displayName
        val ext = when (mimeType) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        return "$displayName.$ext"
    }
}

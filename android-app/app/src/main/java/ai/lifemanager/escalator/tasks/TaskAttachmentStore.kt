package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.BackendJson
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Local per-task file/media attachment store backed by private app storage (`filesDir/task_attachments`).
 */
class TaskAttachmentStore(
    private val rootDir: File,
    private val maxAttachmentBytes: Long = MAX_ATTACHMENT_BYTES
) {
    private val lock = Any()

    fun listForTask(taskId: String): List<TaskAttachmentItem> = synchronized(lock) {
        val all = readIndexLocked()
        val matching = all.filter { it.taskId == taskId }
        val existing = ArrayList<TaskAttachmentItem>(matching.size)
        var pruned = false
        for (item in matching) {
            if (resolveFileLocked(item) != null) {
                existing.add(item)
            } else {
                pruned = true
            }
        }
        if (pruned) {
            val keepIds = existing.map { it.id }.toHashSet()
            writeIndexLocked(all.filterNot { it.taskId == taskId && it.id !in keepIds })
        }
        existing
    }

    fun resolveFile(item: TaskAttachmentItem): File? = synchronized(lock) {
        resolveFileLocked(item)
    }

    fun saveStream(
        taskId: String,
        displayName: String,
        mimeType: String,
        input: InputStream
    ): Result<TaskAttachmentItem> = synchronized(lock) {
        val cleanTaskId = taskId.trim()
        if (cleanTaskId.isEmpty()) {
            return@synchronized Result.failure(IllegalArgumentException("Пустой идентификатор задачи."))
        }
        val currentAll = readIndexLocked()
        val taskItems = currentAll.filter { it.taskId == cleanTaskId && resolveFileLocked(it) != null }
        if (taskItems.size >= MAX_ATTACHMENTS_PER_TASK) {
            return@synchronized Result.failure(
                IllegalStateException("Максимум $MAX_ATTACHMENTS_PER_TASK вложений для одной задачи.")
            )
        }

        val cleanName = sanitizeDisplayName(displayName)
        val cleanMime = mimeType.trim().ifBlank { guessMimeType(cleanName) }
        val kind = classifyKind(cleanMime, cleanName)
        val id = UUID.randomUUID().toString()
        val ext = extractExtension(cleanName, cleanMime)
        val folderName = safeTaskDirName(cleanTaskId)
        val fileName = if (ext.isNotEmpty()) "$id.$ext" else id
        val relPath = "$folderName/$fileName"
        val targetFile = File(rootDir, relPath)
        targetFile.parentFile?.mkdirs()

        var totalBytes = 0L
        val buffer = ByteArray(16 * 1024)
        val writeResult = runCatching {
            FileOutputStream(targetFile).use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    totalBytes += read
                    if (totalBytes > maxAttachmentBytes) {
                        throw IllegalArgumentException(
                            "Файл превышает лимит ${formatFileSizeRu(maxAttachmentBytes)}."
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
        }
        if (writeResult.isFailure) {
            targetFile.delete()
            return@synchronized Result.failure(
                writeResult.exceptionOrNull() ?: IllegalStateException("Не удалось сохранить вложение.")
            )
        }
        if (totalBytes <= 0L) {
            targetFile.delete()
            return@synchronized Result.failure(IllegalArgumentException("Выбранный файл пустой."))
        }

        val item = TaskAttachmentItem(
            id = id,
            taskId = cleanTaskId,
            displayName = cleanName,
            mimeType = cleanMime,
            kind = kind,
            relativePath = relPath,
            sizeBytes = totalBytes,
            createdAtMs = System.currentTimeMillis()
        )
        writeIndexLocked(currentAll + item)
        Result.success(item)
    }

    fun deleteAttachment(taskId: String, attachmentId: String): Boolean = synchronized(lock) {
        val currentAll = readIndexLocked()
        val target = currentAll.firstOrNull { it.taskId == taskId && it.id == attachmentId } ?: return@synchronized false
        resolveFileLocked(target)?.delete()
        val remaining = currentAll.filterNot { it.taskId == taskId && it.id == attachmentId }
        writeIndexLocked(remaining)
        true
    }

    suspend fun importFromUri(
        context: Context,
        taskId: String,
        uri: Uri
    ): Result<TaskAttachmentItem> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    val declaredSize = cursor.getLong(sizeIdx)
                    if (declaredSize > maxAttachmentBytes) {
                        return@withContext Result.failure(
                            IllegalArgumentException("Файл превышает лимит ${formatFileSizeRu(maxAttachmentBytes)}.")
                        )
                    }
                }
                if (nameIdx >= 0) cursor.getString(nameIdx) else null
            }
        }.getOrNull().orEmpty().ifBlank {
            uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
        }

        val mimeType = resolver.getType(uri).orEmpty().ifBlank { guessMimeType(displayName) }
        val stream = runCatching { resolver.openInputStream(uri) }.getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Не удалось прочитать выбранный файл."))
        stream.use { input ->
            saveStream(taskId = taskId, displayName = displayName, mimeType = mimeType, input = input)
        }
    }

    private fun resolveFileLocked(item: TaskAttachmentItem): File? {
        rootDir.mkdirs()
        val rootCanonical = runCatching { rootDir.canonicalPath }.getOrNull() ?: return null
        val candidate = File(rootDir, item.relativePath)
        val candCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        val insideRoot = candCanonical.startsWith(rootCanonical + File.separator)
        return if (insideRoot && candidate.isFile) candidate else null
    }

    private fun readIndexLocked(): List<TaskAttachmentItem> {
        val indexFile = File(rootDir, INDEX_FILE_NAME)
        if (!indexFile.isFile) return emptyList()
        val raw = runCatching { indexFile.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        return runCatching { BackendJson.format.decodeFromString<List<TaskAttachmentItem>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun writeIndexLocked(items: List<TaskAttachmentItem>) {
        rootDir.mkdirs()
        val indexFile = File(rootDir, INDEX_FILE_NAME)
        val tmpFile = File(rootDir, "$INDEX_FILE_NAME.tmp")
        val encoded = BackendJson.format.encodeToString(items)
        tmpFile.writeText(encoded, Charsets.UTF_8)
        if (!tmpFile.renameTo(indexFile)) {
            indexFile.writeText(encoded, Charsets.UTF_8)
            tmpFile.delete()
        }
    }

    companion object {
        const val MAX_ATTACHMENT_BYTES: Long = 50L * 1024L * 1024L
        const val MAX_ATTACHMENTS_PER_TASK: Int = 12
        private const val INDEX_FILE_NAME = "index.json"

        @Volatile
        private var sharedInstance: TaskAttachmentStore? = null

        fun forContext(context: Context): TaskAttachmentStore {
            sharedInstance?.let { return it }
            return synchronized(this) {
                sharedInstance ?: TaskAttachmentStore(
                    File(context.applicationContext.filesDir, "task_attachments")
                ).also { sharedInstance = it }
            }
        }

        fun classifyKind(mimeType: String?, fileName: String?): TaskAttachmentKind {
            val mime = mimeType.orEmpty().trim().lowercase(Locale.ROOT)
            val ext = fileName.orEmpty().substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
            return when {
                mime.startsWith("image/") || ext in IMAGE_EXTENSIONS -> TaskAttachmentKind.IMAGE
                mime.startsWith("video/") || ext in VIDEO_EXTENSIONS -> TaskAttachmentKind.VIDEO
                mime.startsWith("audio/") || ext in AUDIO_EXTENSIONS -> TaskAttachmentKind.AUDIO
                mime == "application/pdf" ||
                    mime.startsWith("text/") ||
                    mime.contains("word") ||
                    mime.contains("sheet") ||
                    mime.contains("excel") ||
                    mime.contains("presentation") ||
                    mime.contains("powerpoint") ||
                    ext in DOCUMENT_EXTENSIONS -> TaskAttachmentKind.DOCUMENT
                else -> TaskAttachmentKind.OTHER
            }
        }

        fun formatFileSizeRu(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            return when {
                safe < 1024L -> "$safe Б"
                safe < 1024L * 1024L -> "${(safe + 512L) / 1024L} КБ"
                else -> String.format(Locale.US, "%.1f МБ", safe / (1024.0 * 1024.0))
            }
        }

        fun extensionLabel(displayName: String, mimeType: String): String {
            val ext = extractExtension(displayName, mimeType).uppercase(Locale.ROOT)
            return ext.ifEmpty { "ФАЙЛ" }
        }

        fun safeTaskDirName(taskId: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(taskId.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { b -> "%02x".format(b) }
        }

        private fun sanitizeDisplayName(name: String): String {
            val cleaned = name.trim().replace(Regex("[\\r\\n/\\\\]+"), "_")
            return cleaned.take(120).ifBlank { "Вложение" }
        }

        private fun extractExtension(displayName: String, mimeType: String): String {
            val fromName = displayName.substringAfterLast('.', "")
                .trim()
                .lowercase(Locale.ROOT)
                .filter { it.isLetterOrDigit() }
                .take(8)
            if (fromName.isNotEmpty() && displayName.contains('.')) return fromName
            val cleanMime = mimeType.trim().lowercase(Locale.ROOT)
            if (cleanMime.isEmpty()) return ""
            val fromMap = runCatching {
                MimeTypeMap.getSingleton()?.getExtensionFromMimeType(cleanMime)
            }.getOrNull().orEmpty()
                .lowercase(Locale.ROOT)
                .filter { it.isLetterOrDigit() }
                .take(8)
            if (fromMap.isNotEmpty()) return fromMap
            return MIME_TO_EXT[cleanMime].orEmpty()
        }

        private fun guessMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
            if (ext.isNotEmpty()) {
                runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext) }
                    .getOrNull()
                    ?.let { return it }
            }
            return when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "heic" -> "image/heic"
                "mp4" -> "video/mp4"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "pdf" -> "application/pdf"
                "txt" -> "text/plain"
                else -> "application/octet-stream"
            }
        }

        private val MIME_TO_EXT = mapOf(
            "image/jpeg" to "jpg",
            "image/png" to "png",
            "image/webp" to "webp",
            "image/heic" to "heic",
            "video/mp4" to "mp4",
            "audio/mpeg" to "mp3",
            "audio/mp4" to "m4a",
            "application/pdf" to "pdf",
            "text/plain" to "txt"
        )

        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v")
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "wav", "ogg", "opus", "aac", "flac")
        private val DOCUMENT_EXTENSIONS = setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf", "odt", "ods"
        )
    }
}

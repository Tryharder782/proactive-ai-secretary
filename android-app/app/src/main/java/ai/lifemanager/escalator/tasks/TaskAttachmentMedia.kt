package ai.lifemanager.escalator.tasks

import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Decodes local image/video thumbnails and opens non-image attachments safely via FileProvider.
 */
object TaskAttachmentMedia {
    data class MediaPreview(
        val bitmap: ImageBitmap,
        val durationLabel: String? = null
    )

    suspend fun loadPreview(
        file: File,
        kind: TaskAttachmentKind,
        maxDimensionPx: Int = 640
    ): MediaPreview? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        when (kind) {
            TaskAttachmentKind.IMAGE -> decodeImagePreview(file, maxDimensionPx)
            TaskAttachmentKind.VIDEO -> decodeVideoPreview(file, maxDimensionPx)
            else -> null
        }
    }

    fun openExternally(context: Context, file: File, mimeType: String): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType.trim().ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(Intent.createChooser(viewIntent, "Открыть вложение"))
            true
        }.getOrDefault(false)
    }

    internal fun formatDurationMs(durationMs: Long?): String? {
        if (durationMs == null || durationMs <= 0L) return null
        val totalSec = durationMs / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    private fun decodeImagePreview(file: File, maxDimensionPx: Int): MediaPreview? =
        runCatching {
            val source = ImageDecoder.createSource(file)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > maxDimensionPx && maxDimensionPx > 0) {
                    val sampleSize = max(1, longest / maxDimensionPx)
                    decoder.setTargetSampleSize(sampleSize)
                }
            }
            MediaPreview(bitmap = bitmap.asImageBitmap(), durationLabel = null)
        }.getOrNull()

    private fun decodeVideoPreview(file: File, maxDimensionPx: Int): MediaPreview? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val frame = retriever.getScaledFrameAtTime(
                -1L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                maxDimensionPx,
                maxDimensionPx
            ) ?: retriever.getFrameAtTime(-1L)
            frame?.let {
                MediaPreview(
                    bitmap = it.asImageBitmap(),
                    durationLabel = formatDurationMs(durationMs)
                )
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}

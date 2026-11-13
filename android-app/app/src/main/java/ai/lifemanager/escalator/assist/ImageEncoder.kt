package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.ClientDiagnosticsReporter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageEncoder {
    internal fun scaledDimensions(width: Int, height: Int, maxDimensionPx: Int = AttachedImagePayload.MAX_DIMENSION_PX): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Image dimensions must be positive" }
        require(maxDimensionPx > 0) { "maxDimensionPx must be positive" }
        val longest = max(width, height)
        if (longest <= maxDimensionPx) return width to height
        val scale = maxDimensionPx.toDouble() / longest.toDouble()
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    internal fun computeSampleSize(width: Int, height: Int, maxDimensionPx: Int = AttachedImagePayload.MAX_DIMENSION_PX): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= maxDimensionPx || height / (sample * 2) >= maxDimensionPx) {
            sample *= 2
        }
        return sample
    }

    internal fun validateEncodedBytes(bytes: ByteArray, mimeType: String, maxBytes: Int = AttachedImagePayload.MAX_BYTES): Boolean =
        bytes.isNotEmpty() && bytes.size <= maxBytes && mimeType in setOf("image/png", "image/jpeg", "image/webp")

    fun encodeBitmap(bitmap: Bitmap, sourceTag: String): ImageAttachmentResult {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            ClientDiagnosticsReporter.report(sourceTag, "image_invalid_bitmap", "Пустой или повреждённый снимок", level = "warning")
            return ImageAttachmentResult.Failed("image_invalid_bitmap", "Не удалось обработать изображение.")
        }
        val (targetW, targetH) = scaledDimensions(bitmap.width, bitmap.height)
        val scaled = if (targetW == bitmap.width && targetH == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        }
        val (encoded, mime) = compressToBudget(scaled) ?: run {
            if (scaled !== bitmap) scaled.recycle()
            ClientDiagnosticsReporter.report(
                sourceTag,
                "image_too_large",
                "Image exceeds 1.5MB budget after compression",
                details = buildJsonObject {
                    put("width", targetW)
                    put("height", targetH)
                }.toString(),
                level = "warning"
            )
            return ImageAttachmentResult.Failed(
                "image_too_large",
                "Изображение слишком большое даже после сжатия (лимит 1.5 МБ)."
            )
        }
        val previewCopy = scaled.copy(Bitmap.Config.ARGB_8888, false) ?: scaled
        if (scaled !== bitmap && scaled !== previewCopy) scaled.recycle()
        val b64 = Base64.encodeToString(encoded, Base64.NO_WRAP)
        ClientDiagnosticsReporter.report(
            source = sourceTag,
            code = "image_encoded",
            message = "Image prepared for multimodal request",
            details = buildJsonObject {
                put("width", targetW)
                put("height", targetH)
                put("byte_count", encoded.size)
                put("mime_type", mime)
            }.toString(),
            level = "info"
        )
        return ImageAttachmentResult.Ready(
            payload = AttachedImagePayload(
                base64 = b64,
                mimeType = mime,
                width = targetW,
                height = targetH,
                byteCount = encoded.size
            ),
            preview = previewCopy
        )
    }

    fun decodeUriAndEncode(context: Context, uri: Uri, sourceTag: String): ImageAttachmentResult {
        val raw = try {
            readBoundedBytes(context, uri)
        } catch (_: SecurityException) {
            ClientDiagnosticsReporter.report(sourceTag, "image_permission_denied", "No permission to read image URI", level = "warning")
            return ImageAttachmentResult.Failed("image_permission_denied", "Нет доступа к выбранному файлу.")
        } catch (_: Exception) {
            ClientDiagnosticsReporter.report(sourceTag, "image_read_failed", "Failed reading image URI", level = "warning")
            return ImageAttachmentResult.Failed("image_read_failed", "Не удалось прочитать выбранное изображение.")
        }
        if (raw == null) {
            ClientDiagnosticsReporter.report(sourceTag, "image_source_too_large", "Selected file exceeds raw read limit", level = "warning")
            return ImageAttachmentResult.Failed("image_source_too_large", "Файл слишком большой для обработки (лимит 15 МБ).")
        }
        if (raw.isEmpty()) {
            ClientDiagnosticsReporter.report(sourceTag, "image_empty", "Selected file is empty", level = "warning")
            return ImageAttachmentResult.Failed("image_empty", "Выбранный файл пуст.")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            ClientDiagnosticsReporter.report(sourceTag, "image_decode_failed", "Selected file is not a supported image", level = "warning")
            return ImageAttachmentResult.Failed("image_decode_failed", "Формат файла не поддерживается. Выберите PNG, JPEG или WebP.")
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            ?: return ImageAttachmentResult.Failed("image_decode_failed", "Не удалось декодировать изображение.")
        return try {
            encodeBitmap(decoded, sourceTag)
        } finally {
            decoded.recycle()
        }
    }

    private fun readBoundedBytes(context: Context, uri: Uri): ByteArray? {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buf)
                if (read < 0) break
                total += read
                if (total > AttachedImagePayload.MAX_SOURCE_READ_BYTES) return null
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        }
        return ByteArray(0)
    }

    private fun compressToBudget(bitmap: Bitmap): Pair<ByteArray, String>? {
        if (bitmap.width * bitmap.height <= 480_000) {
            val png = ByteArrayOutputStream().apply {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, this)
            }.toByteArray()
            if (validateEncodedBytes(png, "image/png")) return png to "image/png"
        }
        for (quality in intArrayOf(88, 75, 60, 45)) {
            val jpeg = ByteArrayOutputStream().apply {
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, this)
            }.toByteArray()
            if (validateEncodedBytes(jpeg, "image/jpeg")) return jpeg to "image/jpeg"
        }
        return null
    }
}

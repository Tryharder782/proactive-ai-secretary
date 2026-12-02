package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.dto.TurnAttachmentRequest
import android.graphics.Bitmap
import java.util.Locale

data class ComposerAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val base64: String,
    val byteCount: Int,
    val source: Source,
    val previewBitmap: Bitmap? = null,
    val width: Int = 0,
    val height: Int = 0
) {
    enum class Source {
        SCREENSHOT,
        PHOTO,
        DOCUMENT
    }

    fun isImage(): Boolean = mimeType in IMAGE_MIME_TYPES

    fun extensionBadge(): String {
        val ext = displayName.substringAfterLast('.', "")
            .trim()
            .uppercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
            .take(5)
        if (ext.isNotEmpty() && displayName.contains('.')) return ext
        return when (mimeType) {
            "application/pdf" -> "PDF"
            "text/markdown" -> "MD"
            "text/csv" -> "CSV"
            "application/json" -> "JSON"
            "image/png" -> "PNG"
            "image/jpeg" -> "JPG"
            "image/webp" -> "WEBP"
            else -> "TXT"
        }
    }

    fun toRequestDto(): TurnAttachmentRequest = TurnAttachmentRequest(
        dataBase64 = base64,
        mimeType = mimeType,
        filename = displayName.takeIf { it.isNotBlank() }
    )

    fun copyPreviewForTransfer(): ComposerAttachment = copy(
        previewBitmap = previewBitmap?.takeUnless { it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)
    )

    companion object {
        const val MAX_ATTACHMENTS = 4
        const val MAX_PDF_BYTES = 4_000_000
        const val MAX_TEXT_BYTES = 500_000
        const val MAX_TOTAL_BYTES = 6_000_000
        const val MAX_DOCX_SOURCE_BYTES = 3_000_000
        const val MAX_DOCX_XML_BYTES = 1_500_000
        const val THUMBNAIL_MAX_PX = 320
        const val SCREENSHOT_ID = "assist-screen-capture"

        val IMAGE_MIME_TYPES: Set<String> = setOf("image/png", "image/jpeg", "image/webp")

        fun fromScreenshot(payload: AttachedImagePayload, preview: Bitmap?): ComposerAttachment = ComposerAttachment(
            id = SCREENSHOT_ID,
            displayName = "Скриншот экрана",
            mimeType = payload.mimeType,
            base64 = payload.base64,
            byteCount = payload.byteCount,
            source = Source.SCREENSHOT,
            previewBitmap = preview,
            width = payload.width,
            height = payload.height
        )
    }
}

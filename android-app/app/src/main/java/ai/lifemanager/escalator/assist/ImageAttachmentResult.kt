package ai.lifemanager.escalator.assist

import android.graphics.Bitmap

sealed interface ImageAttachmentResult {
    data class Ready(
        val payload: AttachedImagePayload,
        val preview: Bitmap
    ) : ImageAttachmentResult

    data class Failed(
        val code: String,
        val message: String
    ) : ImageAttachmentResult
}

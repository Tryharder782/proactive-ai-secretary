package ai.lifemanager.escalator.assist

import android.graphics.Bitmap
import java.util.UUID

object AssistOverlayHandoff {
    const val TTL_MS = 30_000L

    data class Payload(
        val id: String = UUID.randomUUID().toString(),
        val createdAtMs: Long = System.currentTimeMillis(),
        val pickerAction: AttachmentPickerAction,
        val draftText: String,
        val availableScreenshot: AttachedImagePayload?,
        val availableScreenshotPreview: Bitmap?,
        val attachments: List<ComposerAttachment>,
        val previousInteractionId: String?,
        val lastSubmittedPrompt: String?,
        val textReply: String?,
        val textToolBadge: String?,
        val textToolFailed: Boolean
    ) {
        internal fun recycleBitmaps() {
            availableScreenshotPreview?.let { if (!it.isRecycled) it.recycle() }
            attachments.forEach { item ->
                item.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    private val lock = Any()
    private var pending: Payload? = null

    fun stage(payload: Payload, nowMs: Long = System.currentTimeMillis()): String = synchronized(lock) {
        pending?.recycleBitmaps()
        pending = payload.copy(createdAtMs = nowMs)
        payload.id
    }

    fun consume(id: String?, nowMs: Long = System.currentTimeMillis()): Payload? = synchronized(lock) {
        val current = pending ?: return@synchronized null
        if (nowMs - current.createdAtMs > TTL_MS) {
            current.recycleBitmaps()
            pending = null
            return@synchronized null
        }
        if (id.isNullOrBlank() || current.id != id) {
            return@synchronized null
        }
        pending = null
        current
    }

    fun clear() = synchronized(lock) {
        pending?.recycleBitmaps()
        pending = null
    }
}

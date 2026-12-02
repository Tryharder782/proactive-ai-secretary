package ai.lifemanager.escalator.tasks

import kotlinx.serialization.Serializable

@Serializable
enum class TaskAttachmentKind {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    OTHER
}

@Serializable
data class TaskAttachmentItem(
    val id: String,
    val taskId: String,
    val displayName: String,
    val mimeType: String,
    val kind: TaskAttachmentKind,
    val relativePath: String,
    val sizeBytes: Long,
    val createdAtMs: Long
) {
    val isVisualMedia: Boolean
        get() = kind == TaskAttachmentKind.IMAGE || kind == TaskAttachmentKind.VIDEO
}

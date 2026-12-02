package ai.lifemanager.escalator.assist

sealed interface AttachmentEncodeResult {
    data class Ready(val attachment: ComposerAttachment) : AttachmentEncodeResult

    data class Failed(
        val code: String,
        val message: String
    ) : AttachmentEncodeResult
}

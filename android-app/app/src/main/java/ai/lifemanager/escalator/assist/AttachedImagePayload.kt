package ai.lifemanager.escalator.assist

data class AttachedImagePayload(
    val base64: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val byteCount: Int
) {
    companion object {
        const val MAX_BYTES = 1_500_000
        const val MAX_DIMENSION_PX = 1600
        const val MAX_SOURCE_READ_BYTES = 15_000_000
    }
}

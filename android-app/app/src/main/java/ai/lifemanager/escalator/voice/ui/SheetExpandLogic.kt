package ai.lifemanager.escalator.voice.ui

object SheetExpandLogic {
    enum class DragResult {
        EXPAND,
        COLLAPSE,
        DISMISS
    }

    fun computeDraggedHeightPx(
        isExpanded: Boolean,
        compactHeightPx: Float,
        fullHeightPx: Float,
        minHeightPx: Float,
        dragDeltaPx: Float
    ): Float {
        val safeFull = fullHeightPx.coerceAtLeast(minHeightPx)
        val anchor = if (isExpanded) safeFull else compactHeightPx.coerceIn(minHeightPx, safeFull)
        return (anchor - dragDeltaPx).coerceIn(minHeightPx, safeFull)
    }

    fun resolveDrag(
        isExpanded: Boolean,
        dragDeltaPx: Float,
        velocityPxPerSec: Float,
        expandThresholdPx: Float,
        dismissThresholdPx: Float,
        flingVelocityPxPerSec: Float
    ): DragResult {
        return if (!isExpanded) {
            when {
                dragDeltaPx <= -expandThresholdPx || velocityPxPerSec <= -flingVelocityPxPerSec -> DragResult.EXPAND
                dragDeltaPx >= dismissThresholdPx || velocityPxPerSec >= flingVelocityPxPerSec -> DragResult.DISMISS
                else -> DragResult.COLLAPSE
            }
        } else {
            if (dragDeltaPx >= expandThresholdPx || velocityPxPerSec >= flingVelocityPxPerSec) {
                DragResult.COLLAPSE
            } else {
                DragResult.EXPAND
            }
        }
    }
}

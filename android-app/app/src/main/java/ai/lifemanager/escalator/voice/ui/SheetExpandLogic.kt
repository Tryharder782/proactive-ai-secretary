package ai.lifemanager.escalator.voice.ui

object SheetExpandLogic {
    enum class DragResult {
        EXPAND,
        COLLAPSE,
        DISMISS
    }

    data class OverlayBottomInsetsPx(
        val imePaddingPx: Int,
        val navBarPaddingPx: Int
    )

    fun computeOverlayBottomInsetsPx(
        imeBottomPx: Int,
        navBarBottomPx: Int,
        rootHeightPx: Int,
        viewBottomInRootPx: Int
    ): OverlayBottomInsetsPx {
        val hostConsumedBottom = if (rootHeightPx > 0 && viewBottomInRootPx in 1..rootHeightPx) {
            (rootHeightPx - viewBottomInRootPx).coerceAtLeast(0)
        } else {
            0
        }
        val remainingIme = (imeBottomPx.coerceAtLeast(0) - hostConsumedBottom).coerceAtLeast(0)
        val remainingNav = (navBarBottomPx.coerceAtLeast(0) - hostConsumedBottom).coerceAtLeast(0)
        return OverlayBottomInsetsPx(
            imePaddingPx = remainingIme,
            navBarPaddingPx = (remainingNav - remainingIme).coerceAtLeast(0)
        )
    }

    fun computeOverlayTopInsetPx(
        statusBarTopPx: Int,
        viewTopInRootPx: Int
    ): Int = (statusBarTopPx.coerceAtLeast(0) - viewTopInRootPx.coerceAtLeast(0)).coerceAtLeast(0)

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

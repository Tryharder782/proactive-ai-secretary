package ai.lifemanager.escalator.voice.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SheetExpandLogicTest {
    private val compactHeight = 420f
    private val fullHeight = 960f
    private val minHeight = 180f
    private val expandThreshold = 60f
    private val dismissThreshold = 120f
    private val flingVelocity = 450f

    @Test
    fun draggedHeightClampsWithinBoundsFromCompactAndExpandedAnchors() {
        // Dragging up (negative delta) from compact expands height up to fullHeight
        assertEquals(
            520f,
            SheetExpandLogic.computeDraggedHeightPx(false, compactHeight, fullHeight, minHeight, -100f),
            0.01f
        )
        assertEquals(
            fullHeight,
            SheetExpandLogic.computeDraggedHeightPx(false, compactHeight, fullHeight, minHeight, -900f),
            0.01f
        )
        // Dragging down (positive delta) from compact clamps to minHeight
        assertEquals(
            minHeight,
            SheetExpandLogic.computeDraggedHeightPx(false, compactHeight, fullHeight, minHeight, 500f),
            0.01f
        )
        // Dragging down from expanded subtracts from fullHeight
        assertEquals(
            800f,
            SheetExpandLogic.computeDraggedHeightPx(true, compactHeight, fullHeight, minHeight, 160f),
            0.01f
        )
        // Zero compactHeight safely clamps to minHeight
        assertEquals(
            260f,
            SheetExpandLogic.computeDraggedHeightPx(false, 0f, fullHeight, minHeight, -80f),
            0.01f
        )
    }

    @Test
    fun compactSheetExpandsDismissesOrSnapsBackByThresholdAndVelocity() {
        assertEquals(
            SheetExpandLogic.DragResult.EXPAND,
            SheetExpandLogic.resolveDrag(false, -70f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.EXPAND,
            SheetExpandLogic.resolveDrag(false, -10f, -600f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.COLLAPSE,
            SheetExpandLogic.resolveDrag(false, -20f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.DISMISS,
            SheetExpandLogic.resolveDrag(false, 130f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.DISMISS,
            SheetExpandLogic.resolveDrag(false, 15f, 500f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.COLLAPSE,
            SheetExpandLogic.resolveDrag(false, 40f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
    }

    @Test
    fun expandedSheetCollapsesOnDownwardDragOrFlingWithoutDirectDismiss() {
        assertEquals(
            SheetExpandLogic.DragResult.COLLAPSE,
            SheetExpandLogic.resolveDrag(true, 80f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.COLLAPSE,
            SheetExpandLogic.resolveDrag(true, 200f, 900f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.EXPAND,
            SheetExpandLogic.resolveDrag(true, 30f, 0f, expandThreshold, dismissThreshold, flingVelocity)
        )
        assertEquals(
            SheetExpandLogic.DragResult.EXPAND,
            SheetExpandLogic.resolveDrag(true, -50f, -200f, expandThreshold, dismissThreshold, flingVelocity)
        )
    }

    @Test
    fun overlayBottomInsetsAvoidDoubleCountingWhenHostWindowResizedForIme() {
        // Edge-to-edge full-height host: Compose must pad full IME and zero extra nav bar.
        val edgeToEdgeIme = SheetExpandLogic.computeOverlayBottomInsetsPx(
            imeBottomPx = 920,
            navBarBottomPx = 120,
            rootHeightPx = 2400,
            viewBottomInRootPx = 2400
        )
        assertEquals(920, edgeToEdgeIme.imePaddingPx)
        assertEquals(0, edgeToEdgeIme.navBarPaddingPx)

        // Legacy/framework-shrunk host (mContentFrame bottom moved above IME): zero double padding!
        val resizedHost = SheetExpandLogic.computeOverlayBottomInsetsPx(
            imeBottomPx = 920,
            navBarBottomPx = 120,
            rootHeightPx = 2400,
            viewBottomInRootPx = 1480
        )
        assertEquals(0, resizedHost.imePaddingPx)
        assertEquals(0, resizedHost.navBarPaddingPx)

        // Partial framework offset (e.g. nav bar already consumed by parent): only remaining IME added.
        val partialHost = SheetExpandLogic.computeOverlayBottomInsetsPx(
            imeBottomPx = 920,
            navBarBottomPx = 120,
            rootHeightPx = 2400,
            viewBottomInRootPx = 2280
        )
        assertEquals(800, partialHost.imePaddingPx)
        assertEquals(0, partialHost.navBarPaddingPx)

        // Keyboard closed in edge-to-edge mode: reserve nav bar padding inside sheet only.
        val imeClosed = SheetExpandLogic.computeOverlayBottomInsetsPx(
            imeBottomPx = 0,
            navBarBottomPx = 120,
            rootHeightPx = 2400,
            viewBottomInRootPx = 2400
        )
        assertEquals(0, imeClosed.imePaddingPx)
        assertEquals(120, imeClosed.navBarPaddingPx)
    }

    @Test
    fun overlayTopInsetAccountsForHostOffsetFromTop() {
        assertEquals(96, SheetExpandLogic.computeOverlayTopInsetPx(statusBarTopPx = 96, viewTopInRootPx = 0))
        assertEquals(0, SheetExpandLogic.computeOverlayTopInsetPx(statusBarTopPx = 96, viewTopInRootPx = 96))
        assertEquals(36, SheetExpandLogic.computeOverlayTopInsetPx(statusBarTopPx = 96, viewTopInRootPx = 60))
    }
}

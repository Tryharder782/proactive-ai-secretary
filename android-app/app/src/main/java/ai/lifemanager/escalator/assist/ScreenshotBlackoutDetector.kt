package ai.lifemanager.escalator.assist

import android.graphics.Bitmap
import kotlin.math.max

/**
 * Detects SurfaceFlinger-blacked-out screenshots from FLAG_SECURE / Incognito windows
 * without false positives on Material or OLED dark themes.
 */
object ScreenshotBlackoutDetector {
    private const val HORIZONTAL_MARGIN_RATIO = 0.04
    private const val TOP_BAR_RATIO = 0.10
    private const val BOTTOM_BAR_RATIO = 0.90
    private const val MAX_BLACK_CHANNEL = 2
    private const val ROW_BLACK_PERMILLE = 995
    private const val BAND_BLACK_PERMILLE = 998
    private const val WHOLE_FRAME_BLACK_PERMILLE = 998
    private const val MIN_FULL_HEIGHT_PERCENT = 65
    private const val MIN_WINDOW_HEIGHT_PERCENT = 88
    private const val MIN_FOCUSED_WINDOW_HEIGHT_RATIO = 3

    fun isLikelyProtectedBlackout(
        bitmap: Bitmap,
        focusedWindowTopPx: Int? = null,
        focusedWindowBottomPx: Int? = null,
        assistBlocked: Boolean = false
    ): Boolean {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return false
        val width = bitmap.width
        val height = bitmap.height
        return isLikelyProtectedBlackoutCore(
            width = width,
            height = height,
            focusedWindowTopPx = focusedWindowTopPx,
            focusedWindowBottomPx = focusedWindowBottomPx,
            assistBlocked = assistBlocked
        ) { y, dst ->
            bitmap.getPixels(dst, 0, width, 0, y, width, 1)
        }
    }

    internal fun isLikelyProtectedBlackoutRows(
        width: Int,
        height: Int,
        pixels: IntArray,
        focusedWindowTopPx: Int? = null,
        focusedWindowBottomPx: Int? = null,
        assistBlocked: Boolean = false
    ): Boolean {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return false
        return isLikelyProtectedBlackoutCore(
            width = width,
            height = height,
            focusedWindowTopPx = focusedWindowTopPx,
            focusedWindowBottomPx = focusedWindowBottomPx,
            assistBlocked = assistBlocked
        ) { y, dst ->
            System.arraycopy(pixels, y * width, dst, 0, width)
        }
    }

    private inline fun isLikelyProtectedBlackoutCore(
        width: Int,
        height: Int,
        focusedWindowTopPx: Int?,
        focusedWindowBottomPx: Int?,
        assistBlocked: Boolean,
        readRow: (y: Int, rowBuffer: IntArray) -> Unit
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val xStart = (width * HORIZONTAL_MARGIN_RATIO).toInt().coerceIn(0, width - 1)
        val xEndExclusive = (width * (1.0 - HORIZONTAL_MARGIN_RATIO)).toInt().coerceIn(xStart + 1, width)
        val colStep = max(1, (xEndExclusive - xStart) / 180)
        val rowStep = max(1, height / 800)

        val winTop = focusedWindowTopPx?.coerceIn(0, height) ?: 0
        val winBottom = focusedWindowBottomPx?.coerceIn(winTop, height) ?: 0
        val windowHeight = if (focusedWindowTopPx != null && focusedWindowBottomPx != null) {
            winBottom - winTop
        } else {
            0
        }
        val useWindowBounds = windowHeight > 0 && windowHeight * MIN_FOCUSED_WINDOW_HEIGHT_RATIO >= height

        val topBarEndY = (height * TOP_BAR_RATIO).toInt()
        val bottomBarStartY = (height * BOTTOM_BAR_RATIO).toInt()

        val rowBuffer = IntArray(width)
        var hasNonBlackSystemBars = false
        var totalSampledPixels = 0L
        var totalBlackPixels = 0L

        var currentBandHeight = 0
        var currentBandSampled = 0L
        var currentBandBlack = 0L

        var currentBandInWindowHeight = 0
        var currentWindowBandSampled = 0L
        var currentWindowBandBlack = 0L

        var longestBandHeight = 0
        var longestBandSampled = 0L
        var longestBandBlack = 0L

        var longestWindowBandHeight = 0
        var longestWindowBandSampled = 0L
        var longestWindowBandBlack = 0L

        var y = 0
        while (y < height) {
            readRow(y, rowBuffer)
            val rowSpan = minOf(rowStep, height - y)
            var rowSampled = 0L
            var rowBlack = 0L
            var x = xStart
            while (x < xEndExclusive) {
                val pixel = rowBuffer[x]
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF
                rowSampled++
                if (r <= MAX_BLACK_CHANNEL && g <= MAX_BLACK_CHANNEL && b <= MAX_BLACK_CHANNEL) {
                    rowBlack++
                }
                x += colStep
            }

            totalSampledPixels += rowSampled
            totalBlackPixels += rowBlack

            val isPureBlackRow = rowSampled > 0 && rowBlack * 1000L >= rowSampled * ROW_BLACK_PERMILLE
            if (!isPureBlackRow && (y < topBarEndY || y >= bottomBarStartY)) {
                hasNonBlackSystemBars = true
            }

            if (isPureBlackRow) {
                currentBandHeight += rowSpan
                currentBandSampled += rowSampled
                currentBandBlack += rowBlack
                if (currentBandHeight > longestBandHeight) {
                    longestBandHeight = currentBandHeight
                    longestBandSampled = currentBandSampled
                    longestBandBlack = currentBandBlack
                }
                if (useWindowBounds && y in winTop until winBottom) {
                    val windowOverlap = minOf(y + rowSpan, winBottom) - y
                    currentBandInWindowHeight += windowOverlap
                    currentWindowBandSampled += rowSampled
                    currentWindowBandBlack += rowBlack
                    if (currentBandInWindowHeight > longestWindowBandHeight) {
                        longestWindowBandHeight = currentBandInWindowHeight
                        longestWindowBandSampled = currentWindowBandSampled
                        longestWindowBandBlack = currentWindowBandBlack
                    }
                } else if (useWindowBounds) {
                    currentBandInWindowHeight = 0
                    currentWindowBandSampled = 0L
                    currentWindowBandBlack = 0L
                }
            } else {
                currentBandHeight = 0
                currentBandSampled = 0L
                currentBandBlack = 0L
                currentBandInWindowHeight = 0
                currentWindowBandSampled = 0L
                currentWindowBandBlack = 0L
            }
            y += rowStep
        }

        val fullFrameBandQualifies = longestBandHeight * 100 >= height * MIN_FULL_HEIGHT_PERCENT &&
            longestBandSampled > 0L &&
            longestBandBlack * 1000L >= longestBandSampled * BAND_BLACK_PERMILLE

        val windowBandQualifies = useWindowBounds &&
            longestWindowBandHeight * 100 >= windowHeight * MIN_WINDOW_HEIGHT_PERCENT &&
            longestWindowBandSampled > 0L &&
            longestWindowBandBlack * 1000L >= longestWindowBandSampled * BAND_BLACK_PERMILLE

        if (!fullFrameBandQualifies && !windowBandQualifies) return false

        val wholeFrameBlack = totalSampledPixels > 0L &&
            totalBlackPixels * 1000L >= totalSampledPixels * WHOLE_FRAME_BLACK_PERMILLE

        return assistBlocked || hasNonBlackSystemBars || wholeFrameBlack
    }
}

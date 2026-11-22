package ai.lifemanager.escalator.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class AdaptiveMetrics(
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val sectionGap: Dp,
    val orbSize: Dp,
    val overlayOrbSize: Dp,
    val sheetMaxHeight: Dp,
    val maxContentWidth: Dp,
    val isCompactWidth: Boolean,
    val isTall: Boolean
) {
    companion object {
        fun fromBox(maxWidth: Dp, maxHeight: Dp): AdaptiveMetrics {
            val compactWidth = maxWidth < 400.dp
            val tall = maxHeight >= 740.dp
            return AdaptiveMetrics(
                horizontalPadding = when {
                    maxWidth < 360.dp -> 14.dp
                    compactWidth -> 16.dp
                    else -> 20.dp
                },
                verticalPadding = if (maxHeight < 620.dp) 10.dp else 14.dp,
                sectionGap = when {
                    maxHeight < 620.dp -> 10.dp
                    tall -> 14.dp
                    else -> 12.dp
                },
                orbSize = when {
                    maxHeight >= 780.dp -> 108.dp
                    maxHeight >= 660.dp -> 90.dp
                    else -> 72.dp
                },
                overlayOrbSize = if (tall) 72.dp else 62.dp,
                sheetMaxHeight = (maxHeight * 0.78f).coerceIn(220.dp.coerceAtMost(maxHeight), maxHeight.coerceAtMost(640.dp)),
                maxContentWidth = 540.dp,
                isCompactWidth = compactWidth,
                isTall = tall
            )
        }
    }
}

package ai.lifemanager.escalator.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AppIcons {
    val Mic: ImageVector by lazy {
        strokeIcon("Mic") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(3f, 3f, 0f, false, false, 9f, 6f)
                verticalLineTo(11f)
                arcTo(3f, 3f, 0f, false, false, 15f, 11f)
                verticalLineTo(6f)
                arcTo(3f, 3f, 0f, false, false, 12f, 3f)
                close()
                moveTo(5.5f, 11f)
                arcTo(6.5f, 6.5f, 0f, false, false, 18.5f, 11f)
                moveTo(12f, 17.5f)
                verticalLineTo(21f)
                moveTo(8.5f, 21f)
                horizontalLineTo(15.5f)
            }
        }
    }

    val MicOff: ImageVector by lazy {
        strokeIcon("MicOff") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(3f, 3f, 0f, false, false, 9f, 6f)
                verticalLineTo(11f)
                arcTo(3f, 3f, 0f, false, false, 15f, 11f)
                verticalLineTo(6f)
                arcTo(3f, 3f, 0f, false, false, 12f, 3f)
                close()
                moveTo(5.5f, 11f)
                arcTo(6.5f, 6.5f, 0f, false, false, 18.5f, 11f)
                moveTo(12f, 17.5f)
                verticalLineTo(21f)
                moveTo(8.5f, 21f)
                horizontalLineTo(15.5f)
                moveTo(4f, 4f)
                lineTo(20f, 20f)
            }
        }
    }

    val Stop: ImageVector by lazy {
        fillIcon("Stop") {
            path(fill = SolidColor(Color.White)) {
                moveTo(7f, 7f)
                horizontalLineTo(17f)
                verticalLineTo(17f)
                horizontalLineTo(7f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        fillIcon("Pause") {
            path(fill = SolidColor(Color.White)) {
                moveTo(7f, 5.5f)
                horizontalLineTo(10.5f)
                verticalLineTo(18.5f)
                horizontalLineTo(7f)
                close()
                moveTo(13.5f, 5.5f)
                horizontalLineTo(17f)
                verticalLineTo(18.5f)
                horizontalLineTo(13.5f)
                close()
            }
        }
    }

    val ArrowUp: ImageVector by lazy {
        strokeIcon("ArrowUp") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 19f)
                verticalLineTo(5f)
                moveTo(6.5f, 10.5f)
                lineTo(12f, 5f)
                lineTo(17.5f, 10.5f)
            }
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12.5f)
                lineTo(9.5f, 17f)
                lineTo(19f, 7.5f)
            }
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                moveTo(17.5f, 6.5f)
                lineTo(6.5f, 17.5f)
            }
        }
    }

    val ImageAttach: ImageVector by lazy {
        strokeIcon("ImageAttach") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 4f)
                horizontalLineTo(19f)
                arcTo(2f, 2f, 0f, false, true, 21f, 6f)
                verticalLineTo(18f)
                arcTo(2f, 2f, 0f, false, true, 19f, 20f)
                horizontalLineTo(5f)
                arcTo(2f, 2f, 0f, false, true, 3f, 18f)
                verticalLineTo(6f)
                arcTo(2f, 2f, 0f, false, true, 5f, 4f)
                close()
                moveTo(4f, 16.5f)
                lineTo(9f, 11.5f)
                lineTo(13.5f, 16f)
                lineTo(16f, 13.5f)
                lineTo(20f, 17.5f)
                moveTo(15.5f, 9f)
                arcTo(1f, 1f, 0f, true, true, 15.51f, 9f)
            }
        }
    }

    val Tasks: ImageVector by lazy {
        strokeIcon("Tasks") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.5f, 7f)
                lineTo(6.5f, 9f)
                lineTo(9.5f, 5.5f)
                moveTo(12f, 7.5f)
                horizontalLineTo(20f)
                moveTo(4.5f, 13f)
                lineTo(6.5f, 15f)
                lineTo(9.5f, 11.5f)
                moveTo(12f, 13.5f)
                horizontalLineTo(20f)
                moveTo(4.5f, 19f)
                horizontalLineTo(20f)
            }
        }
    }

    val Notes: ImageVector by lazy {
        strokeIcon("Notes") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 3.5f)
                horizontalLineTo(15f)
                lineTo(19f, 7.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(6f)
                close()
                moveTo(9f, 11.5f)
                horizontalLineTo(16f)
                moveTo(9f, 15.5f)
                horizontalLineTo(14f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                horizontalLineTo(20f)
                moveTo(4f, 12f)
                horizontalLineTo(20f)
                moveTo(4f, 17f)
                horizontalLineTo(20f)
                moveTo(9f, 5f)
                verticalLineTo(9f)
                moveTo(15f, 10f)
                verticalLineTo(14f)
                moveTo(10f, 15f)
                verticalLineTo(19f)
            }
        }
    }

    val Sparkle: ImageVector by lazy {
        fillIcon("Sparkle") {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 2f)
                lineTo(14.3f, 9.7f)
                lineTo(22f, 12f)
                lineTo(14.3f, 14.3f)
                lineTo(12f, 22f)
                lineTo(9.7f, 14.3f)
                lineTo(2f, 12f)
                lineTo(9.7f, 9.7f)
                close()
            }
        }
    }

    val Alarm: ImageVector by lazy {
        strokeIcon("Alarm") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 6f)
                arcTo(6.5f, 6.5f, 0f, true, false, 12f, 19f)
                arcTo(6.5f, 6.5f, 0f, true, false, 12f, 6f)
                close()
                moveTo(12f, 9.5f)
                verticalLineTo(12.5f)
                lineTo(14.2f, 14f)
                moveTo(5.5f, 4.5f)
                lineTo(3.5f, 6.5f)
                moveTo(18.5f, 4.5f)
                lineTo(20.5f, 6.5f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19f, 12f)
                arcTo(7f, 7f, 0f, true, true, 16.95f, 7.05f)
                moveTo(19.5f, 4.5f)
                verticalLineTo(8.5f)
                horizontalLineTo(15.5f)
            }
        }
    }

    val Back: ImageVector by lazy {
        strokeIcon("Back") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15f, 5.5f)
                lineTo(8.5f, 12f)
                lineTo(15f, 18.5f)
            }
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7.5f, 10.5f)
                verticalLineTo(7.5f)
                arcTo(4.5f, 4.5f, 0f, false, true, 16.5f, 7.5f)
                verticalLineTo(10.5f)
                moveTo(6f, 10.5f)
                horizontalLineTo(18f)
                arcTo(1.5f, 1.5f, 0f, false, true, 19.5f, 12f)
                verticalLineTo(19f)
                arcTo(1.5f, 1.5f, 0f, false, true, 18f, 20.5f)
                horizontalLineTo(6f)
                arcTo(1.5f, 1.5f, 0f, false, true, 4.5f, 19f)
                verticalLineTo(12f)
                arcTo(1.5f, 1.5f, 0f, false, true, 6f, 10.5f)
                close()
            }
        }
    }

    val Volume: ImageVector by lazy {
        strokeIcon("Volume") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 5f)
                lineTo(6.5f, 8.8f)
                horizontalLineTo(3.5f)
                verticalLineTo(15.2f)
                horizontalLineTo(6.5f)
                lineTo(11f, 19f)
                close()
                moveTo(15.2f, 8.8f)
                arcTo(4.5f, 4.5f, 0f, false, true, 15.2f, 15.2f)
                moveTo(18f, 6.2f)
                arcTo(8.2f, 8.2f, 0f, false, true, 18f, 17.8f)
            }
        }
    }

    val Play: ImageVector by lazy {
        fillIcon("Play") {
            path(fill = SolidColor(Color.White)) {
                moveTo(8f, 6f)
                lineTo(18.5f, 12f)
                lineTo(8f, 18f)
                close()
            }
        }
    }

    val Repeat: ImageVector by lazy {
        strokeIcon("Repeat") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(17f, 2.5f)
                lineTo(20f, 5.5f)
                lineTo(17f, 8.5f)
                moveTo(4f, 11f)
                verticalLineTo(9f)
                arcTo(3.5f, 3.5f, 0f, false, true, 7.5f, 5.5f)
                horizontalLineTo(19.5f)
                moveTo(7f, 21.5f)
                lineTo(4f, 18.5f)
                lineTo(7f, 15.5f)
                moveTo(20f, 13f)
                verticalLineTo(15f)
                arcTo(3.5f, 3.5f, 0f, false, true, 16.5f, 18.5f)
                horizontalLineTo(4.5f)
            }
        }
    }

    val History: ImageVector by lazy {
        strokeIcon("History") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.7f, 6.7f)
                arcTo(7.5f, 7.5f, 0f, true, true, 4.5f, 12f)
                moveTo(4.5f, 4.5f)
                verticalLineTo(7.8f)
                horizontalLineTo(7.8f)
                moveTo(12f, 8.2f)
                verticalLineTo(12f)
                lineTo(14.8f, 13.8f)
            }
        }
    }

    val Lightbulb: ImageVector by lazy {
        strokeIcon("Lightbulb") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.5f, 17.5f)
                horizontalLineTo(14.5f)
                moveTo(10.2f, 20.5f)
                horizontalLineTo(13.8f)
                moveTo(9f, 15.2f)
                curveTo(9f, 13.6f, 6.5f, 12.4f, 6.5f, 9.2f)
                arcTo(5.5f, 5.5f, 0f, false, true, 17.5f, 9.2f)
                curveTo(17.5f, 12.4f, 15f, 13.6f, 15f, 15.2f)
                verticalLineTo(15.5f)
                horizontalLineTo(9f)
                close()
            }
        }
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }

    val Pin: ImageVector by lazy {
        strokeIcon("Pin") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 4.5f)
                horizontalLineTo(15f)
                lineTo(14f, 10.5f)
                lineTo(17f, 13.5f)
                verticalLineTo(15f)
                horizontalLineTo(7f)
                verticalLineTo(13.5f)
                lineTo(10f, 10.5f)
                close()
                moveTo(12f, 15f)
                verticalLineTo(20.5f)
            }
        }
    }

    val Archive: ImageVector by lazy {
        strokeIcon("Archive") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 5f)
                horizontalLineTo(20.5f)
                verticalLineTo(8.5f)
                horizontalLineTo(3.5f)
                close()
                moveTo(5.5f, 8.5f)
                verticalLineTo(19f)
                horizontalLineTo(18.5f)
                verticalLineTo(8.5f)
                moveTo(10f, 12.5f)
                horizontalLineTo(14f)
            }
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.5f, 6.5f)
                horizontalLineTo(19.5f)
                moveTo(9f, 6.5f)
                verticalLineTo(4.5f)
                horizontalLineTo(15f)
                verticalLineTo(6.5f)
                moveTo(6.5f, 6.5f)
                lineTo(7.5f, 19.5f)
                horizontalLineTo(16.5f)
                lineTo(17.5f, 6.5f)
                moveTo(10.2f, 10.5f)
                verticalLineTo(16f)
                moveTo(13.8f, 10.5f)
                verticalLineTo(16f)
            }
        }
    }

    val Analytics: ImageVector by lazy {
        strokeIcon("Analytics") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 19.5f)
                horizontalLineTo(20f)
                moveTo(7f, 16f)
                verticalLineTo(11f)
                moveTo(12f, 16f)
                verticalLineTo(6.5f)
                moveTo(17f, 16f)
                verticalLineTo(9.5f)
            }
        }
    }

    val ScreenTime: ImageVector by lazy {
        strokeIcon("ScreenTime") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 2.5f)
                horizontalLineTo(17f)
                lineTo(18f, 3.5f)
                verticalLineTo(20.5f)
                lineTo(17f, 21.5f)
                horizontalLineTo(7f)
                lineTo(6f, 20.5f)
                verticalLineTo(3.5f)
                close()
                moveTo(12f, 8f)
                verticalLineTo(12f)
                lineTo(14.5f, 13.5f)
                moveTo(10.5f, 18.5f)
                horizontalLineTo(13.5f)
            }
        }
    }

    val Paperclip: ImageVector by lazy {
        strokeIcon("Paperclip") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16.5f, 6.5f)
                verticalLineTo(15.5f)
                curveTo(16.5f, 18.2f, 14.4f, 20.3f, 11.7f, 20.3f)
                curveTo(9.0f, 20.3f, 6.9f, 18.2f, 6.9f, 15.5f)
                verticalLineTo(7.2f)
                curveTo(6.9f, 5.2f, 8.5f, 3.6f, 10.5f, 3.6f)
                curveTo(12.5f, 3.6f, 14.1f, 5.2f, 14.1f, 7.2f)
                verticalLineTo(14.8f)
                curveTo(14.1f, 15.9f, 13.2f, 16.8f, 12.1f, 16.8f)
                curveTo(11.0f, 16.8f, 10.1f, 15.9f, 10.1f, 14.8f)
                verticalLineTo(7.8f)
            }
        }
    }

    val FileDoc: ImageVector by lazy {
        strokeIcon("FileDoc") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 3.5f)
                horizontalLineTo(14f)
                lineTo(18f, 7.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(6.5f)
                close()
                moveTo(14f, 3.5f)
                verticalLineTo(7.5f)
                horizontalLineTo(18f)
                moveTo(9.5f, 12f)
                horizontalLineTo(15f)
                moveTo(9.5f, 15.8f)
                horizontalLineTo(15f)
            }
        }
    }

    val Wallet: ImageVector by lazy {
        strokeIcon("Wallet") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6.5f)
                curveTo(4f, 5.4f, 4.9f, 4.5f, 6f, 4.5f)
                horizontalLineTo(17.5f)
                curveTo(18.6f, 4.5f, 19.5f, 5.4f, 19.5f, 6.5f)
                verticalLineTo(9f)
                horizontalLineTo(15.5f)
                curveTo(14.1f, 9f, 13f, 10.1f, 13f, 11.5f)
                curveTo(13f, 12.9f, 14.1f, 14f, 15.5f, 14f)
                horizontalLineTo(19.5f)
                verticalLineTo(17.5f)
                curveTo(19.5f, 18.6f, 18.6f, 19.5f, 17.5f, 19.5f)
                horizontalLineTo(6f)
                curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f)
                close()
                moveTo(15.5f, 11.5f)
                horizontalLineTo(20.2f)
                verticalLineTo(13.8f)
                horizontalLineTo(15.5f)
            }
        }
    }

    private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()

    private fun fillIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
}

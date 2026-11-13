package ai.lifemanager.escalator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AssistantPalette {
    val Canvas = Color(0xFF07080B)
    val Surface = Color(0xFF101218)
    val SurfaceElevated = Color(0xFF161922)
    val SurfaceInteractive = Color(0xFF1C202B)
    val BorderSubtle = Color(0xFF242938)
    val BorderStrong = Color(0xFF333B52)

    val TextPrimary = Color(0xFFF3F5FA)
    val TextSecondary = Color(0xFFA0A8BC)
    val TextMuted = Color(0xFF6B7389)

    val AccentBlue = Color(0xFF60A5FA)
    val AccentIris = Color(0xFF818CF8)
    val AccentViolet = Color(0xFFC084FC)
    val AccentRose = Color(0xFFF472B6)
    val AccentCyan = Color(0xFF38BDF8)

    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFFB7185)

    val GeminiSpectrum = listOf(
        AccentBlue,
        AccentIris,
        AccentViolet,
        AccentRose,
        AccentCyan,
        AccentBlue
    )
}

private val ObsidianColorScheme = darkColorScheme(
    primary = AssistantPalette.AccentBlue,
    onPrimary = Color(0xFF06111F),
    primaryContainer = AssistantPalette.SurfaceInteractive,
    onPrimaryContainer = AssistantPalette.TextPrimary,
    secondary = AssistantPalette.AccentIris,
    onSecondary = Color(0xFF090D1C),
    secondaryContainer = AssistantPalette.SurfaceElevated,
    onSecondaryContainer = AssistantPalette.TextPrimary,
    tertiary = AssistantPalette.Success,
    background = AssistantPalette.Canvas,
    onBackground = AssistantPalette.TextPrimary,
    surface = AssistantPalette.Surface,
    onSurface = AssistantPalette.TextPrimary,
    surfaceVariant = AssistantPalette.SurfaceElevated,
    onSurfaceVariant = AssistantPalette.TextSecondary,
    outline = AssistantPalette.BorderSubtle,
    outlineVariant = AssistantPalette.BorderStrong,
    error = AssistantPalette.Danger,
    onError = Color(0xFF22050B)
)

private val AssistantTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontSize = 19.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp
    )
)

@Composable
fun AssistantTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianColorScheme,
        typography = AssistantTypography,
        content = content
    )
}

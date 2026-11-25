package ai.lifemanager.escalator.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Complete palette, geometry, and typographic mode tokens for one [AppUiStyle]. */
@Immutable
data class AssistantThemeTokens(
    val canvas: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceInteractive: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val accentTertiary: Color,
    val accentHighlight: Color,
    val accentInfo: Color,
    val onAccent: Color,
    val success: Color,
    val onSuccess: Color,
    val warning: Color,
    val danger: Color,
    val onDanger: Color,
    val spectrum: List<Color>,
    val isDark: Boolean,
    val scrimAlpha: Float,
    val cardCorner: Dp,
    val sheetTopCorner: Dp,
    val controlCorner: Dp,
    val chipCorner: Dp,
    val cardBorderWidth: Dp,
    val cardElevation: Dp,
    val useMonospaceTime: Boolean,
    val useEditorialSerifHeaders: Boolean
) {
    companion object {
        fun forStyle(style: AppUiStyle): AssistantThemeTokens = when (style) {
            AppUiStyle.OBSIDIAN -> AssistantThemeTokens(
                canvas = Color(0xFF07080B),
                surface = Color(0xFF101218),
                surfaceElevated = Color(0xFF161922),
                surfaceInteractive = Color(0xFF1C202B),
                borderSubtle = Color(0xFF242938),
                borderStrong = Color(0xFF333B52),
                textPrimary = Color(0xFFF3F5FA),
                textSecondary = Color(0xFFA0A8BC),
                textMuted = Color(0xFF6B7389),
                accentPrimary = Color(0xFF60A5FA),
                accentSecondary = Color(0xFF818CF8),
                accentTertiary = Color(0xFFC084FC),
                accentHighlight = Color(0xFFF472B6),
                accentInfo = Color(0xFF38BDF8),
                onAccent = Color(0xFF06111F),
                success = Color(0xFF34D399),
                onSuccess = Color(0xFF041A12),
                warning = Color(0xFFFBBF24),
                danger = Color(0xFFFB7185),
                onDanger = Color(0xFF22050B),
                spectrum = listOf(
                    Color(0xFF60A5FA),
                    Color(0xFF818CF8),
                    Color(0xFFC084FC),
                    Color(0xFFF472B6),
                    Color(0xFF38BDF8),
                    Color(0xFF60A5FA)
                ),
                isDark = true,
                scrimAlpha = 0.58f,
                cardCorner = 20.dp,
                sheetTopCorner = 28.dp,
                controlCorner = 14.dp,
                chipCorner = 999.dp,
                cardBorderWidth = 1.dp,
                cardElevation = 0.dp,
                useMonospaceTime = false,
                useEditorialSerifHeaders = false
            )

            AppUiStyle.FOCUS -> AssistantThemeTokens(
                canvas = Color(0xFF000000),
                surface = Color(0xFF0F1215),
                surfaceElevated = Color(0xFF171C22),
                surfaceInteractive = Color(0xFF212832),
                borderSubtle = Color(0xFF232A33),
                borderStrong = Color(0xFF34404F),
                textPrimary = Color(0xFFEAEFF5),
                textSecondary = Color(0xFF9BA7B6),
                textMuted = Color(0xFF7D8998),
                accentPrimary = Color(0xFFF59E0B),
                accentSecondary = Color(0xFF38BDF8),
                accentTertiary = Color(0xFFFBBF24),
                accentHighlight = Color(0xFF10B981),
                accentInfo = Color(0xFF38BDF8),
                onAccent = Color(0xFF090A0C),
                success = Color(0xFF10B981),
                onSuccess = Color(0xFF04150E),
                warning = Color(0xFFFBBF24),
                danger = Color(0xFFFB7185),
                onDanger = Color(0xFF23050C),
                spectrum = listOf(
                    Color(0xFFF59E0B),
                    Color(0xFFFBBF24),
                    Color(0xFF10B981),
                    Color(0xFF38BDF8),
                    Color(0xFFF59E0B)
                ),
                isDark = true,
                scrimAlpha = 0.68f,
                cardCorner = 12.dp,
                sheetTopCorner = 18.dp,
                controlCorner = 10.dp,
                chipCorner = 8.dp,
                cardBorderWidth = 1.dp,
                cardElevation = 0.dp,
                useMonospaceTime = true,
                useEditorialSerifHeaders = false
            )

            AppUiStyle.PAPER -> AssistantThemeTokens(
                canvas = Color(0xFFF5F2EB),
                surface = Color(0xFFFFFFFF),
                surfaceElevated = Color(0xFFEAE5DA),
                surfaceInteractive = Color(0xFFE0D9CC),
                borderSubtle = Color(0xFFDFD9CE),
                borderStrong = Color(0xFFC5BDB0),
                textPrimary = Color(0xFF181715),
                textSecondary = Color(0xFF524E47),
                textMuted = Color(0xFF635E55),
                accentPrimary = Color(0xFFB4431F),
                accentSecondary = Color(0xFF1D4ED8),
                accentTertiary = Color(0xFFD97706),
                accentHighlight = Color(0xFF15803D),
                accentInfo = Color(0xFF1D4ED8),
                onAccent = Color(0xFFFFFFFF),
                success = Color(0xFF15803D),
                onSuccess = Color(0xFFFFFFFF),
                warning = Color(0xFF9A5B0A),
                danger = Color(0xFFBE123C),
                onDanger = Color(0xFFFFFFFF),
                spectrum = listOf(
                    Color(0xFFB4431F),
                    Color(0xFFD97706),
                    Color(0xFF15803D),
                    Color(0xFF1D4ED8),
                    Color(0xFFB4431F)
                ),
                isDark = false,
                scrimAlpha = 0.36f,
                cardCorner = 24.dp,
                sheetTopCorner = 28.dp,
                controlCorner = 16.dp,
                chipCorner = 999.dp,
                cardBorderWidth = 1.dp,
                cardElevation = 2.dp,
                useMonospaceTime = false,
                useEditorialSerifHeaders = true
            )
        }
    }
}

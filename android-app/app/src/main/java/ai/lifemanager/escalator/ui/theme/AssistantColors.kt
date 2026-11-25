package ai.lifemanager.escalator.ui.theme

import ai.lifemanager.escalator.voice.QuickAssistOverlayActivity
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowInsetsController
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val LocalAppUiStyle = staticCompositionLocalOf { AppUiStyle.OBSIDIAN }
val LocalAssistantTokens = staticCompositionLocalOf { AssistantThemeTokens.forStyle(AppUiStyle.OBSIDIAN) }

object AssistantPalette {
    val Canvas: Color @Composable get() = LocalAssistantTokens.current.canvas
    val Surface: Color @Composable get() = LocalAssistantTokens.current.surface
    val SurfaceElevated: Color @Composable get() = LocalAssistantTokens.current.surfaceElevated
    val SurfaceInteractive: Color @Composable get() = LocalAssistantTokens.current.surfaceInteractive
    val BorderSubtle: Color @Composable get() = LocalAssistantTokens.current.borderSubtle
    val BorderStrong: Color @Composable get() = LocalAssistantTokens.current.borderStrong

    val TextPrimary: Color @Composable get() = LocalAssistantTokens.current.textPrimary
    val TextSecondary: Color @Composable get() = LocalAssistantTokens.current.textSecondary
    val TextMuted: Color @Composable get() = LocalAssistantTokens.current.textMuted

    val AccentBlue: Color @Composable get() = LocalAssistantTokens.current.accentPrimary
    val AccentIris: Color @Composable get() = LocalAssistantTokens.current.accentSecondary
    val AccentViolet: Color @Composable get() = LocalAssistantTokens.current.accentTertiary
    val AccentRose: Color @Composable get() = LocalAssistantTokens.current.accentHighlight
    val AccentCyan: Color @Composable get() = LocalAssistantTokens.current.accentInfo
    val OnAccent: Color @Composable get() = LocalAssistantTokens.current.onAccent

    val Success: Color @Composable get() = LocalAssistantTokens.current.success
    val OnSuccess: Color @Composable get() = LocalAssistantTokens.current.onSuccess
    val Warning: Color @Composable get() = LocalAssistantTokens.current.warning
    val Danger: Color @Composable get() = LocalAssistantTokens.current.danger
    val OnDanger: Color @Composable get() = LocalAssistantTokens.current.onDanger

    val GeminiSpectrum: List<Color> @Composable get() = LocalAssistantTokens.current.spectrum
}

private fun colorSchemeFor(tokens: AssistantThemeTokens): ColorScheme =
    if (tokens.isDark) {
        darkColorScheme(
            primary = tokens.accentPrimary,
            onPrimary = tokens.onAccent,
            primaryContainer = tokens.surfaceInteractive,
            onPrimaryContainer = tokens.textPrimary,
            secondary = tokens.accentSecondary,
            onSecondary = tokens.onAccent,
            secondaryContainer = tokens.surfaceElevated,
            onSecondaryContainer = tokens.textPrimary,
            tertiary = tokens.success,
            onTertiary = tokens.onSuccess,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.surface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.surfaceElevated,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderSubtle,
            outlineVariant = tokens.borderStrong,
            error = tokens.danger,
            onError = tokens.onDanger
        )
    } else {
        lightColorScheme(
            primary = tokens.accentPrimary,
            onPrimary = tokens.onAccent,
            primaryContainer = tokens.surfaceElevated,
            onPrimaryContainer = tokens.textPrimary,
            secondary = tokens.accentSecondary,
            onSecondary = tokens.onAccent,
            secondaryContainer = tokens.surfaceInteractive,
            onSecondaryContainer = tokens.textPrimary,
            tertiary = tokens.success,
            onTertiary = tokens.onSuccess,
            background = tokens.canvas,
            onBackground = tokens.textPrimary,
            surface = tokens.surface,
            onSurface = tokens.textPrimary,
            surfaceVariant = tokens.surfaceElevated,
            onSurfaceVariant = tokens.textSecondary,
            outline = tokens.borderSubtle,
            outlineVariant = tokens.borderStrong,
            error = tokens.danger,
            onError = tokens.onDanger
        )
    }

private val ObsidianTypography = Typography(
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

private val FocusTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 21.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.35).sp
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.1).sp
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.35.sp
    )
)

private val PaperTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp
    )
)

private fun typographyFor(style: AppUiStyle): Typography = when (style) {
    AppUiStyle.OBSIDIAN -> ObsidianTypography
    AppUiStyle.FOCUS -> FocusTypography
    AppUiStyle.PAPER -> PaperTypography
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun AssistantTheme(
    styleOverride: AppUiStyle? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val storedStyle by AppUiStyleStore.observe(context).collectAsState()
    val activeStyle = styleOverride ?: storedStyle
    val tokens = remember(activeStyle) { AssistantThemeTokens.forStyle(activeStyle) }
    val colorScheme = remember(tokens) { colorSchemeFor(tokens) }
    val typography = remember(activeStyle) { typographyFor(activeStyle) }
    val view = LocalView.current

    SideEffect {
        if (!view.isInEditMode) {
            val activity = view.context.findActivity()
            if (activity != null && activity !is QuickAssistOverlayActivity) {
                val window = activity.window
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(
                    if (tokens.isDark) 0 else mask,
                    mask
                )
                @Suppress("DEPRECATION")
                window.statusBarColor = tokens.canvas.toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = tokens.canvas.toArgb()
            }
        }
    }

    CompositionLocalProvider(
        LocalAppUiStyle provides activeStyle,
        LocalAssistantTokens provides tokens
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

package ai.lifemanager.escalator.ui.theme

import ai.lifemanager.escalator.live.VoiceTurnStage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Fleeting Gemini shimmer line: appears gently when thinking/loading/transitioning and settles
 * back to calm obsidian instead of flashing persistently.
 */
@Composable
fun FleetingThinkingBar(
    active: Boolean,
    flareKey: Any? = null,
    modifier: Modifier = Modifier
) {
    val transientAlpha = remember { Animatable(0f) }
    LaunchedEffect(flareKey) {
        if (flareKey != null) {
            transientAlpha.snapTo(0.85f)
            transientAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing)
            )
        }
    }
    val steadyAlpha by animateFloatAsState(
        targetValue = if (active) 0.9f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "thinkingBarSteady"
    )
    val effectiveAlpha = maxOf(steadyAlpha, transientAlpha.value)

    AnimatedVisibility(
        visible = effectiveAlpha > 0.02f,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(450)),
        modifier = modifier
    ) {
        val transition = rememberInfiniteTransition(label = "geminiLine")
        val shift by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "geminiLineShift"
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(999.dp))
        ) {
            val w = size.width
            val startX = (shift * 2f - 0.5f) * w
            drawRect(
                brush = Brush.linearGradient(
                    colors = AssistantPalette.GeminiSpectrum,
                    start = Offset(startX, 0f),
                    end = Offset(startX + w, 0f)
                ),
                alpha = effectiveAlpha
            )
        }
    }
}

/**
 * Minimalist dark obsidian orb for Live Voice:
 * - IDLE/PAUSED: calm obsidian + hairline border
 * - LISTENING: cool steady sapphire breathing ring
 * - THINKING / TOOL_RUNNING: fleeting multi-color Gemini sweep around rim
 * - SPEAKING: brief multi-color arrival flare settling to calm sapphire glow
 */
@Composable
fun VoiceStatusOrb(
    stage: VoiceTurnStage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 80.dp,
    enabled: Boolean = true,
    microphoneEnabled: Boolean = stage != VoiceTurnStage.IDLE && stage != VoiceTurnStage.ERROR && stage != VoiceTurnStage.PAUSED,
    contentDescription: String = when {
        stage == VoiceTurnStage.IDLE || stage == VoiceTurnStage.ERROR || !microphoneEnabled -> "Включить микрофон"
        else -> "Выключить микрофон"
    }
) {
    val flareAlpha = remember { Animatable(0f) }
    LaunchedEffect(stage) {
        if (stage == VoiceTurnStage.THINKING || stage == VoiceTurnStage.TOOL_RUNNING || stage == VoiceTurnStage.SPEAKING) {
            flareAlpha.snapTo(0.95f)
            flareAlpha.animateTo(
                targetValue = if (stage.isModelProcessing) 0.55f else 0f,
                animationSpec = tween(durationMillis = 1350, easing = FastOutSlowInEasing)
            )
        } else {
            flareAlpha.animateTo(0f, animationSpec = tween(320))
        }
    }

    val transition = rememberInfiniteTransition(label = "orbMotion")
    val spinDegrees by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbSpin"
    )
    val listenPulse by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbListenPulse"
    )

    val rainbowAlpha = if (stage.isModelProcessing) maxOf(0.55f, flareAlpha.value) else flareAlpha.value
    val isActive = stage != VoiceTurnStage.IDLE && stage != VoiceTurnStage.ERROR

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val strokePx = 2.dp.toPx()
            val radius = (this.size.minDimension - strokePx) / 2f
            // Base obsidian disc
            drawCircle(
                color = if (isActive) AssistantPalette.SurfaceElevated else AssistantPalette.Surface,
                radius = radius
            )
            // Quiet structural border
            val baseStrokeColor = when (stage) {
                VoiceTurnStage.ERROR -> AssistantPalette.Danger.copy(alpha = 0.75f)
                VoiceTurnStage.LISTENING -> AssistantPalette.AccentBlue.copy(alpha = listenPulse)
                VoiceTurnStage.SPEAKING -> AssistantPalette.AccentBlue.copy(alpha = 0.75f)
                VoiceTurnStage.CONNECTING -> AssistantPalette.AccentIris.copy(alpha = 0.6f)
                VoiceTurnStage.PAUSED -> AssistantPalette.BorderStrong
                else -> AssistantPalette.BorderSubtle
            }
            drawCircle(
                color = baseStrokeColor,
                radius = radius,
                style = Stroke(width = strokePx)
            )
            // Fleeting multi-color Gemini rim
            if (rainbowAlpha > 0.02f) {
                rotate(spinDegrees) {
                    drawCircle(
                        brush = Brush.sweepGradient(AssistantPalette.GeminiSpectrum),
                        radius = radius,
                        alpha = rainbowAlpha,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }

        val icon = when {
            stage == VoiceTurnStage.THINKING || stage == VoiceTurnStage.TOOL_RUNNING -> AppIcons.Sparkle
            stage == VoiceTurnStage.PAUSED || (isActive && !microphoneEnabled) -> AppIcons.MicOff
            else -> AppIcons.Mic
        }
        val iconTint = when {
            stage == VoiceTurnStage.ERROR -> AssistantPalette.Danger
            stage == VoiceTurnStage.PAUSED || (isActive && !microphoneEnabled) -> AssistantPalette.TextMuted
            stage == VoiceTurnStage.THINKING || stage == VoiceTurnStage.TOOL_RUNNING || stage == VoiceTurnStage.SPEAKING -> AssistantPalette.AccentBlue
            stage == VoiceTurnStage.IDLE -> AssistantPalette.TextSecondary
            else -> AssistantPalette.TextPrimary
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(size * 0.34f)
        )
    }
}

/**
 * Explicit model-state capsule so the user always knows whether the app is still listening,
 * detected end-of-phrase & is thinking, executing a command, or speaking back.
 */
@Composable
fun TurnStagePill(
    stage: VoiceTurnStage,
    fallbackLabel: String,
    modifier: Modifier = Modifier
) {
    val label = when (stage) {
        VoiceTurnStage.IDLE -> fallbackLabel.ifBlank { "Микрофон выключен" }
        VoiceTurnStage.CONNECTING -> "Подключаю связь…"
        VoiceTurnStage.LISTENING -> "Микрофон включён · Слушаю…"
        VoiceTurnStage.THINKING -> "Слова приняты · Думаю…"
        VoiceTurnStage.TOOL_RUNNING -> "Выполняю команду…"
        VoiceTurnStage.SPEAKING -> "Отвечаю голосом…"
        VoiceTurnStage.PAUSED -> "Микрофон выключен"
        VoiceTurnStage.ERROR -> "Связь прервана"
    }
    val dotColor = when (stage) {
        VoiceTurnStage.LISTENING -> AssistantPalette.AccentBlue
        VoiceTurnStage.THINKING -> AssistantPalette.AccentViolet
        VoiceTurnStage.TOOL_RUNNING -> AssistantPalette.AccentCyan
        VoiceTurnStage.SPEAKING -> AssistantPalette.Success
        VoiceTurnStage.CONNECTING -> AssistantPalette.Warning
        VoiceTurnStage.ERROR -> AssistantPalette.Danger
        else -> AssistantPalette.TextMuted
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = AssistantPalette.SurfaceElevated,
        border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (stage == VoiceTurnStage.IDLE) AssistantPalette.TextSecondary else AssistantPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ObsidianCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AssistantPalette.BorderSubtle,
    containerColor: Color = AssistantPalette.Surface,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
    ) {
        content()
    }
}

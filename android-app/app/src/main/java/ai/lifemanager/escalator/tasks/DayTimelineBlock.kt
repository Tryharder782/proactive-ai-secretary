package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.PlanDayTimeline
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.PlanTimelineEntry
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Renders one chronological day's plan entries with a continuous outside timeline gutter rail
 * (zero breaks across card gaps, no vertical line stub on single-item days) and animates the
 * traveling beacon orb + dim/ignite transitions both on in-app completion and on app reopen.
 * Animated values are read strictly during the draw phase and placement uses parent-relative
 * coordinates (`onPlaced`) so vertical scroll never triggers layout/recomposition churn.
 */
@Composable
fun DayTimelineBlock(
    day: PlanDayTimeline,
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    persistedPreviousSnapshot: TimelineBeaconStore.Snapshot?,
    onBeaconSettled: (dateIso: String, taskId: String?) -> Unit,
    modifier: Modifier = Modifier,
    cardContent: @Composable (entry: PlanTimelineEntry, glowProgress: Float, dimProgress: Float) -> Unit
) {
    val gutterWidth = when (style) {
        AppUiStyle.FOCUS -> 26.dp
        AppUiStyle.OBSIDIAN -> 24.dp
        AppUiStyle.PAPER -> 22.dp
    }

    val entryIds = remember(day.entries) { day.entries.map { it.task.id } }
    val nodeCentersY = remember(day.date) { HashMap<String, Float>() }
    remember(day.date, entryIds) {
        nodeCentersY.keys.retainAll(entryIds.toSet())
    }
    var layoutVersion by remember(day.date) { mutableIntStateOf(0) }
    val centersReady = remember(entryIds, layoutVersion) {
        entryIds.isNotEmpty() && entryIds.all { it in nodeCentersY }
    }

    var hasInitialized by remember(day.date) { mutableStateOf(false) }
    var lastSettledBeaconId by remember(day.date) { mutableStateOf<String?>(null) }
    var departingTaskId by remember(day.date) { mutableStateOf<String?>(null) }
    val beaconY = remember(day.date) { Animatable(Float.NaN) }
    val transitionProgress = remember(day.date) { Animatable(1f) }

    val showPulsingOrb = day.isToday && (day.currentBeaconTaskId != null || departingTaskId != null)
    val pulseScaleState: State<Float>?
    val pulseAlphaState: State<Float>?
    if (showPulsingOrb) {
        val pulseTransition = rememberInfiniteTransition(label = "timelineBeaconPulse")
        pulseScaleState = pulseTransition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseScale"
        )
        pulseAlphaState = pulseTransition.animateFloat(
            initialValue = 0.24f,
            targetValue = 0.48f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseAlpha"
        )
    } else {
        pulseScaleState = null
        pulseAlphaState = null
    }

    LaunchedEffect(day.isToday, day.currentBeaconTaskId, entryIds, centersReady) {
        if (!centersReady || entryIds.isEmpty()) return@LaunchedEffect
        val targetId = day.currentBeaconTaskId
        if (!day.isToday) {
            beaconY.snapTo(Float.NaN)
            transitionProgress.snapTo(1f)
            departingTaskId = null
            lastSettledBeaconId = null
            hasInitialized = true
            return@LaunchedEffect
        }

        val plan = if (!hasInitialized) {
            TimelineBeaconStore.resolveTransition(
                previous = persistedPreviousSnapshot,
                todayDateIso = day.date.toString(),
                currentBeaconTaskId = targetId,
                visibleTaskIds = entryIds
            )
        } else {
            val prevId = lastSettledBeaconId
            if (prevId != null && prevId != targetId && prevId in entryIds) {
                TimelineBeaconStore.TransitionPlan(
                    fromTaskId = prevId,
                    toTaskId = targetId,
                    shouldAnimate = true
                )
            } else {
                TimelineBeaconStore.TransitionPlan(
                    fromTaskId = targetId,
                    toTaskId = targetId,
                    shouldAnimate = false
                )
            }
        }

        hasInitialized = true
        val fromId = plan.fromTaskId
        val fromY = fromId?.let { nodeCentersY[it] }
        val toY = targetId?.let { nodeCentersY[it] }

        if (plan.shouldAnimate && fromId != null && fromY != null) {
            departingTaskId = fromId
            beaconY.snapTo(fromY)
            transitionProgress.snapTo(0f)
            delay(140)
            if (targetId != null && toY != null) {
                coroutineScope {
                    launch {
                        beaconY.animateTo(
                            targetValue = toY,
                            animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing)
                        )
                    }
                    launch {
                        transitionProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing)
                        )
                    }
                }
            } else {
                transitionProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
                )
                beaconY.snapTo(Float.NaN)
            }
            departingTaskId = null
            lastSettledBeaconId = targetId
            onBeaconSettled(day.date.toString(), targetId)
        } else {
            departingTaskId = null
            transitionProgress.snapTo(1f)
            beaconY.snapTo(toY ?: Float.NaN)
            lastSettledBeaconId = targetId
            onBeaconSettled(day.date.toString(), targetId)
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.matchParentSize()) {
            @Suppress("UNUSED_EXPRESSION")
            layoutVersion
            if (entryIds.isEmpty() || !entryIds.all { it in nodeCentersY }) return@Canvas
            val railX = gutterWidth.toPx() / 2f
            val firstY = nodeCentersY[entryIds.first()] ?: return@Canvas
            val lastY = nodeCentersY[entryIds.last()] ?: return@Canvas

            if (day.entries.size >= 2 && lastY > firstY) {
                drawLine(
                    color = tokens.borderSubtle.copy(alpha = 0.85f),
                    start = Offset(railX, firstY),
                    end = Offset(railX, lastY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                if (day.isToday) {
                    val activeY = beaconY.value
                    val filledEndY = when {
                        !activeY.isNaN() -> activeY.coerceIn(firstY, lastY)
                        day.entries.all { it.isCompletedToday } -> lastY
                        else -> firstY
                    }
                    if (filledEndY > firstY + 1f) {
                        drawLine(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    tokens.success.copy(alpha = 0.65f),
                                    tokens.accentPrimary
                                ),
                                startY = firstY,
                                endY = filledEndY
                            ),
                            start = Offset(railX, firstY),
                            end = Offset(railX, filledEndY),
                            strokeWidth = 2.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            val progress = transitionProgress.value
            for (entry in day.entries) {
                val id = entry.task.id
                val cy = nodeCentersY[id] ?: continue
                val center = Offset(railX, cy)
                val isTargetCurrent = day.isToday && id == day.currentBeaconTaskId
                val isDeparting = day.isToday && id == departingTaskId

                when {
                    entry.isCompletedToday -> {
                        val emberAlpha = if (isDeparting) (1f - progress).coerceIn(0f, 1f) else 0f
                        drawCircle(
                            color = tokens.canvas,
                            radius = 5.5.dp.toPx(),
                            center = center
                        )
                        drawCircle(
                            color = tokens.success.copy(alpha = 0.55f),
                            radius = 4.2.dp.toPx(),
                            center = center
                        )
                        if (emberAlpha > 0.02f) {
                            drawCircle(
                                color = tokens.accentPrimary.copy(alpha = 0.85f * emberAlpha),
                                radius = (4.2f + 1.8f * emberAlpha).dp.toPx(),
                                center = center
                            )
                        }
                    }

                    entry.isRoutine -> {
                        val ringColor = if (isTargetCurrent) {
                            tokens.accentPrimary.copy(alpha = 0.45f + 0.55f * progress)
                        } else {
                            tokens.accentSecondary.copy(alpha = 0.72f)
                        }
                        drawCircle(
                            color = tokens.canvas,
                            radius = 4.8.dp.toPx(),
                            center = center
                        )
                        drawCircle(
                            color = ringColor,
                            radius = 4.8.dp.toPx(),
                            center = center,
                            style = Stroke(width = 1.9.dp.toPx())
                        )
                    }

                    else -> {
                        val dotColor = if (entry.task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                            tokens.danger.copy(alpha = 0.85f)
                        } else {
                            tokens.accentPrimary.copy(alpha = if (isTargetCurrent) 0.4f + 0.6f * progress else 0.68f)
                        }
                        drawCircle(
                            color = tokens.canvas,
                            radius = 5.5.dp.toPx(),
                            center = center
                        )
                        drawCircle(
                            color = dotColor,
                            radius = 4.5.dp.toPx(),
                            center = center
                        )
                    }
                }
            }

            val orbY = beaconY.value
            if (day.isToday && !orbY.isNaN() && (day.currentBeaconTaskId != null || departingTaskId != null)) {
                val orbAlpha = if (day.currentBeaconTaskId == null) (1f - progress).coerceIn(0f, 1f) else 1f
                if (orbAlpha > 0.02f) {
                    val orbCenter = Offset(railX, orbY)
                    val pulseScale = pulseScaleState?.value ?: 1f
                    val pulseAlpha = pulseAlphaState?.value ?: 0.32f
                    val haloRadius = 14.dp.toPx() * pulseScale
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                tokens.accentPrimary.copy(alpha = pulseAlpha * orbAlpha),
                                Color.Transparent
                            ),
                            center = orbCenter,
                            radius = haloRadius
                        ),
                        radius = haloRadius,
                        center = orbCenter
                    )
                    drawCircle(
                        color = tokens.accentPrimary.copy(alpha = orbAlpha),
                        radius = 6.dp.toPx(),
                        center = orbCenter
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.76f * orbAlpha),
                        radius = 2.3.dp.toPx(),
                        center = orbCenter
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            day.entries.forEach { entry ->
                val id = entry.task.id
                val participatingInTransition = departingTaskId != null &&
                    day.isToday &&
                    (id == departingTaskId || id == day.currentBeaconTaskId)
                val progress = if (participatingInTransition) transitionProgress.value else 1f
                val glowProgress = when {
                    day.isToday && id == departingTaskId -> (1f - progress).coerceIn(0f, 1f)
                    day.isToday && id == day.currentBeaconTaskId -> progress.coerceIn(0f, 1f)
                    else -> 0f
                }
                val dimProgress = when {
                    entry.isCompletedToday && day.isToday && id == departingTaskId -> progress.coerceIn(0f, 1f)
                    entry.isCompletedToday -> 1f
                    else -> 0f
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPlaced { coords ->
                            val centerY = coords.positionInParent().y + coords.size.height / 2f
                            val prev = nodeCentersY[id]
                            if (prev == null || abs(prev - centerY) > 0.5f) {
                                nodeCentersY[id] = centerY
                                layoutVersion++
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.width(gutterWidth))
                    Box(modifier = Modifier.weight(1f)) {
                        cardContent(entry, glowProgress, dimProgress)
                    }
                }
            }
        }
    }
}

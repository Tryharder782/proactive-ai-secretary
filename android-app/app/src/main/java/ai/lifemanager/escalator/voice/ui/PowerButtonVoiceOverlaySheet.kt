@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice.ui

import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.assist.ComposerAttachment
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import android.graphics.Bitmap
import android.view.View
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
fun PowerButtonVoiceOverlaySheet(
    onDismiss: () -> Unit,
    isListening: Boolean = false,
    isPaused: Boolean = false,
    manualConfirmationRequired: Boolean = false,
    dictationStatusMessage: String? = null,
    dictationErrorMessage: String? = null,
    onRetryVoice: (() -> Unit)? = null,
    onToggleVoiceInput: (() -> Unit)? = null,
    lastSubmittedPrompt: String? = null,
    textInput: String = "",
    onTextInputChange: (String) -> Unit = {},
    availableScreenshot: AttachedImagePayload? = null,
    availableScreenshotPreview: Bitmap? = null,
    attachments: List<ComposerAttachment> = emptyList(),
    screenshotStatusMessage: String? = null,
    attachmentStatusIsError: Boolean = false,
    textBusy: Boolean = false,
    textReply: String? = null,
    textToolBadge: String? = null,
    textToolFailed: Boolean = false,
    hasActiveTextSession: Boolean = false,
    isSpeakingReply: Boolean = false,
    onToggleSpeakReply: (() -> Unit)? = null,
    onTextFieldFocused: () -> Unit = {},
    onAttachCapturedScreenshot: (() -> Unit)? = null,
    onPickMedia: (() -> Unit)? = null,
    onPickFiles: (() -> Unit)? = null,
    onRemoveAttachment: (String) -> Unit = {},
    onSubmitText: () -> Unit = {},
    onCancelText: () -> Unit = {},
    onResetTextSession: () -> Unit = {},
    scrollResetKey: Any = 0L
) {
    val statusLabel = when {
        isListening -> "Слушаю…"
        isPaused -> "На паузе"
        textBusy -> "Думаю…"
        dictationErrorMessage != null -> "Микрофон"
        else -> "Ассистент"
    }

    AssistantTheme {
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val statusDotColor = when {
            isListening -> tokens.accentPrimary
            isPaused -> tokens.accentSecondary
            textBusy -> tokens.accentSecondary
            dictationErrorMessage != null -> tokens.danger
            else -> tokens.textMuted
        }
        val pillCorner = if (style == AppUiStyle.FOCUS) tokens.chipCorner else 999.dp
        val headerMinHeight = if (style == AppUiStyle.OBSIDIAN) 0.dp else 40.dp

        DraggableExpandableSheet(
            resetKey = scrollResetKey,
            onDismiss = onDismiss,
            headerContent = {
                if (style == AppUiStyle.FOCUS && (isListening || isPaused)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (isListening) tokens.accentPrimary else tokens.accentSecondary)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(pillCorner),
                        color = if (style == AppUiStyle.PAPER) tokens.surface else tokens.surfaceElevated,
                        shadowElevation = if (style == AppUiStyle.PAPER) 1.dp else 0.dp,
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        modifier = if (headerMinHeight > 0.dp) Modifier.heightIn(min = headerMinHeight) else Modifier
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = statusLabel,
                                style = if (style == AppUiStyle.FOCUS) {
                                    MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                                } else {
                                    MaterialTheme.typography.labelMedium
                                },
                                color = tokens.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Surface(
                        shape = RoundedCornerShape(pillCorner),
                        color = if (style == AppUiStyle.PAPER) tokens.surface else tokens.surfaceElevated,
                        shadowElevation = if (style == AppUiStyle.PAPER) 1.dp else 0.dp,
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        modifier = Modifier
                            .then(if (headerMinHeight > 0.dp) Modifier.heightIn(min = headerMinHeight) else Modifier)
                            .clip(RoundedCornerShape(pillCorner))
                            .clickable(role = Role.Button, onClick = onDismiss)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = null,
                                tint = tokens.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Закрыть",
                                style = MaterialTheme.typography.labelMedium,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            },
            bodyContent = { fillExpanded ->
                if (!dictationErrorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(tokens.controlCorner),
                        color = AssistantPalette.Danger.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AssistantPalette.Danger.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = dictationErrorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = AssistantPalette.Danger,
                                modifier = Modifier.weight(1f)
                            )
                            if (onRetryVoice != null && !isListening) {
                                OutlinedButton(
                                    onClick = onRetryVoice,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    border = BorderStroke(1.dp, AssistantPalette.Danger.copy(alpha = 0.45f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.Danger)
                                ) {
                                    Text("Повторить", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }

                val hasScreenshotAttached = attachments.any { it.source == ComposerAttachment.Source.SCREENSHOT }
                AssistantComposerCard(
                    text = textInput,
                    onTextChange = onTextInputChange,
                    attachments = attachments,
                    attachmentStatus = screenshotStatusMessage,
                    attachmentStatusIsError = attachmentStatusIsError,
                    busy = textBusy,
                    reply = textReply,
                    toolBadge = textToolBadge,
                    isToolError = textToolFailed,
                    hasActiveSession = hasActiveTextSession,
                    primaryAttachLabel = "Прикрепить фото или файл",
                    onFieldFocused = onTextFieldFocused,
                    onPickMedia = onPickMedia,
                    onPickFiles = onPickFiles,
                    onRemoveAttachment = onRemoveAttachment,
                    onAttachmentMenuOpened = onTextFieldFocused,
                    onSubmit = onSubmitText,
                    onCancel = onCancelText,
                    onResetSession = onResetTextSession,
                    isListening = isListening,
                    isPaused = isPaused,
                    manualConfirmationRequired = manualConfirmationRequired,
                    dictationStatus = if (dictationErrorMessage == null && (!isListening || isPaused)) {
                        dictationStatusMessage
                    } else {
                        null
                    },
                    dictationError = false,
                    onToggleVoiceInput = onToggleVoiceInput,
                    isSpeakingReply = isSpeakingReply,
                    onToggleSpeakReply = onToggleSpeakReply,
                    lastSubmittedPrompt = lastSubmittedPrompt,
                    screenChipLabel = if (availableScreenshot != null && !hasScreenshotAttached) "Спросить об экране" else null,
                    screenChipPreview = availableScreenshotPreview,
                    onAttachScreenChip = onAttachCapturedScreenshot,
                    modifier = Modifier.weight(1f, fill = fillExpanded),
                    fillAvailableHeight = fillExpanded
                )
            }
        )
    }
}

@Composable
fun DraggableExpandableSheet(
    resetKey: Any,
    onDismiss: () -> Unit,
    scrimAlpha: Float? = null,
    headerContent: @Composable () -> Unit,
    bodyContent: @Composable ColumnScope.(fillExpanded: Boolean) -> Unit
) {
    val style = LocalAppUiStyle.current
    val tokens = LocalAssistantTokens.current
    val effectiveScrimAlpha = scrimAlpha ?: tokens.scrimAlpha
    val view = LocalView.current
    val density = LocalDensity.current

    var rootHeightPx by remember { mutableIntStateOf(0) }
    var viewTopInRootPx by remember { mutableIntStateOf(0) }
    var viewBottomInRootPx by remember { mutableIntStateOf(0) }

    DisposableEffect(view) {
        val location = IntArray(2)
        fun syncBounds() {
            val root = view.rootView
            val nextRootHeight = root?.height ?: 0
            view.getLocationInWindow(location)
            val nextTop = location[1]
            val nextBottom = nextTop + view.height
            if (rootHeightPx != nextRootHeight) rootHeightPx = nextRootHeight
            if (viewTopInRootPx != nextTop) viewTopInRootPx = nextTop
            if (viewBottomInRootPx != nextBottom) viewBottomInRootPx = nextBottom
        }
        syncBounds()
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncBounds() }
        view.addOnLayoutChangeListener(listener)
        val root = view.rootView
        root?.addOnLayoutChangeListener(listener)
        onDispose {
            view.removeOnLayoutChangeListener(listener)
            root?.removeOnLayoutChangeListener(listener)
        }
    }

    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val bottomInsets = SheetExpandLogic.computeOverlayBottomInsetsPx(
        imeBottomPx = imeBottomPx,
        navBarBottomPx = navBarBottomPx,
        rootHeightPx = rootHeightPx,
        viewBottomInRootPx = viewBottomInRootPx
    )
    val topSafeInsetPx = SheetExpandLogic.computeOverlayTopInsetPx(
        statusBarTopPx = statusBarTopPx,
        viewTopInRootPx = viewTopInRootPx
    )
    val imePaddingDp = with(density) { bottomInsets.imePaddingPx.toDp() }
    val navBarPaddingDp = with(density) { bottomInsets.navBarPaddingPx.toDp() }
    val statusBarPaddingDp = with(density) { topSafeInsetPx.toDp() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = effectiveScrimAlpha))
            .padding(bottom = imePaddingDp),
        contentAlignment = Alignment.BottomCenter
    ) {
        val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)
        val availableBelowStatusBar = (maxHeight - statusBarPaddingDp).coerceAtLeast(180.dp)
        val compactMaxHeight = metrics.sheetMaxHeight.coerceAtMost(availableBelowStatusBar)
        var isExpanded by remember { mutableStateOf(false) }
        var isDragging by remember { mutableStateOf(false) }
        var dragDeltaPx by remember { mutableFloatStateOf(0f) }
        var measuredCompactHeightPx by remember { mutableFloatStateOf(0f) }

        LaunchedEffect(resetKey) {
            isExpanded = false
            isDragging = false
            dragDeltaPx = 0f
        }

        val fullHeightPx = with(density) { maxHeight.toPx() }
        val minSheetPx = with(density) { 180.dp.toPx().coerceAtMost(fullHeightPx) }
        val expandThresholdPx = with(density) { 56.dp.toPx() }
        val dismissThresholdPx = with(density) { 110.dp.toPx() }
        val flingVelocityPx = with(density) { 450.dp.toPx() }

        val topCornerRadius by animateDpAsState(
            targetValue = if (isExpanded) 0.dp else tokens.sheetTopCorner,
            animationSpec = tween(durationMillis = 200),
            label = "sheetTopCorner"
        )

        val sheetSizeModifier = when {
            isDragging -> Modifier
                .fillMaxWidth()
                .widthIn(max = metrics.maxContentWidth)
                .height(
                    with(density) {
                        SheetExpandLogic.computeDraggedHeightPx(
                            isExpanded = isExpanded,
                            compactHeightPx = measuredCompactHeightPx,
                            fullHeightPx = fullHeightPx,
                            minHeightPx = minSheetPx,
                            dragDeltaPx = dragDeltaPx
                        ).toDp()
                    }
                )
            isExpanded -> Modifier
                .fillMaxSize()
                .widthIn(max = metrics.maxContentWidth)
            else -> Modifier
                .fillMaxWidth()
                .widthIn(max = metrics.maxContentWidth)
                .heightIn(max = compactMaxHeight)
                .onSizeChanged {
                    if (!isExpanded && !isDragging) {
                        measuredCompactHeightPx = it.height.toFloat()
                    }
                }
        }

        val dragState = rememberDraggableState { delta ->
            dragDeltaPx += delta
        }
        val fillExpanded = isExpanded || isDragging

        Surface(
            modifier = sheetSizeModifier,
            shape = RoundedCornerShape(topStart = topCornerRadius, topEnd = topCornerRadius),
            color = tokens.canvas,
            shadowElevation = if (style == AppUiStyle.PAPER) 8.dp else 0.dp,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fillExpanded) Modifier.fillMaxHeight() else Modifier)
                    .then(if (isExpanded) Modifier.padding(top = statusBarPaddingDp) else Modifier)
                    .padding(bottom = navBarPaddingDp)
                    .padding(horizontal = metrics.horizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStarted = {
                                isDragging = true
                                dragDeltaPx = 0f
                            },
                            onDragStopped = { velocity ->
                                val result = SheetExpandLogic.resolveDrag(
                                    isExpanded = isExpanded,
                                    dragDeltaPx = dragDeltaPx,
                                    velocityPxPerSec = velocity,
                                    expandThresholdPx = expandThresholdPx,
                                    dismissThresholdPx = dismissThresholdPx,
                                    flingVelocityPxPerSec = flingVelocityPx
                                )
                                isDragging = false
                                dragDeltaPx = 0f
                                when (result) {
                                    SheetExpandLogic.DragResult.EXPAND -> isExpanded = true
                                    SheetExpandLogic.DragResult.COLLAPSE -> isExpanded = false
                                    SheetExpandLogic.DragResult.DISMISS -> onDismiss()
                                }
                            }
                        )
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(20.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .semantics {
                                contentDescription = if (isExpanded) "Свернуть окно" else "Развернуть на весь экран"
                            }
                            .clickable(role = Role.Button) { isExpanded = !isExpanded }
                    ) {
                        Box(
                            modifier = Modifier
                                .width(44.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(tokens.borderStrong)
                        )
                    }

                    headerContent()
                }

                bodyContent(fillExpanded)
            }
        }
    }
}

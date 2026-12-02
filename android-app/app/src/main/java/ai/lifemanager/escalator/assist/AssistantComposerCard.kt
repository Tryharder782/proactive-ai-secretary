package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.voice.VoiceDraftComposer
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun AssistantComposerCard(
    text: String,
    onTextChange: (String) -> Unit,
    attachedImage: AttachedImagePayload?,
    previewBitmap: Bitmap?,
    attachmentStatus: String?,
    busy: Boolean,
    reply: String?,
    toolBadge: String?,
    isToolError: Boolean = false,
    hasActiveSession: Boolean = false,
    studyTaskId: String? = null,
    primaryAttachLabel: String = "Прикрепить скриншот / фото",
    onFieldFocused: () -> Unit = {},
    onAttachAction: (() -> Unit)? = null,
    onClearAttachment: () -> Unit = {},
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onResetSession: (() -> Unit)? = null,
    onOpenStudySprint: ((String) -> Unit)? = null,
    isListening: Boolean = false,
    isPaused: Boolean = false,
    manualConfirmationRequired: Boolean = false,
    dictationStatus: String? = null,
    dictationError: Boolean = false,
    onToggleVoiceInput: (() -> Unit)? = null,
    isSpeakingReply: Boolean = false,
    onToggleSpeakReply: (() -> Unit)? = null,
    lastSubmittedPrompt: String? = null,
    screenChipLabel: String? = null,
    screenChipPreview: Bitmap? = null,
    onAttachScreenChip: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    fillAvailableHeight: Boolean = false
) {
    val style = LocalAppUiStyle.current
    val tokens = LocalAssistantTokens.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val canSend = !busy && (text.isNotBlank() || attachedImage != null)
    val replyScrollState = rememberScrollState()
    LaunchedEffect(reply, lastSubmittedPrompt) {
        replyScrollState.scrollTo(0)
    }
    val hasReplyCard = reply != null ||
        toolBadge != null ||
        studyTaskId != null ||
        hasActiveSession ||
        !lastSubmittedPrompt.isNullOrBlank()

    val controlSize = if (style == AppUiStyle.OBSIDIAN) 38.dp else 48.dp
    val controlShape = when (style) {
        AppUiStyle.FOCUS -> RoundedCornerShape(tokens.controlCorner)
        else -> CircleShape
    }
    val composerShape = when (style) {
        AppUiStyle.OBSIDIAN -> RoundedCornerShape(tokens.cardCorner)
        AppUiStyle.FOCUS -> RoundedCornerShape(tokens.cardCorner)
        AppUiStyle.PAPER -> RoundedCornerShape(28.dp)
    }
    val replyStripeColor = when {
        isToolError -> tokens.danger
        reply != null -> tokens.accentPrimary
        else -> tokens.borderStrong
    }
    val chipCorner = tokens.chipCorner
    val chipMinHeight = if (style == AppUiStyle.OBSIDIAN) 0.dp else 44.dp

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.fillMaxWidth()) {
        if (hasReplyCard) {
            ObsidianCard(
                borderColor = when {
                    isToolError -> AssistantPalette.Danger.copy(alpha = 0.55f)
                    reply != null -> AssistantPalette.BorderStrong
                    else -> AssistantPalette.BorderSubtle
                },
                containerColor = AssistantPalette.Surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = fillAvailableHeight)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (fillAvailableHeight) Modifier.fillMaxHeight() else Modifier)
                        .then(
                            if (style == AppUiStyle.FOCUS) {
                                Modifier.drawBehind {
                                    drawRect(
                                        color = replyStripeColor,
                                        size = Size(3.dp.toPx(), size.height)
                                    )
                                }
                            } else {
                                Modifier
                            }
                        )
                        .verticalScroll(replyScrollState)
                        .padding(
                            horizontal = if (style == AppUiStyle.PAPER) 18.dp else 14.dp,
                            vertical = if (style == AppUiStyle.PAPER) 16.dp else 14.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(if (style == AppUiStyle.PAPER) 10.dp else 8.dp)
                ) {
                    FleetingThinkingBar(active = false, flareKey = reply ?: toolBadge)
                    if (!lastSubmittedPrompt.isNullOrBlank()) {
                        when (style) {
                            AppUiStyle.FOCUS -> Text(
                                text = "ВЫ · $lastSubmittedPrompt",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = tokens.accentPrimary,
                                maxLines = if (fillAvailableHeight) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis
                            )

                            AppUiStyle.PAPER -> Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = tokens.surfaceElevated,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Вы: $lastSubmittedPrompt",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary,
                                    maxLines = if (fillAvailableHeight) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }

                            AppUiStyle.OBSIDIAN -> Text(
                                text = "Вы: $lastSubmittedPrompt",
                                style = MaterialTheme.typography.bodySmall,
                                color = AssistantPalette.TextSecondary,
                                maxLines = if (fillAvailableHeight) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (reply != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = AppIcons.Sparkle,
                                contentDescription = null,
                                tint = AssistantPalette.AccentBlue,
                                modifier = Modifier.padding(top = 3.dp).size(16.dp)
                            )
                            MarkdownText(
                                markdown = reply,
                                style = if (style == AppUiStyle.PAPER) {
                                    MaterialTheme.typography.bodyLarge
                                } else {
                                    MaterialTheme.typography.bodyMedium
                                },
                                color = AssistantPalette.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (toolBadge != null) {
                        Surface(
                            shape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 8.dp else 12.dp),
                            color = if (isToolError) {
                                AssistantPalette.Danger.copy(alpha = 0.12f)
                            } else {
                                AssistantPalette.Success.copy(alpha = 0.10f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isToolError) {
                                    AssistantPalette.Danger.copy(alpha = 0.45f)
                                } else {
                                    AssistantPalette.Success.copy(alpha = 0.35f)
                                }
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = if (isToolError) AppIcons.Close else AppIcons.Check,
                                    contentDescription = null,
                                    tint = if (isToolError) AssistantPalette.Danger else AssistantPalette.Success,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = toolBadge,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isToolError) AssistantPalette.Danger else AssistantPalette.Success
                                )
                            }
                        }
                    }
                    if ((studyTaskId != null && onOpenStudySprint != null) ||
                        (reply != null && onToggleSpeakReply != null) ||
                        (hasActiveSession && onResetSession != null && !busy)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (studyTaskId != null && onOpenStudySprint != null) {
                                OutlinedButton(
                                    onClick = { onOpenStudySprint(studyTaskId) },
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.55f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentBlue),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (style == AppUiStyle.OBSIDIAN) Modifier else Modifier.heightIn(min = 48.dp))
                                ) {
                                    Text(
                                        text = "Открыть учебный спринт",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if ((reply != null && onToggleSpeakReply != null) || (hasActiveSession && onResetSession != null && !busy)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (reply != null && onToggleSpeakReply != null) {
                                        Surface(
                                            shape = RoundedCornerShape(chipCorner),
                                            color = if (isSpeakingReply) {
                                                AssistantPalette.AccentBlue.copy(alpha = 0.16f)
                                            } else {
                                                AssistantPalette.SurfaceElevated
                                            },
                                            border = BorderStroke(
                                                1.dp,
                                                if (isSpeakingReply) {
                                                    AssistantPalette.AccentBlue.copy(alpha = 0.55f)
                                                } else {
                                                    AssistantPalette.BorderSubtle
                                                }
                                            ),
                                            modifier = Modifier
                                                .then(if (chipMinHeight > 0.dp) Modifier.heightIn(min = chipMinHeight) else Modifier)
                                                .clip(RoundedCornerShape(chipCorner))
                                                .clickable(role = Role.Button, onClick = onToggleSpeakReply)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isSpeakingReply) AppIcons.Stop else AppIcons.Volume,
                                                    contentDescription = null,
                                                    tint = if (isSpeakingReply) AssistantPalette.AccentBlue else AssistantPalette.TextSecondary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = if (isSpeakingReply) "Остановить" else "Озвучить",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (isSpeakingReply) AssistantPalette.AccentBlue else AssistantPalette.TextSecondary,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                    if (hasActiveSession && onResetSession != null && !busy) {
                                        Surface(
                                            shape = RoundedCornerShape(chipCorner),
                                            color = AssistantPalette.SurfaceElevated,
                                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                            modifier = Modifier
                                                .then(if (chipMinHeight > 0.dp) Modifier.heightIn(min = chipMinHeight) else Modifier)
                                                .clip(RoundedCornerShape(chipCorner))
                                                .clickable(role = Role.Button, onClick = onResetSession)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "Новый диалог",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = AssistantPalette.TextSecondary,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (fillAvailableHeight) {
            Spacer(modifier = Modifier.weight(1f))
        }

        if (screenChipLabel != null && attachedImage == null && onAttachScreenChip != null) {
            Surface(
                shape = RoundedCornerShape(chipCorner),
                color = AssistantPalette.SurfaceElevated,
                border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                modifier = Modifier
                    .then(if (chipMinHeight > 0.dp) Modifier.heightIn(min = chipMinHeight) else Modifier)
                    .clip(RoundedCornerShape(chipCorner))
                    .clickable(enabled = !busy, role = Role.Button, onClick = onAttachScreenChip)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    if (screenChipPreview != null) {
                        Image(
                            bitmap = screenChipPreview.asImageBitmap(),
                            contentDescription = "Скриншот экрана",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                        )
                    } else {
                        Icon(
                            imageVector = AppIcons.Sparkle,
                            contentDescription = null,
                            tint = AssistantPalette.AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = screenChipLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = AssistantPalette.TextPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Surface(
            shape = composerShape,
            color = AssistantPalette.Surface,
            shadowElevation = if (style == AppUiStyle.PAPER) 3.dp else 0.dp,
            border = BorderStroke(
                tokens.cardBorderWidth,
                when {
                    isListening -> tokens.accentPrimary.copy(alpha = 0.7f)
                    isPaused -> tokens.accentSecondary.copy(alpha = 0.65f)
                    busy -> tokens.accentSecondary.copy(alpha = 0.55f)
                    else -> tokens.borderSubtle
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (style == AppUiStyle.PAPER) 14.dp else 12.dp,
                        vertical = 10.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FleetingThinkingBar(active = busy || isListening, flareKey = reply)

                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Sparkle,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Модель готовит ответ…",
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.accentPrimary
                        )
                    }
                } else if (dictationError && !dictationStatus.isNullOrBlank()) {
                    Text(
                        text = dictationStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.danger
                    )
                } else if (isListening && manualConfirmationRequired) {
                    Text(
                        text = "Диктовка в черновик · отправка после подтверждения",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.accentPrimary
                    )
                } else if (isPaused) {
                    Text(
                        text = dictationStatus ?: VoiceDraftComposer.PAUSED_WITH_DRAFT_MESSAGE,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.accentSecondary
                    )
                } else if (!dictationStatus.isNullOrBlank()) {
                    Text(
                        text = dictationStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isListening) tokens.accentPrimary else tokens.textMuted
                    )
                }

                if (attachedImage != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Прикреплённое изображение",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        }
                        Text(
                            text = attachmentStatus ?: "Изображение прикреплено",
                            style = MaterialTheme.typography.bodySmall,
                            color = AssistantPalette.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = controlShape,
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                            modifier = Modifier
                                .size(if (style == AppUiStyle.OBSIDIAN) 30.dp else 44.dp)
                                .clip(controlShape)
                                .semantics { contentDescription = "Убрать вложение" }
                                .clickable(enabled = !busy, role = Role.Button, onClick = onClearAttachment)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = null,
                                    tint = AssistantPalette.TextSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                } else if (!attachmentStatus.isNullOrBlank()) {
                    Text(
                        text = attachmentStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = AssistantPalette.Danger
                    )
                }

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (onAttachAction != null) {
                        Surface(
                            shape = controlShape,
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                            modifier = Modifier
                                .size(controlSize)
                                .clip(controlShape)
                                .semantics { contentDescription = primaryAttachLabel }
                                .clickable(enabled = !busy, role = Role.Button, onClick = onAttachAction)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = AppIcons.ImageAttach,
                                    contentDescription = null,
                                    tint = AssistantPalette.TextSecondary,
                                    modifier = Modifier.size(if (style == AppUiStyle.OBSIDIAN) 18.dp else 20.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = controlSize, max = 120.dp)
                            .padding(vertical = if (style == AppUiStyle.OBSIDIAN) 8.dp else 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = when {
                                    isListening -> "Слушаю…"
                                    isPaused -> "На паузе — введите текст или нажмите микрофон…"
                                    else -> "Спросить или поставить задачу…"
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = when {
                                    isListening -> tokens.accentPrimary
                                    isPaused -> tokens.accentSecondary
                                    else -> tokens.textMuted
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = onTextChange,
                            enabled = !busy,
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { if (canSend) onSubmit() }),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = AssistantPalette.TextPrimary,
                                fontWeight = FontWeight.Normal
                            ),
                            cursorBrush = SolidColor(AssistantPalette.AccentBlue),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { if (it.isFocused) onFieldFocused() }
                        )
                    }

                    if (busy) {
                        Surface(
                            shape = controlShape,
                            color = AssistantPalette.SurfaceInteractive,
                            border = BorderStroke(1.dp, AssistantPalette.Danger.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .size(controlSize)
                                .clip(controlShape)
                                .semantics { contentDescription = "Остановить запрос" }
                                .clickable(role = Role.Button, onClick = onCancel)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = AppIcons.Stop,
                                    contentDescription = null,
                                    tint = AssistantPalette.Danger,
                                    modifier = Modifier.size(if (style == AppUiStyle.OBSIDIAN) 18.dp else 20.dp)
                                )
                            }
                        }
                    } else {
                        if (onToggleVoiceInput != null) {
                            val voiceContentDesc = when {
                                isListening -> "Пауза голосового ввода"
                                isPaused || text.isNotBlank() -> "Продолжить голосом"
                                else -> "Голосовой ввод"
                            }
                            Surface(
                                shape = controlShape,
                                color = if (isListening) tokens.accentPrimary else tokens.surfaceElevated,
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        isListening -> tokens.accentPrimary
                                        isPaused -> tokens.accentPrimary.copy(alpha = 0.55f)
                                        else -> tokens.borderSubtle
                                    }
                                ),
                                modifier = Modifier
                                    .size(controlSize)
                                    .clip(controlShape)
                                    .semantics {
                                        contentDescription = voiceContentDesc
                                    }
                                    .clickable(role = Role.Button) {
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        if (!isListening) {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                        }
                                        onToggleVoiceInput()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isListening) AppIcons.Pause else AppIcons.Mic,
                                        contentDescription = null,
                                        tint = when {
                                            isListening -> AssistantPalette.OnAccent
                                            isPaused -> tokens.accentPrimary
                                            else -> tokens.textPrimary
                                        },
                                        modifier = Modifier.size(if (style == AppUiStyle.OBSIDIAN) 18.dp else 20.dp)
                                    )
                                }
                            }
                        }

                        if (canSend) {
                            Surface(
                                shape = controlShape,
                                color = tokens.textPrimary,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                                modifier = Modifier
                                    .size(controlSize)
                                    .clip(controlShape)
                                    .semantics { contentDescription = "Отправить" }
                                    .clickable(role = Role.Button) {
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onSubmit()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.ArrowUp,
                                        contentDescription = null,
                                        tint = if (tokens.isDark) tokens.canvas else tokens.surface,
                                        modifier = Modifier.size(if (style == AppUiStyle.OBSIDIAN) 18.dp else 20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

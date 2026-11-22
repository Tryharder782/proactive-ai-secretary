package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.voice.DictationState
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun AssistantHomeScreen(
    setupItems: List<SetupItem>,
    coreSetupComplete: Boolean,
    textInput: String,
    onTextInputChange: (String) -> Unit,
    attachedImage: AttachedImagePayload?,
    previewBitmap: Bitmap?,
    attachmentStatus: String?,
    textBusy: Boolean,
    textReply: String?,
    textToolBadge: String?,
    textToolError: Boolean,
    hasActiveTextSession: Boolean,
    activeStudyTaskId: String?,
    dictationState: DictationState,
    lastSubmittedPrompt: String?,
    isSpeakingReply: Boolean,
    snackbarMessage: String?,
    onAttachImage: () -> Unit,
    onClearImage: () -> Unit,
    onSubmitText: () -> Unit,
    onCancelText: () -> Unit,
    onResetTextSession: () -> Unit,
    onToggleVoiceInput: () -> Unit,
    onStopDictation: () -> Unit,
    onToggleSpeakReply: () -> Unit,
    onOpenStudySprint: (String) -> Unit,
    onOpenTodayTasks: () -> Unit,
    onOpenSetup: () -> Unit,
    onSnackbarConsumed: () -> Unit
) {
    val missingCount = setupItems.count { it.status != SetupItem.Status.GRANTED }
    val hasTextPanel = textReply != null ||
        textToolBadge != null ||
        activeStudyTaskId != null ||
        hasActiveTextSession ||
        textBusy ||
        !lastSubmittedPrompt.isNullOrBlank()

    AssistantTheme {
        Surface(
            color = AssistantPalette.Canvas,
            modifier = Modifier.fillMaxSize()
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = metrics.maxContentWidth)
                        .padding(
                            horizontal = metrics.horizontalPadding,
                            vertical = metrics.verticalPadding
                        ),
                    verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Секретарь",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = AssistantPalette.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = AppIcons.Sparkle,
                                    contentDescription = null,
                                    tint = AssistantPalette.AccentBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "Личный план и фокус",
                                style = MaterialTheme.typography.bodySmall,
                                color = AssistantPalette.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NavCircleIcon(
                                icon = AppIcons.Tasks,
                                label = "Задачи",
                                onClick = onOpenTodayTasks
                            )
                            NavCircleIcon(
                                icon = AppIcons.Settings,
                                label = "Настройки",
                                showAttentionDot = !coreSetupComplete,
                                onClick = onOpenSetup
                            )
                        }
                    }

                    if (!coreSetupComplete) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = AssistantPalette.Warning.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, AssistantPalette.Warning.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button, onClick = onOpenSetup)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "Базовые разрешения не завершены ($missingCount)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AssistantPalette.Warning,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Нужны для напоминаний поверх экрана и микрофона",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "Открыть",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AssistantPalette.Warning,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (!hasTextPanel) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 24.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Sparkle,
                                    contentDescription = null,
                                    tint = AssistantPalette.AccentBlue,
                                    modifier = Modifier.size(28.dp)
                                )
                                Text(
                                    text = "Чем помочь?",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = AssistantPalette.TextPrimary,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Нажмите на микрофон или напишите сообщение",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextMuted,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    snackbarMessage?.let { info ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = info,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = AssistantPalette.SurfaceInteractive,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .semantics { contentDescription = "Скрыть" }
                                        .clickable(role = Role.Button, onClick = onSnackbarConsumed)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = AppIcons.Close,
                                            contentDescription = null,
                                            tint = AssistantPalette.TextSecondary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AssistantComposerCard(
                        text = textInput,
                        onTextChange = onTextInputChange,
                        attachedImage = attachedImage,
                        previewBitmap = previewBitmap,
                        attachmentStatus = attachmentStatus,
                        busy = textBusy,
                        reply = textReply,
                        toolBadge = textToolBadge,
                        isToolError = textToolError,
                        hasActiveSession = hasActiveTextSession,
                        studyTaskId = activeStudyTaskId,
                        primaryAttachLabel = "Фото / скриншот",
                        onFieldFocused = onStopDictation,
                        onAttachAction = onAttachImage,
                        onClearAttachment = onClearImage,
                        onSubmit = onSubmitText,
                        onCancel = onCancelText,
                        onResetSession = onResetTextSession,
                        onOpenStudySprint = onOpenStudySprint,
                        isListening = dictationState.isListening,
                        dictationStatus = if (dictationState.isListening) "Слушаю…" else dictationState.message,
                        dictationError = dictationState.phase == DictationState.Phase.ERROR,
                        onToggleVoiceInput = onToggleVoiceInput,
                        isSpeakingReply = isSpeakingReply,
                        onToggleSpeakReply = onToggleSpeakReply,
                        lastSubmittedPrompt = lastSubmittedPrompt,
                        modifier = if (hasTextPanel) Modifier.weight(1f) else Modifier,
                        fillAvailableHeight = hasTextPanel
                    )
                }
            }
        }
    }
}

@Composable
private fun NavCircleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    showAttentionDot: Boolean = false,
    onClick: () -> Unit
) {
    Box(modifier = Modifier.size(40.dp)) {
        Surface(
            shape = CircleShape,
            color = AssistantPalette.Surface,
            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .semantics { contentDescription = label }
                .clickable(role = Role.Button, onClick = onClick)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AssistantPalette.TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (showAttentionDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(AssistantPalette.Warning)
            )
        }
    }
}

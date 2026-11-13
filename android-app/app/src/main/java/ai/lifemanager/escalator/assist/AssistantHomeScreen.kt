package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.live.VoiceTurnStage
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.ui.theme.TurnStagePill
import ai.lifemanager.escalator.ui.theme.VoiceStatusOrb
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    voiceState: LiveConnectionState,
    voiceTranscript: String,
    voiceRecognizedPhrase: String?,
    voiceToolBadge: String?,
    voiceToolFailed: Boolean,
    voiceStudyTaskId: String?,
    snackbarMessage: String?,
    onAttachImage: () -> Unit,
    onClearImage: () -> Unit,
    onSubmitText: () -> Unit,
    onCancelText: () -> Unit,
    onResetTextSession: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onFinishVoiceTurn: (() -> Unit)?,
    onResumeVoiceTurn: (() -> Unit)?,
    onOpenStudySprint: (String) -> Unit,
    onOpenTodayTasks: () -> Unit,
    onOpenMaterials: () -> Unit,
    onOpenSetup: () -> Unit,
    onSnackbarConsumed: () -> Unit
) {
    val missingCount = setupItems.count { it.status != SetupItem.Status.GRANTED }
    val scroll = rememberScrollState()
    val voiceStage = voiceState.stage
    val hasVoiceActivity = voiceState.isRunning ||
        voiceState.phase == LiveConnectionState.Phase.ERROR ||
        voiceRecognizedPhrase != null ||
        voiceToolBadge != null ||
        onFinishVoiceTurn != null ||
        onResumeVoiceTurn != null ||
        voiceStudyTaskId != null
    val hasTextPanel = textReply != null || textToolBadge != null || activeStudyTaskId != null || hasActiveTextSession || textBusy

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
                                icon = AppIcons.Notes,
                                label = "Конспекты",
                                onClick = onOpenMaterials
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

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        val stageMinHeight = maxHeight
                        val idleCenter = !hasVoiceActivity && !hasTextPanel

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = stageMinHeight)
                                .verticalScroll(scroll),
                            verticalArrangement = if (idleCenter) {
                                Arrangement.Center
                            } else {
                                Arrangement.spacedBy(metrics.sectionGap, Alignment.CenterVertically)
                            },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ObsidianCard(
                                borderColor = when {
                                    voiceStage == VoiceTurnStage.ERROR -> AssistantPalette.Danger.copy(alpha = 0.55f)
                                    voiceStage.isModelProcessing -> AssistantPalette.AccentIris.copy(alpha = 0.55f)
                                    voiceState.isRunning -> AssistantPalette.BorderStrong
                                    else -> AssistantPalette.BorderSubtle
                                },
                                containerColor = if (hasVoiceActivity) {
                                    AssistantPalette.Surface
                                } else {
                                    AssistantPalette.Canvas
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            Brush.radialGradient(
                                                colors = listOf(
                                                    if (voiceStage.isModelProcessing) {
                                                        AssistantPalette.AccentIris.copy(alpha = 0.14f)
                                                    } else {
                                                        AssistantPalette.AccentBlue.copy(alpha = 0.08f)
                                                    },
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(
                                                horizontal = 18.dp,
                                                vertical = if (metrics.isTall && !hasVoiceActivity) 28.dp else 18.dp
                                            ),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(if (metrics.isTall) 16.dp else 12.dp)
                                    ) {
                                        FleetingThinkingBar(
                                            active = voiceStage.isModelProcessing,
                                            flareKey = voiceToolBadge ?: voiceTranscript.takeIf { it.isNotBlank() }
                                        )

                                        VoiceStatusOrb(
                                            stage = voiceStage,
                                            size = if (hasTextPanel && !hasVoiceActivity) 78.dp else metrics.orbSize,
                                            onClick = { if (voiceState.isRunning) onStopVoice() else onStartVoice() }
                                        )

                                        TurnStagePill(
                                            stage = voiceStage,
                                            fallbackLabel = if (voiceState.phase == LiveConnectionState.Phase.ERROR) {
                                                voiceState.message
                                            } else {
                                                "Нажмите на сферу и говорите"
                                            }
                                        )

                                        if (voiceState.isRunning || voiceState.phase == LiveConnectionState.Phase.ERROR) {
                                            Text(
                                                text = voiceTranscript.ifBlank { voiceState.message },
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (voiceState.phase == LiveConnectionState.Phase.ERROR) {
                                                    AssistantPalette.Danger
                                                } else {
                                                    AssistantPalette.TextPrimary
                                                },
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        voiceRecognizedPhrase?.let { phrase ->
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = AssistantPalette.SurfaceElevated,
                                                border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "Распознано: $phrase",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = AssistantPalette.TextSecondary,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }

                                        voiceToolBadge?.let { badge ->
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (voiceToolFailed) {
                                                    AssistantPalette.Danger.copy(alpha = 0.12f)
                                                } else {
                                                    AssistantPalette.Success.copy(alpha = 0.10f)
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (voiceToolFailed) {
                                                        AssistantPalette.Danger.copy(alpha = 0.45f)
                                                    } else {
                                                        AssistantPalette.Success.copy(alpha = 0.35f)
                                                    }
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (voiceToolFailed) AppIcons.Close else AppIcons.Check,
                                                        contentDescription = null,
                                                        tint = if (voiceToolFailed) AssistantPalette.Danger else AssistantPalette.Success,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = badge,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = if (voiceToolFailed) AssistantPalette.Danger else AssistantPalette.Success
                                                    )
                                                }
                                            }
                                        }

                                        if (onFinishVoiceTurn != null || onResumeVoiceTurn != null || voiceStudyTaskId != null) {
                                            Column(
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                if (onFinishVoiceTurn != null) {
                                                    Button(
                                                        onClick = onFinishVoiceTurn,
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = AssistantPalette.AccentBlue,
                                                            contentColor = AssistantPalette.Canvas
                                                        ),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text("Сказал — ответить", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                } else if (onResumeVoiceTurn != null) {
                                                    OutlinedButton(
                                                        onClick = onResumeTurnSafe(onResumeVoiceTurn),
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                                        border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.6f)),
                                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentBlue),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text("Говорить дальше", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                }
                                                voiceStudyTaskId?.let { taskId ->
                                                    OutlinedButton(
                                                        onClick = { onOpenStudySprint(taskId) },
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                                        border = BorderStroke(1.dp, AssistantPalette.AccentIris.copy(alpha = 0.55f)),
                                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentIris),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text("Открыть учебный спринт", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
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
                        onFieldFocused = { if (voiceState.isRunning) onStopVoice() },
                        onAttachAction = onAttachImage,
                        onClearAttachment = onClearImage,
                        onSubmit = onSubmitText,
                        onCancel = onCancelText,
                        onResetSession = onResetTextSession,
                        onOpenStudySprint = onOpenStudySprint
                    )
                }
            }
        }
    }
}

private fun onResumeTurnSafe(block: () -> Unit): () -> Unit = block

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

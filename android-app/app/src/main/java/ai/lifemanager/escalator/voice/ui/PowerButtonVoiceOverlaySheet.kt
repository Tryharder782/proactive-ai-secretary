@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice.ui

import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.live.VoiceTurnStage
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun PowerButtonVoiceOverlaySheet(
    transcript: String,
    lastToolBadge: String?,
    onDismiss: () -> Unit,
    connectionMessage: String? = null,
    toolFailed: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onFinishTurn: (() -> Unit)? = null,
    onOpenStudySprint: (() -> Unit)? = null,
    recognizedPhrase: String? = null,
    onResumeTurn: (() -> Unit)? = null,
    textInput: String = "",
    onTextInputChange: (String) -> Unit = {},
    availableScreenshot: AttachedImagePayload? = null,
    availableScreenshotPreview: Bitmap? = null,
    attachedScreenshot: AttachedImagePayload? = null,
    attachedScreenshotPreview: Bitmap? = null,
    screenshotStatusMessage: String? = null,
    textBusy: Boolean = false,
    textReply: String? = null,
    textToolBadge: String? = null,
    textToolFailed: Boolean = false,
    hasActiveTextSession: Boolean = false,
    onTextFieldFocused: () -> Unit = {},
    onAttachCapturedScreenshot: (() -> Unit)? = null,
    onClearAttachedScreenshot: () -> Unit = {},
    onSubmitText: () -> Unit = {},
    onCancelText: () -> Unit = {},
    onResetTextSession: () -> Unit = {},
    scrollResetKey: Any = 0L,
    isVoiceActive: Boolean = false,
    voiceTurnStage: VoiceTurnStage = if (isVoiceActive) VoiceTurnStage.LISTENING else VoiceTurnStage.IDLE
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(scrollResetKey) {
        scrollState.scrollTo(0)
    }

    val effectiveStage = if (!isVoiceActive && voiceTurnStage == VoiceTurnStage.IDLE && onRetry != null) {
        VoiceTurnStage.ERROR
    } else {
        voiceTurnStage
    }

    AssistantTheme {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .imePadding(),
            contentAlignment = Alignment.BottomCenter
        ) {
            val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = metrics.maxContentWidth)
                    .navigationBarsPadding(),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = AssistantPalette.Canvas,
                border = BorderStroke(1.dp, AssistantPalette.BorderSubtle)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = metrics.sheetMaxHeight)
                        .verticalScroll(scrollState)
                        .padding(horizontal = metrics.horizontalPadding, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(36.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(AssistantPalette.BorderStrong)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TurnStagePill(
                            stage = effectiveStage,
                            fallbackLabel = connectionMessage ?: "Голосовой режим",
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(role = Role.Button, onClick = onDismiss)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = null,
                                    tint = AssistantPalette.TextSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Закрыть оверлей",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AssistantPalette.TextSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    ObsidianCard(
                        borderColor = if (effectiveStage.isModelProcessing) {
                            AssistantPalette.AccentIris.copy(alpha = 0.55f)
                        } else {
                            AssistantPalette.BorderSubtle
                        }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            FleetingThinkingBar(
                                active = effectiveStage.isModelProcessing,
                                flareKey = lastToolBadge ?: transcript
                            )

                            VoiceStatusOrb(
                                stage = effectiveStage,
                                size = metrics.overlayOrbSize,
                                onClick = {
                                    when {
                                        onFinishTurn != null -> onFinishTurn()
                                        onResumeTurn != null -> onResumeTurn()
                                        onRetry != null -> onRetry()
                                    }
                                }
                            )

                            Text(
                                text = transcript,
                                style = MaterialTheme.typography.bodyLarge,
                                color = AssistantPalette.TextPrimary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (!connectionMessage.isNullOrBlank() && connectionMessage != transcript) {
                                Text(
                                    text = connectionMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextMuted,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            recognizedPhrase?.let { phrase ->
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
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            lastToolBadge?.let { badge ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (toolFailed) {
                                        AssistantPalette.Danger.copy(alpha = 0.12f)
                                    } else {
                                        AssistantPalette.Success.copy(alpha = 0.10f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (toolFailed) {
                                            AssistantPalette.Danger.copy(alpha = 0.45f)
                                        } else {
                                            AssistantPalette.Success.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (toolFailed) AssistantPalette.Danger else AssistantPalette.Success,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }

                            if (onFinishTurn != null || onResumeTurn != null || (onRetry != null && !isVoiceActive)) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (onFinishTurn != null) {
                                        Button(
                                            onClick = onFinishTurn,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = AssistantPalette.AccentBlue,
                                                contentColor = AssistantPalette.Canvas
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Сказал — ответить сейчас",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    } else if (onResumeTurn != null) {
                                        OutlinedButton(
                                            onClick = onResumeTurn,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.6f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentBlue),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Говорить дальше",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (onRetry != null && !isVoiceActive) {
                                        Button(
                                            onClick = onRetry,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = AssistantPalette.SurfaceInteractive,
                                                contentColor = AssistantPalette.TextPrimary
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Подключиться снова",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }

                            onOpenStudySprint?.let { openSprint ->
                                OutlinedButton(
                                    onClick = openSprint,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    border = BorderStroke(1.dp, AssistantPalette.AccentIris.copy(alpha = 0.55f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentIris),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Открыть учебный спринт", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    if (availableScreenshot != null && attachedScreenshot == null) {
                        ObsidianCard(containerColor = AssistantPalette.SurfaceElevated) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth().padding(10.dp)
                            ) {
                                availableScreenshotPreview?.let { bitmap ->
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = "Скриншот открытого экрана",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                }
                                Text(
                                    text = "Скриншот экрана",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (onAttachCapturedScreenshot != null) {
                                    OutlinedButton(
                                        onClick = onAttachCapturedScreenshot,
                                        enabled = !textBusy,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("Прикрепить", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }

                    AssistantComposerCard(
                        text = textInput,
                        onTextChange = onTextInputChange,
                        attachedImage = attachedScreenshot,
                        previewBitmap = attachedScreenshotPreview,
                        attachmentStatus = screenshotStatusMessage,
                        busy = textBusy,
                        reply = textReply,
                        toolBadge = textToolBadge,
                        isToolError = textToolFailed,
                        hasActiveSession = hasActiveTextSession,
                        primaryAttachLabel = "Прикрепить скриншот экрана",
                        onFieldFocused = onTextFieldFocused,
                        onAttachAction = if (availableScreenshot != null && attachedScreenshot == null) {
                            onAttachCapturedScreenshot
                        } else {
                            null
                        },
                        onClearAttachment = onClearAttachedScreenshot,
                        onSubmit = onSubmitText,
                        onCancel = onCancelText,
                        onResetSession = onResetTextSession
                    )
                }
            }
        }
    }
}

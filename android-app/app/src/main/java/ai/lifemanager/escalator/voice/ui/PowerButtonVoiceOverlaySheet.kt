@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice.ui

import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AttachedImagePayload
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
fun PowerButtonVoiceOverlaySheet(
    onDismiss: () -> Unit,
    isListening: Boolean = false,
    dictationStatusMessage: String? = null,
    dictationErrorMessage: String? = null,
    onRetryVoice: (() -> Unit)? = null,
    onToggleVoiceInput: (() -> Unit)? = null,
    lastSubmittedPrompt: String? = null,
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
    isSpeakingReply: Boolean = false,
    onToggleSpeakReply: (() -> Unit)? = null,
    onTextFieldFocused: () -> Unit = {},
    onAttachCapturedScreenshot: (() -> Unit)? = null,
    onClearAttachedScreenshot: () -> Unit = {},
    onSubmitText: () -> Unit = {},
    onCancelText: () -> Unit = {},
    onResetTextSession: () -> Unit = {},
    scrollResetKey: Any = 0L
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(scrollResetKey) {
        scrollState.scrollTo(0)
    }

    val statusLabel = when {
        isListening -> "Слушаю…"
        textBusy -> "Думаю…"
        dictationErrorMessage != null -> "Микрофон"
        else -> "Ассистент"
    }
    val statusDotColor = when {
        isListening -> AssistantPalette.AccentBlue
        textBusy -> AssistantPalette.AccentIris
        dictationErrorMessage != null -> AssistantPalette.Danger
        else -> AssistantPalette.TextMuted
    }

    AssistantTheme {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f))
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
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle)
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
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AssistantPalette.TextPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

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
                                    text = "Закрыть",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = AssistantPalette.TextSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (!dictationErrorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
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
                        primaryAttachLabel = "Спросить об экране",
                        onFieldFocused = onTextFieldFocused,
                        onAttachAction = null,
                        onClearAttachment = onClearAttachedScreenshot,
                        onSubmit = onSubmitText,
                        onCancel = onCancelText,
                        onResetSession = onResetTextSession,
                        isListening = isListening,
                        dictationStatus = if (!isListening && dictationErrorMessage == null) dictationStatusMessage else null,
                        dictationError = false,
                        onToggleVoiceInput = onToggleVoiceInput,
                        isSpeakingReply = isSpeakingReply,
                        onToggleSpeakReply = onToggleSpeakReply,
                        lastSubmittedPrompt = lastSubmittedPrompt,
                        screenChipLabel = if (availableScreenshot != null && attachedScreenshot == null) "Спросить об экране" else null,
                        screenChipPreview = availableScreenshotPreview,
                        onAttachScreenChip = onAttachCapturedScreenshot
                    )
                }
            }
        }
    }
}

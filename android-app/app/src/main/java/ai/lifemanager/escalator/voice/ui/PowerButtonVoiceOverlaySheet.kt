@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.voice.ui

import ai.lifemanager.escalator.assist.AssistantComposerCard
import ai.lifemanager.escalator.assist.AttachedImagePayload
import android.graphics.Bitmap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    isVoiceActive: Boolean = false
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(scrollResetKey) {
        scrollState.scrollTo(0)
    }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "micPulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .imePadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF121318),
            tonalElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .then(if (isVoiceActive) Modifier.scale(pulseScale) else Modifier)
                            .background(
                                if (isVoiceActive) Color(0xFFFF3B30) else Color(0xFF64748B),
                                CircleShape
                            )
                    )
                    Text(
                        text = "АССИСТЕНТ",
                        color = Color(0xFF8E929F),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                connectionMessage?.let { Text(it, color = Color(0xFFCBD5E1), fontSize = 13.sp) }

                if (!recognizedPhrase.isNullOrBlank() && transcript != "Вы: $recognizedPhrase") {
                    Text(
                        "Распознано: $recognizedPhrase",
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }

                Text(
                    text = transcript,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )

                if (lastToolBadge != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = Color(0xFF1E2D24),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = lastToolBadge,
                            color = if (toolFailed) Color(0xFFFCA5A5) else Color(0xFF4ADE80),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                onOpenStudySprint?.let { openStudy ->
                    Button(onClick = openStudy, modifier = Modifier.fillMaxWidth()) {
                        Text("Открыть учебный спринт")
                    }
                }

                onFinishTurn?.let { finishTurn ->
                    Button(onClick = finishTurn, modifier = Modifier.fillMaxWidth()) {
                        Text("Сказал — ответить сейчас")
                    }
                }

                onRetry?.let { retry ->
                    OutlinedButton(onClick = retry, modifier = Modifier.fillMaxWidth()) {
                        Text("Подключиться снова", color = Color.White)
                    }
                }

                onResumeTurn?.let { resume ->
                    Button(onClick = resume, modifier = Modifier.fillMaxWidth()) { Text("Говорить дальше") }
                }

                if (attachedScreenshot == null && availableScreenshot != null && availableScreenshotPreview != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFF1B1E28),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                bitmap = availableScreenshotPreview.asImageBitmap(),
                                contentDescription = "Доступный снимок экрана",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Доступен скриншот экрана", color = Color.White, fontSize = 13.sp)
                                Text(
                                    "${availableScreenshot.width}x${availableScreenshot.height}",
                                    color = Color(0xFF8E929F),
                                    fontSize = 11.sp
                                )
                            }
                            if (onAttachCapturedScreenshot != null) {
                                TextButton(onClick = onAttachCapturedScreenshot, enabled = !textBusy) {
                                    Text("Прикрепить")
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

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
                    onFieldFocused = onTextFieldFocused,
                    onAttachAction = null,
                    primaryAttachLabel = "Прикрепить скриншот",
                    onClearAttachment = onClearAttachedScreenshot,
                    onSubmit = onSubmitText,
                    onCancel = onCancelText,
                    onResetSession = onResetTextSession
                )

                Spacer(modifier = Modifier.height(8.dp))

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Закрыть оверлей")
                }
            }
        }
    }
}

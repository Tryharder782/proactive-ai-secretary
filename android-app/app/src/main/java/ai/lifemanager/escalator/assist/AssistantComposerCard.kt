package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
    onOpenStudySprint: ((String) -> Unit)? = null
) {
    val canSend = !busy && (text.isNotBlank() || attachedImage != null)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        if (reply != null || toolBadge != null || studyTaskId != null || hasActiveSession) {
            ObsidianCard(
                borderColor = when {
                    isToolError -> AssistantPalette.Danger.copy(alpha = 0.55f)
                    reply != null -> AssistantPalette.BorderStrong
                    else -> AssistantPalette.BorderSubtle
                },
                containerColor = AssistantPalette.Surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FleetingThinkingBar(active = false, flareKey = reply ?: toolBadge)
                    if (reply != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = AppIcons.Sparkle,
                                contentDescription = null,
                                tint = AssistantPalette.AccentBlue,
                                modifier = Modifier.padding(top = 2.dp).size(16.dp)
                            )
                            MarkdownText(
                                markdown = reply,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AssistantPalette.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    if (toolBadge != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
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
                    if (studyTaskId != null && onOpenStudySprint != null || (hasActiveSession && onResetSession != null && !busy)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (studyTaskId != null && onOpenStudySprint != null) {
                                OutlinedButton(
                                    onClick = { onOpenStudySprint(studyTaskId) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.55f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AssistantPalette.AccentBlue),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Открыть учебный спринт",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (hasActiveSession && onResetSession != null && !busy) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = AssistantPalette.SurfaceElevated,
                                    border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable(role = Role.Button, onClick = onResetSession)
                                ) {
                                    Text(
                                        text = "Новый диалог",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AssistantPalette.TextSecondary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ObsidianCard(
            borderColor = if (busy) AssistantPalette.AccentIris.copy(alpha = 0.55f) else AssistantPalette.BorderSubtle,
            containerColor = AssistantPalette.Surface
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FleetingThinkingBar(active = busy, flareKey = reply)

                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Sparkle,
                            contentDescription = null,
                            tint = AssistantPalette.AccentBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Модель готовит ответ…",
                            style = MaterialTheme.typography.labelLarge,
                            color = AssistantPalette.AccentBlue
                        )
                    }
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
                            shape = CircleShape,
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .semantics { contentDescription = "Убрать вложение" }
                                .clickable(enabled = !busy, role = Role.Button, onClick = onClearAttachment)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = null,
                                    tint = AssistantPalette.TextSecondary,
                                    modifier = Modifier.size(14.dp)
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (onAttachAction != null) {
                        Surface(
                            shape = CircleShape,
                            color = AssistantPalette.SurfaceElevated,
                            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .semantics { contentDescription = primaryAttachLabel }
                                .clickable(enabled = !busy, role = Role.Button, onClick = onAttachAction)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = AppIcons.ImageAttach,
                                    contentDescription = null,
                                    tint = AssistantPalette.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp, max = 120.dp)
                            .padding(vertical = 8.dp)
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = "Спросить или поставить задачу…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = AssistantPalette.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = onTextChange,
                            enabled = !busy,
                            maxLines = 4,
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

                    Surface(
                        shape = CircleShape,
                        color = when {
                            busy -> AssistantPalette.SurfaceInteractive
                            canSend -> AssistantPalette.TextPrimary
                            else -> AssistantPalette.SurfaceElevated
                        },
                        border = BorderStroke(
                            1.dp,
                            if (busy) AssistantPalette.Danger.copy(alpha = 0.55f) else AssistantPalette.BorderSubtle
                        ),
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = if (busy) "Остановить запрос" else "Отправить"
                            }
                            .clickable(
                                enabled = busy || canSend,
                                role = Role.Button,
                                onClick = if (busy) onCancel else onSubmit
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (busy) AppIcons.Stop else AppIcons.ArrowUp,
                                contentDescription = null,
                                tint = when {
                                    busy -> AssistantPalette.Danger
                                    canSend -> AssistantPalette.Canvas
                                    else -> AssistantPalette.TextMuted
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

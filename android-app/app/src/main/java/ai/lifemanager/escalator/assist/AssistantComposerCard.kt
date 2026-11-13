package ai.lifemanager.escalator.assist

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            label = { Text("Вопрос или команда текстом") },
            placeholder = { Text("Например: поставь таймер, разбери скриншот или какая погода") },
            minLines = 2,
            maxLines = 5,
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { if (it.isFocused) onFieldFocused() }
        )

        if (previewBitmap != null && attachedImage != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = "Прикреплённое изображение",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${attachedImage.width}x${attachedImage.height} · ${attachedImage.byteCount / 1024} КБ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = onClearAttachment, enabled = !busy) {
                            Text("Убрать")
                        }
                    }
                }
            }
        }

        if (!attachmentStatus.isNullOrBlank()) {
            Text(
                text = attachmentStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (attachedImage != null) MaterialTheme.colorScheme.primary else Color(0xFFFCA5A5)
            )
        }

        if (busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (onAttachAction != null) {
                OutlinedButton(
                    onClick = onAttachAction,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(primaryAttachLabel)
                }
            }
            if (busy) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Отмена")
                }
            } else {
                Button(
                    onClick = onSubmit,
                    enabled = text.isNotBlank() || attachedImage != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Отправить")
                }
            }
        }

        if (hasActiveSession && onResetSession != null && !busy) {
            TextButton(onClick = onResetSession) {
                Text("Начать новый запрос")
            }
        }

        if (!reply.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(reply, style = MaterialTheme.typography.bodyMedium)
                    if (!toolBadge.isNullOrBlank()) {
                        Text(
                            text = toolBadge,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isToolError) Color(0xFFFCA5A5) else Color(0xFF4ADE80)
                        )
                    }
                    if (studyTaskId != null && onOpenStudySprint != null) {
                        Button(onClick = { onOpenStudySprint(studyTaskId) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Открыть учебный спринт")
                        }
                    }
                }
            }
        }
    }
}

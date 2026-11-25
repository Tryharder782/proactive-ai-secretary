package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shared P-39 completion confirmation dialog for deadline and sustained tasks. */
@Composable
fun TaskCompletionConfirmDialog(
    task: TodayTaskItem,
    busy: Boolean,
    completionNote: String,
    onCompletionNoteChange: (String) -> Unit,
    onConfirmComplete: (String?) -> Unit,
    onStartTask: ((TodayTaskItem) -> Unit)?,
    onDismiss: () -> Unit
) {
    val hasDeadline = task.deadlineLocalIso != null
    val canStartFirst = onStartTask != null &&
        task.status != "in_progress" &&
        (hasDeadline || task.durationMin >= 20)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AssistantPalette.SurfaceElevated,
        titleContentColor = AssistantPalette.TextPrimary,
        textContentColor = AssistantPalette.TextSecondary,
        title = {
            Text(
                if (hasDeadline) "Точно выполнено и сдано к дедлайну?"
                else "Задача действительно завершена?"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = buildString {
                        append("«${task.title}»")
                        task.deadlineLocalIso?.let {
                            val label = TaskOverviewOrganizer.formatDeadlineTag(it, null) ?: it
                            append("\nДедлайн: $label")
                        }
                        if (task.status != "in_progress") {
                            append("\nОценка по времени: ${TaskOverviewOrganizer.formatDuration(task.durationMin)}")
                        }
                    }
                )
                OutlinedTextField(
                    value = completionNote,
                    onValueChange = { onCompletionNoteChange(it.take(160)) },
                    singleLine = true,
                    placeholder = { Text("Что сделано / где сдано (необязательно)") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val note = completionNote.trim().takeIf { it.isNotEmpty() }
                    onConfirmComplete(note)
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AssistantPalette.Success,
                    contentColor = AssistantPalette.OnSuccess
                )
            ) {
                Text("Да, выполнено")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canStartFirst) {
                    TextButton(
                        onClick = { onStartTask?.invoke(task) },
                        enabled = !busy
                    ) {
                        Text("Начать сейчас")
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy
                ) {
                    Text("Отмена")
                }
            }
        }
    )
}

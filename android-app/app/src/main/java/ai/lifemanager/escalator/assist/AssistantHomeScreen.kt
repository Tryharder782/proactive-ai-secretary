package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.live.LiveConnectionState
import ai.lifemanager.escalator.onboarding.SetupItem
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    onOpenSetup: () -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage) { snackbarMessage?.let { snackbar.showSnackbar(it) } }
    val missingCount = setupItems.count { it.status == SetupItem.Status.NEEDS_ACTION }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Ассистент-секретарь", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Спрашивайте текстом, прикрепляйте скриншоты, запускайте голос и управляйте планами.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(onClick = onOpenTodayTasks, modifier = Modifier.weight(1f)) {
                                Text("Задачи")
                            }
                            OutlinedButton(onClick = onOpenMaterials, modifier = Modifier.weight(1f)) {
                                Text("Конспекты")
                            }
                            OutlinedButton(onClick = onOpenSetup, modifier = Modifier.weight(1f)) {
                                Text(if (missingCount > 0) "Доступы ($missingCount)" else "Настройки")
                            }
                        }
                    }
                }

                if (!coreSetupComplete || missingCount > 0) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (!coreSetupComplete) {
                                        "Некоторые основные разрешения ещё не выданы."
                                    } else {
                                        "Есть необязательные рекомендации по системе ($missingCount)."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onOpenSetup) {
                                    Text("Настроить")
                                }
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Текст и скриншоты", style = MaterialTheme.typography.titleLarge)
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

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Голосовой разговор (Live)", style = MaterialTheme.typography.titleLarge)
                            Text(
                                voiceState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!voiceRecognizedPhrase.isNullOrBlank()) {
                                Text("Распознано: $voiceRecognizedPhrase", style = MaterialTheme.typography.bodySmall)
                            }
                            if (voiceTranscript.isNotBlank() && voiceState.isRunning) {
                                Text(voiceTranscript, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (!voiceToolBadge.isNullOrBlank()) {
                                Text(
                                    voiceToolBadge,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (voiceToolFailed) Color(0xFFFCA5A5) else Color(0xFF4ADE80)
                                )
                            }
                            if (voiceStudyTaskId != null) {
                                Button(
                                    onClick = { onOpenStudySprint(voiceStudyTaskId) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Открыть учебный спринт")
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (voiceState.isRunning) {
                                    OutlinedButton(onClick = onStopVoice, modifier = Modifier.weight(1f)) {
                                        Text("Остановить")
                                    }
                                    onFinishVoiceTurn?.let { finishTurn ->
                                        Button(onClick = finishTurn, modifier = Modifier.weight(1f)) {
                                            Text("Ответить сейчас")
                                        }
                                    }
                                    onResumeVoiceTurn?.let { resumeTurn ->
                                        Button(onClick = resumeTurn, modifier = Modifier.weight(1f)) {
                                            Text("Говорить дальше")
                                        }
                                    }
                                } else {
                                    Button(onClick = onStartVoice, modifier = Modifier.fillMaxWidth()) {
                                        Text("Говорить с ассистентом")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

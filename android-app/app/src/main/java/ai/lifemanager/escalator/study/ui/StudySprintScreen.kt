package ai.lifemanager.escalator.study.ui

import ai.lifemanager.escalator.study.StudySprintState
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun StudySprintScreen(
    state: StudySprintState,
    onEdit: (String) -> Unit,
    onSend: () -> Unit,
    onDictate: () -> Unit,
    onFinish: () -> Unit,
    onCloseConfirmed: () -> Unit,
    onRecover: () -> Unit = {}
) {
    val session = state.session ?: return
    val context = LocalContext.current
    var remainingMs by remember(state.deadlineElapsedMs) { mutableLongStateOf(0) }
    LaunchedEffect(state.deadlineElapsedMs, state.report) {
        while (true) {
            remainingMs = state.remainingMs(
                SystemClock.elapsedRealtime(),
                System.currentTimeMillis(),
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            )
            if (remainingMs == 0L || state.report != null) break
            delay(250)
        }
    }

    AssistantTheme {
        Surface(color = AssistantPalette.Canvas, modifier = Modifier.fillMaxSize()) {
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
                    Modifier
                        .fillMaxSize()
                        .widthIn(max = metrics.maxContentWidth)
                        .verticalScroll(rememberScrollState())
                        .padding(
                            horizontal = metrics.horizontalPadding,
                            vertical = metrics.verticalPadding
                        ),
                    verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)
                ) {
                FleetingThinkingBar(active = state.busy, flareKey = state.lastAnswer ?: state.report)

                Text(
                    text = "ПОДГОТОВКА К ЭКЗАМЕНУ",
                    style = MaterialTheme.typography.labelLarge,
                    color = AssistantPalette.AccentBlue
                )

                if (state.report == null) {
                    val seconds = (remainingMs + 999) / 1000
                    Text(
                        text = if (remainingMs > 0) {
                            "Осталось: ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                        } else {
                            "Время спринта истекло. Получите итоговый отчёт для завершения."
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (remainingMs > 0) AssistantPalette.TextPrimary else AssistantPalette.Warning
                    )

                    ObsidianCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = session.openingQuestion,
                                style = MaterialTheme.typography.titleLarge,
                                color = AssistantPalette.TextPrimary
                            )
                            if (state.lastAnswer.isNotBlank()) {
                                Text(
                                    text = "Ваш последний ответ: ${state.lastAnswer}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextSecondary
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.draft,
                        onValueChange = onEdit,
                        label = { Text("Ваш ответ") },
                        enabled = !state.busy,
                        minLines = 3,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AssistantPalette.AccentBlue,
                            unfocusedBorderColor = AssistantPalette.BorderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = onSend,
                        enabled = !state.busy && state.draft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AssistantPalette.AccentBlue,
                            contentColor = AssistantPalette.OnAccent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Отправить ответ")
                    }

                    OutlinedButton(
                        onClick = onDictate,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Продиктовать")
                    }

                    Text(
                        text = "Проверьте текст перед отправкой. Ответ получит преподаватель этого спринта.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AssistantPalette.TextMuted
                    )

                    Button(
                        onClick = onFinish,
                        enabled = !state.busy && state.draft.isBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AssistantPalette.SurfaceInteractive,
                            contentColor = AssistantPalette.TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Завершить и получить отчёт")
                    }

                    if (state.draft.isNotBlank()) {
                        Text(
                            text = "Перед завершением отправьте ответ или очистите поле.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AssistantPalette.TextMuted
                        )
                    }
                    if (state.error != null) {
                        OutlinedButton(onClick = onRecover, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Обновить состояние спринта")
                        }
                    }
                } else {
                    ObsidianCard(borderColor = AssistantPalette.Success.copy(alpha = 0.45f)) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Спринт завершён",
                                style = MaterialTheme.typography.headlineSmall,
                                color = AssistantPalette.Success
                            )
                            Text(
                                text = "Освоение: ${state.report.masteryScore}%",
                                style = MaterialTheme.typography.titleMedium,
                                color = AssistantPalette.TextPrimary
                            )
                            Text(
                                text = state.report.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = AssistantPalette.TextSecondary
                            )
                            Text(
                                text = if (state.report.weakSpots.isEmpty()) {
                                    "Слабые места не отмечены."
                                } else {
                                    "Повторить: ${state.report.weakSpots.joinToString(", ")}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = AssistantPalette.TextMuted
                            )
                        }
                    }
                    Button(
                        onClick = onCloseConfirmed,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AssistantPalette.AccentBlue,
                            contentColor = AssistantPalette.OnAccent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Закрыть спринт")
                    }
                }

                if (state.busy) {
                    Text(
                        text = if (state.finishing) "Получаю итоговый отчёт…" else "Преподаватель готовит ответ…",
                        style = MaterialTheme.typography.bodySmall,
                        color = AssistantPalette.AccentBlue
                    )
                }
                state.error?.let { Text(it, color = AssistantPalette.Danger, style = MaterialTheme.typography.bodySmall) }
                state.notice?.let { Text(it, color = AssistantPalette.TextSecondary, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

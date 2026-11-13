package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.ScheduleBriefingResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TodayTasksResponse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun TodayTasksScreen(
    state: TodayTasksResponse?,
    briefing: ScheduleBriefingResponse? = null,
    busy: Boolean,
    message: String?,
    activeDraftTaskTitle: String? = null,
    activeDraftMarkdown: String? = null,
    onRefresh: () -> Unit,
    onOpenHomeworkDraft: (TodayTaskItem) -> Unit = {},
    onMarkHomeworkReviewed: () -> Unit = {},
    onCloseHomeworkDraft: () -> Unit = {},
    onCompleteTask: (TodayTaskItem) -> Unit = {},
    onCancelTask: (TodayTaskItem) -> Unit = {},
    onBack: () -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Задачи на сегодня", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            if (state != null) {
                                "Часовой пояс: ${state.timezone} · Сопротивление: ${state.currentResistanceLevel}/5"
                            } else {
                                "Активные задачи на ближайшие 36 часов, история переносов и уровень эскалации."
                            },
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = onBack, enabled = !busy) {
                                Text("Назад")
                            }
                            OutlinedButton(onClick = onRefresh, enabled = !busy) {
                                Text("Обновить задачи")
                            }
                        }
                    }
                }
                if (briefing != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Сводка: что сейчас и дальше", style = MaterialTheme.typography.titleMedium)
                                Text(briefing.spokenBriefing, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                if (activeDraftMarkdown != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    "Черновик: ${activeDraftTaskTitle.orEmpty()}",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    activeDraftMarkdown,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = onMarkHomeworkReviewed, enabled = !busy) {
                                        Text("Отметить проверенным")
                                    }
                                    OutlinedButton(onClick = onCloseHomeworkDraft, enabled = !busy) {
                                        Text("Закрыть черновик")
                                    }
                                }
                            }
                        }
                    }
                }
                val tasks = state?.tasks.orEmpty()
                if (tasks.isEmpty()) {
                    item {
                        Text(
                            if (busy) "Загрузка задач..." else "Активных задач на ближайшие 36 часов нет.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(tasks, key = { it.id }) { task ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(task.title, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "${categoryLabel(task.category)} · ${statusLabel(task.status)} · ${task.durationMin} мин",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "Время: ${task.scheduledAtLocalIso}" +
                                        (task.deadlineLocalIso?.let { " · Дедлайн: $it" } ?: ""),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "Эскалация: ${escalationLabel(task.escalationLevel)} · Переносов: ${task.snoozeCount}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                                task.fallbackAction?.takeIf { it.isNotBlank() }?.let { fallback ->
                                    Text(
                                        "Минимум (15 мин): $fallback",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (task.homeworkReady) {
                                    Text(
                                        "Черновик ИИ готов к проверке",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Button(
                                        onClick = { onOpenHomeworkDraft(task) },
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Открыть черновик")
                                    }
                                } else if (task.delegatableToAi || task.category == "study_routine") {
                                    Text(
                                        "Черновик готовится фоновым ИИ-воркером",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (task.excuseHistory.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "История переносов:",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        task.excuseHistory.forEach { entry ->
                                            Text(
                                                "• «${entry.excuse}» → ${entry.newScheduledAt}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                task.recurrenceRule?.takeIf { it.isNotBlank() }?.let { rule ->
                                    Text(
                                        "Повтор: $rule",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (task.status !in setOf("completed", "cancelled", "failed_abandoned")) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { onCompleteTask(task) },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Выполнено")
                                        }
                                        OutlinedButton(
                                            onClick = { onCancelTask(task) },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Отменить")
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
}

private fun categoryLabel(category: String): String = when (category) {
    "study_routine" -> "Рутина (ИИ)"
    "study_exam" -> "Экзамен (тьютор)"
    "project" -> "Проект"
    "life" -> "Быт"
    else -> category
}

private fun statusLabel(status: String): String = when (status) {
    "pending" -> "Ожидает"
    "in_progress" -> "В работе"
    "snoozed" -> "Перенесено"
    "delegated" -> "Делегировано ИИ"
    "completed" -> "Выполнено"
    "failed_abandoned" -> "Сорвано"
    else -> status
}

private fun escalationLabel(level: EscalationLevel): String = when (level) {
    EscalationLevel.SOFT_PUSH -> "Мягкое напоминание"
    EscalationLevel.VOICE_NAG -> "Голосовой пинок"
    EscalationLevel.FULLSCREEN_LOCK -> "Блокировка экрана"
}

package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.ScheduleBriefingResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.net.dto.TodayTasksResponse
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    onStartTask: (TodayTaskItem) -> Unit = {},
    onCompleteTask: (TodayTaskItem, String?) -> Unit = { _, _ -> },
    onCancelTask: (TodayTaskItem) -> Unit = {},
    onBack: () -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    var confirmingTask by remember { mutableStateOf<TodayTaskItem?>(null) }
    var confirmNote by remember { mutableStateOf("") }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }

    AssistantTheme {
        Scaffold(
            containerColor = AssistantPalette.Canvas,
            snackbarHost = { SnackbarHost(snackbar) }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = metrics.maxContentWidth),
                    contentPadding = PaddingValues(
                        horizontal = metrics.horizontalPadding,
                        vertical = metrics.verticalPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            ) {
                                HeaderIconCircle(
                                    icon = AppIcons.Back,
                                    description = "Назад",
                                    onClick = onBack
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "План и задачи",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = AssistantPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    state?.let {
                                        Text(
                                            text = "${it.tasks.size} активн. · строгость ${it.currentResistanceLevel}/5",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AssistantPalette.TextMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            HeaderIconCircle(
                                icon = AppIcons.Refresh,
                                description = "Обновить",
                                enabled = !busy,
                                onClick = onRefresh
                            )
                        }
                    }

                item {
                    FleetingThinkingBar(active = busy, flareKey = state?.tasks?.size ?: briefing?.spokenBriefing)
                }

                briefing?.let { summary ->
                    item {
                        ObsidianCard(
                            borderColor = AssistantPalette.AccentBlue.copy(alpha = 0.35f),
                            containerColor = AssistantPalette.Surface
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Sparkle,
                                        contentDescription = null,
                                        tint = AssistantPalette.AccentBlue,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Сводка дня",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AssistantPalette.AccentBlue
                                    )
                                }
                                Text(
                                    text = summary.spokenBriefing,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AssistantPalette.TextPrimary
                                )
                                summary.currentTask?.let { cur ->
                                    Text(
                                        text = "Сейчас: ${cur.title} (${formatLocalTime(cur.scheduledAtLocalIso)})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.TextSecondary
                                    )
                                }
                                summary.nextTask?.let { nxt ->
                                    Text(
                                        text = "Дальше: ${nxt.title} (${formatLocalTime(nxt.scheduledAtLocalIso)})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.TextSecondary
                                    )
                                }
                                summary.freeWindowUntilNextMin?.let { freeMin ->
                                    val quietSuffix = if (summary.inQuietHours) " · тихий режим" else ""
                                    Text(
                                        text = "Свободное окно: $freeMin мин$quietSuffix",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.Success
                                    )
                                }
                            }
                        }
                    }
                }

                if (activeDraftMarkdown != null && activeDraftTaskTitle != null) {
                    item {
                        ObsidianCard(borderColor = AssistantPalette.AccentIris.copy(alpha = 0.5f)) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Черновик: $activeDraftTaskTitle",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = AssistantPalette.TextPrimary
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = activeDraftMarkdown,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AssistantPalette.TextSecondary
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = onMarkHomeworkReviewed,
                                        enabled = !busy,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = AssistantPalette.AccentBlue,
                                            contentColor = AssistantPalette.Canvas
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Принять и закрыть")
                                    }
                                    OutlinedButton(onClick = onCloseHomeworkDraft, enabled = !busy) {
                                        Text("Скрыть")
                                    }
                                }
                            }
                        }
                    }
                }

                when {
                    state == null -> item {
                        Text(
                            text = if (busy) "Загружаю задачи…" else "Не удалось получить список задач.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AssistantPalette.TextMuted
                        )
                    }
                    state.tasks.isEmpty() -> item {
                        ObsidianCard {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "На ближайшие 36 часов задач нет",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = AssistantPalette.TextPrimary
                                )
                                Text(
                                    text = "Скажите или напишите ассистенту, что нужно запланировать.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextSecondary
                                )
                            }
                        }
                    }
                    else -> items(state.tasks, key = { it.id }) { task ->
                        TaskRowCard(
                            task = task,
                            busy = busy,
                            onOpenDraft = { onOpenHomeworkDraft(task) },
                            onComplete = {
                                if (task.deadlineLocalIso != null || (task.status != "in_progress" && task.durationMin >= 20)) {
                                    confirmNote = ""
                                    confirmingTask = task
                                } else {
                                    onCompleteTask(task, null)
                                }
                            },
                            onCancel = { onCancelTask(task) }
                        )
                    }
                }
            }
            }
        }
    }

    confirmingTask?.let { pending ->
        val hasDeadline = pending.deadlineLocalIso != null
        val canStartFirst = pending.status != "in_progress" && (hasDeadline || pending.durationMin >= 20)
        AlertDialog(
            onDismissRequest = { if (!busy) confirmingTask = null },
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
                            append("«${pending.title}»")
                            pending.deadlineLocalIso?.let { append("\nДедлайн: ${formatLocalTime(it)}") }
                            if (pending.status != "in_progress") {
                                append("\nОценка по времени: ~${pending.durationMin} мин.")
                            }
                        }
                    )
                    OutlinedTextField(
                        value = confirmNote,
                        onValueChange = { confirmNote = it.take(160) },
                        singleLine = true,
                        placeholder = { Text("Что сделано / где сдано (необязательно)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val note = confirmNote.trim().takeIf { it.isNotEmpty() }
                        confirmingTask = null
                        onCompleteTask(pending, note)
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AssistantPalette.Success,
                        contentColor = AssistantPalette.Canvas
                    )
                ) {
                    Text("Да, выполнено")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canStartFirst) {
                        TextButton(
                            onClick = {
                                confirmingTask = null
                                onStartTask(pending)
                            },
                            enabled = !busy
                        ) {
                            Text("Начать сейчас")
                        }
                    }
                    TextButton(
                        onClick = { confirmingTask = null },
                        enabled = !busy
                    ) {
                        Text("Отмена")
                    }
                }
            }
        )
    }
}

@Composable
private fun TaskRowCard(
    task: TodayTaskItem,
    busy: Boolean,
    onOpenDraft: () -> Unit,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val accentColor = when (task.escalationLevel) {
        EscalationLevel.FULLSCREEN_LOCK -> AssistantPalette.Danger
        EscalationLevel.VOICE_NAG -> AssistantPalette.Warning
        EscalationLevel.SOFT_PUSH -> AssistantPalette.AccentBlue
    }
    val canMutate = task.status !in setOf("completed", "cancelled", "failed_abandoned")

    ObsidianCard(
        borderColor = if (task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
            AssistantPalette.Danger.copy(alpha = 0.35f)
        } else {
            AssistantPalette.BorderSubtle
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .size(width = 3.dp, height = 42.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = AssistantPalette.TextPrimary
                )
                Text(
                    text = listOfNotNull(
                        formatLocalTime(task.scheduledAtLocalIso),
                        task.deadlineLocalIso?.let { "дедлайн ${formatLocalTime(it)}" },
                        "${task.durationMin} мин",
                        categoryLabel(task.category),
                        task.recurrenceRule?.takeIf { it.isNotBlank() }?.let { "↻ $it" }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = AssistantPalette.TextSecondary
                )
                Text(
                    text = "${escalationLabel(task.escalationLevel)} · ${statusLabel(task.status)}" +
                        if (task.snoozeCount > 0) " · переносов ${task.snoozeCount}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = AssistantPalette.TextMuted
                )

                if (task.homeworkReady) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = AssistantPalette.AccentIris.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, AssistantPalette.AccentIris.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !busy, role = Role.Button, onClick = onOpenDraft)
                    ) {
                        Text(
                            text = "Открыть черновик",
                            style = MaterialTheme.typography.labelMedium,
                            color = AssistantPalette.AccentIris,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (canMutate) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionCircleButton(
                        icon = AppIcons.Check,
                        description = "Выполнено",
                        tint = AssistantPalette.Success,
                        enabled = !busy,
                        onClick = onComplete
                    )
                    ActionCircleButton(
                        icon = AppIcons.Close,
                        description = "Отменить",
                        tint = AssistantPalette.TextMuted,
                        enabled = !busy,
                        onClick = onCancel
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderIconCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = AssistantPalette.Surface,
        border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
}

@Composable
private fun ActionCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = AssistantPalette.SurfaceElevated,
        border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun formatLocalTime(iso: String): String {
    if (iso.length >= 16 && 'T' in iso) {
        val datePart = iso.substring(5, 10)
        val timePart = iso.substring(11, 16)
        return "$datePart $timePart"
    }
    return iso
}

private fun categoryLabel(category: String): String = when (category) {
    "study_routine" -> "Рутина"
    "study_exam" -> "Экзамен"
    "project" -> "Проект"
    "life" -> "Личное"
    else -> category
}

private fun statusLabel(status: String): String = when (status) {
    "pending" -> "Ожидает"
    "in_progress" -> "В работе"
    "snoozed" -> "Перенесено"
    "delegated" -> "В работе ИИ"
    "completed" -> "Выполнено"
    "failed_abandoned" -> "Сорвано"
    else -> status
}

private fun escalationLabel(level: EscalationLevel): String = when (level) {
    EscalationLevel.SOFT_PUSH -> "Мягко"
    EscalationLevel.VOICE_NAG -> "Пинок"
    EscalationLevel.FULLSCREEN_LOCK -> "Критично"
}

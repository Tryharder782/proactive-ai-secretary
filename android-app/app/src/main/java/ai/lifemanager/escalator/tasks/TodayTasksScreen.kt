package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.MainTab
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
fun TodayTasksScreen(
    overview: TasksOverviewResponse?,
    busy: Boolean,
    message: String?,
    onRefresh: () -> Unit,
    onStartTask: (TodayTaskItem) -> Unit = {},
    onCompleteTask: (TodayTaskItem, String?) -> Unit = { _, _ -> },
    onCancelTask: (TodayTaskItem) -> Unit = {},
    onBack: () -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    var activeTab by remember { mutableStateOf(MainTab.PLAN) }
    var selectedPlanDate by remember { mutableStateOf<LocalDate?>(null) }
    var confirmingTask by remember { mutableStateOf<TodayTaskItem?>(null) }
    var confirmNote by remember { mutableStateOf("") }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }

    val organized = remember(overview, selectedPlanDate) {
        overview?.let { TaskOverviewOrganizer.organize(it, selectedPlanDate) }
    }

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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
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
                                        text = "Задачи",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = AssistantPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    organized?.let { org ->
                                        val summaryLine = if (org.activeCount > 0) {
                                            "Сейчас: ${org.activeCount} · В плане: ${org.planCount}"
                                        } else {
                                            "В плане: ${org.planCount}"
                                        }
                                        Text(
                                            text = summaryLine,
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
                        FleetingThinkingBar(active = busy, flareKey = overview?.tasks?.size)
                    }

                    if (organized != null) {
                        item {
                            TaskTabBar(
                                activeTab = activeTab,
                                planCount = organized.planCount,
                                doneCount = organized.doneCount,
                                missedCount = organized.missedCount,
                                onSelectTab = { activeTab = it }
                            )
                        }
                    }

                    when {
                        organized == null -> item {
                            ObsidianCard {
                                Text(
                                    text = if (busy) "Загружаю задачи…" else "Не удалось получить список задач.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AssistantPalette.TextMuted,
                                    modifier = Modifier.fillMaxWidth().padding(18.dp)
                                )
                            }
                        }

                        activeTab == MainTab.PLAN -> {
                            item {
                                WeekdayFilterStrip(
                                    chips = organized.dayChips,
                                    selectedDate = selectedPlanDate,
                                    onSelectDate = { selectedPlanDate = it }
                                )
                            }

                            if (organized.activeTasks.isEmpty() && organized.upcomingByDay.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        title = if (selectedPlanDate != null) "На этот день задач нет" else "Задач на неделю нет",
                                        subtitle = "Скажите или напишите ассистенту, что нужно запланировать."
                                    )
                                }
                            } else {
                                if (organized.activeTasks.isNotEmpty()) {
                                    item {
                                        SectionHeader(
                                            title = "Активные",
                                            accent = AssistantPalette.AccentBlue,
                                            count = organized.activeTasks.size
                                        )
                                    }
                                    items(organized.activeTasks, key = { "active-${it.id}" }) { task ->
                                        TaskRowCard(
                                            task = task,
                                            isActiveHighlight = true,
                                            tab = MainTab.PLAN,
                                            busy = busy,
                                            onComplete = {
                                                requestComplete(
                                                    task = task,
                                                    onNeedsConfirm = {
                                                        confirmNote = ""
                                                        confirmingTask = it
                                                    },
                                                    onDirectComplete = { onCompleteTask(it, null) }
                                                )
                                            },
                                            onCancel = { onCancelTask(task) }
                                        )
                                    }
                                }

                                if (organized.upcomingByDay.isNotEmpty()) {
                                    organized.upcomingByDay.forEach { group ->
                                        item(key = "up-hdr-${group.date}") {
                                            SectionHeader(
                                                title = group.header,
                                                accent = AssistantPalette.TextMuted,
                                                count = group.tasks.size
                                            )
                                        }
                                        items(group.tasks, key = { "up-${it.id}" }) { task ->
                                            TaskRowCard(
                                                task = task,
                                                isActiveHighlight = false,
                                                tab = MainTab.PLAN,
                                                busy = busy,
                                                onComplete = {
                                                    requestComplete(
                                                        task = task,
                                                        onNeedsConfirm = {
                                                            confirmNote = ""
                                                            confirmingTask = it
                                                        },
                                                        onDirectComplete = { onCompleteTask(it, null) }
                                                    )
                                                },
                                                onCancel = { onCancelTask(task) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        activeTab == MainTab.DONE -> {
                            if (organized.doneByDay.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        title = "Выполненных задач за неделю нет",
                                        subtitle = "Отмечайте сделанные дела кнопкой ✓ в плане."
                                    )
                                }
                            } else {
                                organized.doneByDay.forEach { group ->
                                    item(key = "done-hdr-${group.date}") {
                                        SectionHeader(
                                            title = group.header,
                                            accent = AssistantPalette.Success,
                                            count = group.tasks.size
                                        )
                                    }
                                    items(group.tasks, key = { "done-${it.id}" }) { task ->
                                        TaskRowCard(
                                            task = task,
                                            isActiveHighlight = false,
                                            tab = MainTab.DONE,
                                            busy = busy,
                                            onComplete = {},
                                            onCancel = {}
                                        )
                                    }
                                }
                            }
                        }

                        activeTab == MainTab.MISSED -> {
                            item {
                                Text(
                                    text = "Просроченные и неотмеченные дела попадают сюда автоматически.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextMuted,
                                    modifier = Modifier.padding(horizontal = 2.dp)
                                )
                            }
                            if (organized.missedByDay.isEmpty()) {
                                item {
                                    EmptyStateCard(
                                        title = "Пропущенных задач нет",
                                        subtitle = "Всё под контролем — хвостов за последние 7 дней нет."
                                    )
                                }
                            } else {
                                organized.missedByDay.forEach { group ->
                                    item(key = "missed-hdr-${group.date}") {
                                        SectionHeader(
                                            title = group.header,
                                            accent = AssistantPalette.Warning,
                                            count = group.tasks.size
                                        )
                                    }
                                    items(group.tasks, key = { "missed-${it.id}" }) { task ->
                                        TaskRowCard(
                                            task = task,
                                            isActiveHighlight = false,
                                            tab = MainTab.MISSED,
                                            busy = busy,
                                            onComplete = { onCompleteTask(task, null) },
                                            onCancel = {}
                                        )
                                    }
                                }
                            }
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
                            pending.deadlineLocalIso?.let {
                                val label = TaskOverviewOrganizer.formatDeadlineTag(it, null) ?: it
                                append("\nДедлайн: $label")
                            }
                            if (pending.status != "in_progress") {
                                append("\nОценка по времени: ${TaskOverviewOrganizer.formatDuration(pending.durationMin)}")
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

private fun requestComplete(
    task: TodayTaskItem,
    onNeedsConfirm: (TodayTaskItem) -> Unit,
    onDirectComplete: (TodayTaskItem) -> Unit
) {
    if (task.deadlineLocalIso != null || (task.status != "in_progress" && task.durationMin >= 20)) {
        onNeedsConfirm(task)
    } else {
        onDirectComplete(task)
    }
}

@Composable
private fun TaskTabBar(
    activeTab: MainTab,
    planCount: Int,
    doneCount: Int,
    missedCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AssistantPalette.Surface,
        border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                Triple(MainTab.PLAN, "План", planCount),
                Triple(MainTab.DONE, "Готово", doneCount),
                Triple(MainTab.MISSED, "Пропущено", missedCount)
            ).forEach { (tab, title, count) ->
                val selected = activeTab == tab
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) AssistantPalette.SurfaceElevated else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, AssistantPalette.BorderStrong) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Tab) { onSelectTab(tab) }
                ) {
                    Text(
                        text = if (count > 0) "$title ($count)" else title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) AssistantPalette.TextPrimary else AssistantPalette.TextMuted,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun WeekdayFilterStrip(
    chips: List<TaskOverviewOrganizer.DayChip>,
    selectedDate: LocalDate?,
    onSelectDate: (LocalDate?) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(chips, key = { it.date?.toString() ?: "all" }) { chip ->
            val selected = chip.date == selectedDate
            val borderColor = when {
                selected -> AssistantPalette.AccentBlue.copy(alpha = 0.75f)
                chip.isToday -> AssistantPalette.BorderStrong
                else -> AssistantPalette.BorderSubtle
            }
            val bgColor = if (selected) {
                AssistantPalette.AccentBlue.copy(alpha = 0.16f)
            } else {
                AssistantPalette.Surface
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = bgColor,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { onSelectDate(chip.date) }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = chip.weekdayShort,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) AssistantPalette.AccentBlue else AssistantPalette.TextMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = chip.dayNumber ?: "${chip.count}",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (selected) AssistantPalette.TextPrimary else AssistantPalette.TextSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (chip.dayNumber != null && chip.count > 0) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) AssistantPalette.AccentBlue else AssistantPalette.AccentIris
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    accent: Color,
    count: Int
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Text(
            text = "$title · $count",
            style = MaterialTheme.typography.labelLarge,
            color = AssistantPalette.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    subtitle: String
) {
    ObsidianCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = AssistantPalette.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = AssistantPalette.TextSecondary
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskRowCard(
    task: TodayTaskItem,
    isActiveHighlight: Boolean,
    tab: MainTab,
    busy: Boolean,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val barColor = when {
        tab == MainTab.DONE -> AssistantPalette.Success
        tab == MainTab.MISSED -> AssistantPalette.Warning
        task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK -> AssistantPalette.Danger
        isActiveHighlight -> AssistantPalette.AccentBlue
        else -> AssistantPalette.BorderStrong
    }
    val cardBorder = when {
        isActiveHighlight && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK ->
            AssistantPalette.Danger.copy(alpha = 0.45f)
        isActiveHighlight -> AssistantPalette.AccentBlue.copy(alpha = 0.4f)
        else -> AssistantPalette.BorderSubtle
    }
    val timeSourceIso = if (tab == MainTab.DONE) {
        task.completedAtLocalIso ?: task.scheduledAtLocalIso
    } else {
        task.scheduledAtLocalIso
    }
    val taskDate = TaskOverviewOrganizer.parseTaskLocalDate(task.scheduledAtLocalIso)
    val deadlineTag = if (tab == MainTab.PLAN) {
        TaskOverviewOrganizer.formatDeadlineTag(task.deadlineLocalIso, taskDate)
    } else {
        null
    }

    val badges = buildList {
        if (tab == MainTab.PLAN && task.status == "in_progress") {
            add("В работе" to AssistantPalette.AccentBlue)
        }
        if (deadlineTag != null) {
            add(deadlineTag to AssistantPalette.Warning)
        }
        if (tab == MainTab.PLAN && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
            add("Важно" to AssistantPalette.Danger)
        }
        if (tab == MainTab.PLAN && (task.status == "snoozed" || task.snoozeCount > 0)) {
            add("Перенесено" to AssistantPalette.TextMuted)
        }
    }

    ObsidianCard(borderColor = cardBorder) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .size(width = 3.dp, height = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(barColor)
            )

            Column(
                modifier = Modifier.width(52.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = TaskOverviewOrganizer.formatTimeOnly(timeSourceIso),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (tab == MainTab.DONE) AssistantPalette.TextMuted else AssistantPalette.TextPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TaskOverviewOrganizer.formatDuration(task.durationMin),
                    style = MaterialTheme.typography.labelSmall,
                    color = AssistantPalette.TextMuted,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (tab == MainTab.DONE) AssistantPalette.TextSecondary else AssistantPalette.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { (label, color) ->
                            StatusPill(label = label, color = color)
                        }
                    }
                }
            }

            when (tab) {
                MainTab.PLAN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

                MainTab.MISSED -> ActionCircleButton(
                    icon = AppIcons.Check,
                    description = "Отметить выполненным",
                    tint = AssistantPalette.Success,
                    enabled = !busy,
                    onClick = onComplete
                )

                MainTab.DONE -> Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = "Выполнено",
                    tint = AssistantPalette.Success.copy(alpha = 0.75f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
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

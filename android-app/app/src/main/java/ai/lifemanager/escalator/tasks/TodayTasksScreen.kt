package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.MainTab
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppNavDestination
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.ui.theme.StyleNavigationBar
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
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
    onBack: () -> Unit,
    onOpenSetup: (() -> Unit)? = null,
    setupNeedsAttention: Boolean = false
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
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val haptic = LocalHapticFeedback.current
        val showBottomNav = style != AppUiStyle.OBSIDIAN && onOpenSetup != null

        Scaffold(
            containerColor = tokens.canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showBottomNav) {
                    StyleNavigationBar(
                        current = AppNavDestination.TASKS,
                        activeTaskCount = organized?.activeCount ?: 0,
                        setupNeedsAttention = setupNeedsAttention,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> onBack()
                                AppNavDestination.TASKS -> Unit
                                AppNavDestination.SETTINGS -> onOpenSetup?.invoke()
                            }
                        }
                    )
                }
            }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .then(if (showBottomNav) Modifier else Modifier.navigationBarsPadding())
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
                        TasksHeader(
                            style = style,
                            tokens = tokens,
                            organized = organized,
                            busy = busy,
                            showBackButton = !showBottomNav,
                            onBack = onBack,
                            onRefresh = {
                                if (style != AppUiStyle.OBSIDIAN) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onRefresh()
                            }
                        )
                    }

                    item {
                        FleetingThinkingBar(active = busy, flareKey = overview?.tasks?.size)
                    }

                    if (organized != null) {
                        item {
                            TaskTabBar(
                                style = style,
                                tokens = tokens,
                                activeTab = activeTab,
                                planCount = organized.planCount,
                                doneCount = organized.doneCount,
                                missedCount = organized.missedCount,
                                onSelectTab = { tab ->
                                    if (style != AppUiStyle.OBSIDIAN) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    activeTab = tab
                                }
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
                                    style = style,
                                    tokens = tokens,
                                    chips = organized.dayChips,
                                    selectedDate = selectedPlanDate,
                                    onSelectDate = { date ->
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        selectedPlanDate = date
                                    }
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
                                            style = style,
                                            title = "Активные",
                                            accent = tokens.accentPrimary,
                                            count = organized.activeTasks.size
                                        )
                                    }
                                    items(organized.activeTasks, key = { "active-${it.id}" }) { task ->
                                        StyledTaskRow(
                                            style = style,
                                            tokens = tokens,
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
                                                    onDirectComplete = {
                                                        if (style != AppUiStyle.OBSIDIAN) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                        onCompleteTask(it, null)
                                                    }
                                                )
                                            },
                                            onCancel = {
                                                if (style != AppUiStyle.OBSIDIAN) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                onCancelTask(task)
                                            }
                                        )
                                    }
                                }

                                if (organized.upcomingByDay.isNotEmpty()) {
                                    organized.upcomingByDay.forEach { group ->
                                        item(key = "up-hdr-${group.date}") {
                                            SectionHeader(
                                                style = style,
                                                title = group.header,
                                                accent = tokens.textMuted,
                                                count = group.tasks.size
                                            )
                                        }
                                        items(group.tasks, key = { "up-${it.id}" }) { task ->
                                            StyledTaskRow(
                                                style = style,
                                                tokens = tokens,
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
                                                        onDirectComplete = {
                                                            if (style != AppUiStyle.OBSIDIAN) {
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            }
                                                            onCompleteTask(it, null)
                                                        }
                                                    )
                                                },
                                                onCancel = {
                                                    if (style != AppUiStyle.OBSIDIAN) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    onCancelTask(task)
                                                }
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
                                            style = style,
                                            title = group.header,
                                            accent = tokens.success,
                                            count = group.tasks.size
                                        )
                                    }
                                    items(group.tasks, key = { "done-${it.id}" }) { task ->
                                        StyledTaskRow(
                                            style = style,
                                            tokens = tokens,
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
                                            style = style,
                                            title = group.header,
                                            accent = tokens.warning,
                                            count = group.tasks.size
                                        )
                                    }
                                    items(group.tasks, key = { "missed-${it.id}" }) { task ->
                                        StyledTaskRow(
                                            style = style,
                                            tokens = tokens,
                                            task = task,
                                            isActiveHighlight = false,
                                            tab = MainTab.MISSED,
                                            busy = busy,
                                            onComplete = {
                                                if (style != AppUiStyle.OBSIDIAN) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                onCompleteTask(task, null)
                                            },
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

        confirmingTask?.let { pending ->
            TaskCompletionConfirmDialog(
                task = pending,
                busy = busy,
                completionNote = confirmNote,
                onCompletionNoteChange = { confirmNote = it },
                onConfirmComplete = { note ->
                    confirmingTask = null
                    onCompleteTask(pending, note)
                },
                onStartTask = {
                    confirmingTask = null
                    onStartTask(pending)
                },
                onDismiss = { confirmingTask = null }
            )
        }
    }
}

@Composable
private fun TasksHeader(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    organized: TaskOverviewOrganizer.Organized?,
    busy: Boolean,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val iconShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val iconSize = if (style == AppUiStyle.OBSIDIAN) 38.dp else 48.dp

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (showBackButton) {
                    HeaderActionIcon(
                        icon = AppIcons.Back,
                        description = "Назад",
                        shape = iconShape,
                        size = iconSize,
                        tokens = tokens,
                        onClick = onBack
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (style == AppUiStyle.FOCUS) {
                        Text(
                            text = "ПЛАН · НЕДЕЛЯ",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.accentPrimary,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "Задачи",
                        style = MaterialTheme.typography.headlineSmall,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    organized?.let { org ->
                        val summaryLine = when (style) {
                            AppUiStyle.FOCUS -> if (org.activeCount > 0) {
                                "АКТ ${org.activeCount} · ПЛАН ${org.planCount} · ГОТОВО ${org.doneCount}"
                            } else {
                                "ПЛАН ${org.planCount} · ГОТОВО ${org.doneCount}"
                            }

                            AppUiStyle.PAPER -> "Выполнено ${org.doneCount} · Осталось ${org.planCount}"
                            AppUiStyle.OBSIDIAN -> if (org.activeCount > 0) {
                                "Сейчас: ${org.activeCount} · В плане: ${org.planCount}"
                            } else {
                                "В плане: ${org.planCount}"
                            }
                        }
                        Text(
                            text = summaryLine,
                            style = if (style == AppUiStyle.FOCUS) {
                                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                            color = tokens.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            HeaderActionIcon(
                icon = AppIcons.Refresh,
                description = "Обновить",
                enabled = !busy,
                shape = iconShape,
                size = iconSize,
                tokens = tokens,
                shadowElevation = if (style == AppUiStyle.PAPER) 2.dp else 0.dp,
                onClick = onRefresh
            )
        }

        if (style == AppUiStyle.PAPER && organized != null) {
            val total = organized.planCount + organized.doneCount
            val fraction = if (total > 0) (organized.doneCount.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(tokens.surfaceElevated)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = fraction)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(tokens.success)
                )
            }
        }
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
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    activeTab: MainTab,
    planCount: Int,
    doneCount: Int,
    missedCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    val tabs = listOf(
        Triple(MainTab.PLAN, "План", planCount),
        Triple(MainTab.DONE, "Готово", doneCount),
        Triple(MainTab.MISSED, "Пропущено", missedCount)
    )
    when (style) {
        AppUiStyle.OBSIDIAN -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = tokens.surface,
                border = BorderStroke(1.dp, tokens.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tabs.forEach { (tab, title, count) ->
                        val selected = activeTab == tab
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) tokens.surfaceElevated else Color.Transparent,
                            border = if (selected) BorderStroke(1.dp, tokens.borderStrong) else null,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Tab) { onSelectTab(tab) }
                        ) {
                            Text(
                                text = if (count > 0) "$title ($count)" else title,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) tokens.textPrimary else tokens.textMuted,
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

        AppUiStyle.FOCUS -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tabs.forEach { (tab, title, count) ->
                        val selected = activeTab == tab
                        val indicatorColor = when (tab) {
                            MainTab.PLAN -> tokens.accentPrimary
                            MainTab.DONE -> tokens.success
                            MainTab.MISSED -> tokens.warning
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Tab) { onSelectTab(tab) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .padding(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = if (count > 0) "$title [$count]" else title,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = if (selected) indicatorColor else tokens.textMuted,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(if (selected) indicatorColor else Color.Transparent)
                            )
                        }
                    }
                }
                HorizontalDivider(color = tokens.borderSubtle, thickness = 1.dp)
            }
        }

        AppUiStyle.PAPER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tabs.forEach { (tab, title, count) ->
                    val selected = activeTab == tab
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) tokens.accentPrimary else tokens.surface,
                        shadowElevation = if (selected) 2.dp else 0.dp,
                        border = BorderStroke(
                            1.dp,
                            if (selected) tokens.accentPrimary else tokens.borderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Tab) { onSelectTab(tab) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (count > 0) "$title ($count)" else title,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) tokens.onAccent else tokens.textSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekdayFilterStrip(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    chips: List<TaskOverviewOrganizer.DayChip>,
    selectedDate: LocalDate?,
    onSelectDate: (LocalDate?) -> Unit
) {
    val chipShape = when (style) {
        AppUiStyle.FOCUS -> RoundedCornerShape(tokens.chipCorner)
        AppUiStyle.PAPER -> RoundedCornerShape(18.dp)
        AppUiStyle.OBSIDIAN -> RoundedCornerShape(14.dp)
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(chips, key = { it.date?.toString() ?: "all" }) { chip ->
            val selected = chip.date == selectedDate
            val bgColor = when {
                selected && style == AppUiStyle.PAPER -> tokens.textPrimary
                selected -> tokens.accentPrimary.copy(alpha = 0.16f)
                else -> tokens.surface
            }
            val borderColor = when {
                selected && style == AppUiStyle.PAPER -> tokens.textPrimary
                selected -> tokens.accentPrimary.copy(alpha = 0.80f)
                chip.isToday -> tokens.borderStrong
                else -> tokens.borderSubtle
            }
            val weekdayColor = when {
                selected && style == AppUiStyle.PAPER -> tokens.surface.copy(alpha = 0.82f)
                selected -> tokens.accentPrimary
                else -> tokens.textMuted
            }
            val numeralColor = when {
                selected && style == AppUiStyle.PAPER -> tokens.surface
                selected -> tokens.textPrimary
                else -> tokens.textSecondary
            }

            Surface(
                shape = chipShape,
                color = bgColor,
                shadowElevation = if (style == AppUiStyle.PAPER && !selected) 1.dp else 0.dp,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .then(if (style == AppUiStyle.OBSIDIAN) Modifier else Modifier.heightIn(min = 50.dp))
                    .clip(chipShape)
                    .clickable(role = Role.Button) { onSelectDate(chip.date) }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = chip.weekdayShort,
                        style = if (style == AppUiStyle.FOCUS) {
                            MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                        } else {
                            MaterialTheme.typography.labelMedium
                        },
                        color = weekdayColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = chip.dayNumber ?: "${chip.count}",
                            style = if (style == AppUiStyle.FOCUS) {
                                MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else {
                                MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                            },
                            color = numeralColor,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (chip.dayNumber != null && chip.count > 0) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            selected && style == AppUiStyle.PAPER -> tokens.accentPrimary
                                            selected -> tokens.accentPrimary
                                            else -> tokens.accentSecondary
                                        }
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
    style: AppUiStyle,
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
                .clip(if (style == AppUiStyle.FOCUS) RoundedCornerShape(2.dp) else CircleShape)
                .background(accent)
        )
        Text(
            text = if (style == AppUiStyle.FOCUS) "$title · [$count]" else "$title · $count",
            style = if (style == AppUiStyle.FOCUS) {
                MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.labelLarge
            },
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

@Composable
private fun StyledTaskRow(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    isActiveHighlight: Boolean,
    tab: MainTab,
    busy: Boolean,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val barColor = when {
        tab == MainTab.DONE -> tokens.success
        tab == MainTab.MISSED -> tokens.warning
        task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK -> tokens.danger
        isActiveHighlight -> tokens.accentPrimary
        else -> tokens.borderStrong
    }
    val cardBorder = when {
        isActiveHighlight && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK ->
            tokens.danger.copy(alpha = 0.48f)
        isActiveHighlight -> tokens.accentPrimary.copy(alpha = 0.42f)
        else -> tokens.borderSubtle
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
            val checkLabel = task.checkInAtLocalIso
                ?.takeIf { it.isNotBlank() }
                ?.let { "Проверка ${TaskOverviewOrganizer.formatTimeOnly(it)}" }
                ?: "В работе"
            add(checkLabel to tokens.accentPrimary)
        }
        if (deadlineTag != null) {
            add(deadlineTag to tokens.warning)
        }
        if (tab == MainTab.PLAN && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
            add("Важно" to tokens.danger)
        }
        if (tab == MainTab.PLAN && (task.status == "snoozed" || task.snoozeCount > 0)) {
            add("Перенесено" to tokens.textMuted)
        }
    }

    when (style) {
        AppUiStyle.OBSIDIAN -> ObsidianTaskRowCard(
            tokens = tokens,
            task = task,
            tab = tab,
            busy = busy,
            barColor = barColor,
            cardBorder = cardBorder,
            timeSourceIso = timeSourceIso,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel
        )

        AppUiStyle.FOCUS -> FocusTimelineTaskCard(
            tokens = tokens,
            task = task,
            tab = tab,
            busy = busy,
            railColor = barColor,
            cardBorder = cardBorder,
            timeSourceIso = timeSourceIso,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel
        )

        AppUiStyle.PAPER -> PaperChecklistTaskCard(
            tokens = tokens,
            task = task,
            tab = tab,
            busy = busy,
            accentColor = barColor,
            cardBorder = cardBorder,
            timeSourceIso = timeSourceIso,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ObsidianTaskRowCard(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    tab: MainTab,
    busy: Boolean,
    barColor: Color,
    cardBorder: Color,
    timeSourceIso: String,
    badges: List<Pair<String, Color>>,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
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
                    color = if (tab == MainTab.DONE) tokens.textMuted else tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TaskOverviewOrganizer.formatDuration(task.durationMin),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted,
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
                    color = if (tab == MainTab.DONE) tokens.textSecondary else tokens.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { (label, color) ->
                            StatusPill(label = label, color = color, cornerRadius = 999.dp)
                        }
                    }
                }
            }

            when (tab) {
                MainTab.PLAN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionTouchButton(
                        icon = AppIcons.Check,
                        description = "Выполнено",
                        tint = tokens.success,
                        enabled = !busy,
                        size = 34.dp,
                        shape = CircleShape,
                        tokens = tokens,
                        onClick = onComplete
                    )
                    ActionTouchButton(
                        icon = AppIcons.Close,
                        description = "Отменить",
                        tint = tokens.textMuted,
                        enabled = !busy,
                        size = 34.dp,
                        shape = CircleShape,
                        tokens = tokens,
                        onClick = onCancel
                    )
                }

                MainTab.MISSED -> ActionTouchButton(
                    icon = AppIcons.Check,
                    description = "Отметить выполненным",
                    tint = tokens.success,
                    enabled = !busy,
                    size = 34.dp,
                    shape = CircleShape,
                    tokens = tokens,
                    onClick = onComplete
                )

                MainTab.DONE -> Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = "Выполнено",
                    tint = tokens.success.copy(alpha = 0.75f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FocusTimelineTaskCard(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    tab: MainTab,
    busy: Boolean,
    railColor: Color,
    cardBorder: Color,
    timeSourceIso: String,
    badges: List<Pair<String, Color>>,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val actionShape = RoundedCornerShape(tokens.controlCorner)
    val railStrokeColor = tokens.borderStrong

    ObsidianCard(borderColor = cardBorder) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val railX = 16.dp.toPx()
                    drawLine(
                        color = railStrokeColor,
                        start = Offset(railX, 0f),
                        end = Offset(railX, size.height),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
                .padding(start = 10.dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(railColor)
            )

            Column(
                modifier = Modifier.width(54.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = TaskOverviewOrganizer.formatTimeOnly(timeSourceIso),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (tab == MainTab.DONE) tokens.textMuted else tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TaskOverviewOrganizer.formatDuration(task.durationMin),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textMuted,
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
                    color = if (tab == MainTab.DONE) tokens.textSecondary else tokens.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { (label, color) ->
                            StatusPill(label = label, color = color, cornerRadius = 6.dp)
                        }
                    }
                }
            }

            when (tab) {
                MainTab.PLAN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionTouchButton(
                        icon = AppIcons.Check,
                        description = "Выполнено",
                        tint = tokens.success,
                        enabled = !busy,
                        size = 48.dp,
                        shape = actionShape,
                        tokens = tokens,
                        onClick = onComplete
                    )
                    ActionTouchButton(
                        icon = AppIcons.Close,
                        description = "Отменить",
                        tint = tokens.textMuted,
                        enabled = !busy,
                        size = 48.dp,
                        shape = actionShape,
                        tokens = tokens,
                        onClick = onCancel
                    )
                }

                MainTab.MISSED -> ActionTouchButton(
                    icon = AppIcons.Check,
                    description = "Отметить выполненным",
                    tint = tokens.success,
                    enabled = !busy,
                    size = 48.dp,
                    shape = actionShape,
                    tokens = tokens,
                    onClick = onComplete
                )

                MainTab.DONE -> Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = "Выполнено",
                        tint = tokens.success,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaperChecklistTaskCard(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    tab: MainTab,
    busy: Boolean,
    accentColor: Color,
    cardBorder: Color,
    timeSourceIso: String,
    badges: List<Pair<String, Color>>,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val isDone = tab == MainTab.DONE
    ObsidianCard(borderColor = cardBorder) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = when (tab) {
                            MainTab.DONE -> "Выполнено"
                            MainTab.MISSED -> "Отметить выполненным"
                            MainTab.PLAN -> "Выполнено"
                        }
                    }
                    .then(
                        if (!isDone) {
                            Modifier.clickable(enabled = !busy, role = Role.Checkbox, onClick = onComplete)
                        } else {
                            Modifier
                        }
                    )
            ) {
                if (isDone) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(tokens.success)
                    ) {
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = null,
                            tint = tokens.onSuccess,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .border(width = 2.dp, color = accentColor, shape = CircleShape)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = if (isDone) tokens.textMuted else tokens.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val timeMeta = "${TaskOverviewOrganizer.formatTimeOnly(timeSourceIso)} · ${TaskOverviewOrganizer.formatDuration(task.durationMin)}"
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeMeta,
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    badges.forEach { (label, color) ->
                        StatusPill(label = label, color = color, cornerRadius = 999.dp)
                    }
                }
            }

            if (tab == MainTab.PLAN) {
                ActionTouchButton(
                    icon = AppIcons.Close,
                    description = "Отменить",
                    tint = tokens.textMuted,
                    enabled = !busy,
                    size = 48.dp,
                    shape = CircleShape,
                    tokens = tokens,
                    containerColor = Color.Transparent,
                    borderColor = Color.Transparent,
                    onClick = onCancel
                )
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    color: Color,
    cornerRadius: androidx.compose.ui.unit.Dp
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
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
private fun HeaderActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape,
    size: androidx.compose.ui.unit.Dp,
    tokens: AssistantThemeTokens,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
    onClick: () -> Unit
) {
    Surface(
        shape = shape,
        color = tokens.surface,
        shadowElevation = shadowElevation,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier
            .size(size)
            .clip(shape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.textPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ActionTouchButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    enabled: Boolean,
    size: androidx.compose.ui.unit.Dp,
    shape: androidx.compose.ui.graphics.Shape,
    tokens: AssistantThemeTokens,
    containerColor: Color = tokens.surfaceElevated,
    borderColor: Color = tokens.borderSubtle,
    onClick: () -> Unit
) {
    Surface(
        shape = shape,
        color = containerColor,
        border = if (borderColor == Color.Transparent) null else BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .size(size)
            .clip(shape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

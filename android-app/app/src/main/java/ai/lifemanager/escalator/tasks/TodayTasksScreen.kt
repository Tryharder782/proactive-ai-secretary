package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.MainTab
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.PlanDayTimeline
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.PlanScopeFilter
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.PlanTimelineEntry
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayTasksScreen(
    overview: TasksOverviewResponse?,
    busy: Boolean,
    message: String?,
    onRefresh: () -> Unit,
    onStartTask: (TodayTaskItem) -> Unit = {},
    onCompleteTask: (TodayTaskItem, String?) -> Unit = { _, _ -> },
    onUpdateTask: (TodayTaskItem, TaskUpdateRequest) -> Unit = { _, _ -> },
    onCancelTask: (TodayTaskItem, Boolean) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onOpenWallet: (() -> Unit)? = null,
    onOpenIdeas: (() -> Unit)? = null,
    onOpenSetup: (() -> Unit)? = null,
    setupNeedsAttention: Boolean = false
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showHistorySheet by remember { mutableStateOf(false) }
    var historyTab by remember { mutableStateOf(MainTab.DONE) }
    var pullRefreshing by remember { mutableStateOf(false) }
    var selectedPlanDate by remember { mutableStateOf<LocalDate?>(null) }
    var planScopeFilter by remember { mutableStateOf(PlanScopeFilter.ALL) }
    var confirmingTask by remember { mutableStateOf<TodayTaskItem?>(null) }
    var confirmNote by remember { mutableStateOf("") }
    var selectedDetailTaskId by remember { mutableStateOf<String?>(null) }
    val selectedDetailTask = remember(overview, selectedDetailTaskId) {
        val targetId = selectedDetailTaskId ?: return@remember null
        overview?.tasks?.firstOrNull { it.id == targetId }
    }
    val persistedBeaconSnapshot = remember { TimelineBeaconStore.read(context) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }
    LaunchedEffect(busy) {
        if (!busy) pullRefreshing = false
    }
    val isPullRefreshing = pullRefreshing && busy
    val pullToRefreshState = rememberPullToRefreshState()

    val organized = remember(overview, selectedPlanDate, planScopeFilter) {
        overview?.let { TaskOverviewOrganizer.organize(it, selectedPlanDate, planScopeFilter) }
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
                        activeTaskCount = organized?.nonRoutinePlanCount ?: 0,
                        setupNeedsAttention = setupNeedsAttention,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> onBack()
                                AppNavDestination.TASKS -> Unit
                                AppNavDestination.WALLET -> onOpenWallet?.invoke()
                                AppNavDestination.IDEAS -> onOpenIdeas?.invoke()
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

                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = {
                        if (!busy) {
                            pullRefreshing = true
                            if (style != AppUiStyle.OBSIDIAN) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onRefresh()
                        }
                    },
                    state = pullToRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullToRefreshState,
                            isRefreshing = isPullRefreshing,
                            containerColor = tokens.surfaceElevated,
                            color = tokens.accentPrimary,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = metrics.maxContentWidth)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = metrics.horizontalPadding,
                            vertical = metrics.verticalPadding
                        ),
                        verticalArrangement = Arrangement.Top
                    ) {
                        item(key = "tasks-header", contentType = "header") {
                            TasksHeader(
                                style = style,
                                tokens = tokens,
                                organized = organized,
                                showBackButton = !showBottomNav,
                                onBack = onBack,
                                onOpenHistory = {
                                    if (style != AppUiStyle.OBSIDIAN) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    showHistorySheet = true
                                },
                                modifier = Modifier.padding(bottom = 12.dp)
                            )
                        }

                        if (organized == null) {
                            item(key = "tasks-empty-loading", contentType = "state") {
                                ObsidianCard {
                                    Text(
                                        text = if (busy) "Загружаю задачи…" else "Не удалось получить список задач.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AssistantPalette.TextMuted,
                                        modifier = Modifier.fillMaxWidth().padding(18.dp)
                                    )
                                }
                            }
                        } else {
                            item(key = "weekday-strip", contentType = "weekday-strip") {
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
                                    },
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                            }

                            item(key = "scope-filter", contentType = "scope-filter") {
                                PlanScopeFilterRow(
                                    style = style,
                                    tokens = tokens,
                                    selected = planScopeFilter,
                                    totalNonRoutine = organized.filteredNonRoutineCount,
                                    totalRoutine = organized.filteredRoutineCount,
                                    onSelect = { scope ->
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        planScopeFilter = scope
                                    },
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                            }

                            if (organized.planDays.isEmpty()) {
                                item(key = "plan-empty", contentType = "empty-state") {
                                    val (emptyTitle, emptySub) = when {
                                        planScopeFilter == PlanScopeFilter.TASKS_ONLY ->
                                            "Отдельных задач нет" to "На выбранные дни осталась только рутина, или все задачи уже сделаны."
                                        planScopeFilter == PlanScopeFilter.ROUTINE_ONLY ->
                                            "Рутины на выбранные дни нет" to "Регулярные занятия и привычки отображаются здесь."
                                        selectedPlanDate != null ->
                                            "На этот день дел нет" to "Скажите или напишите ассистенту, что нужно запланировать."
                                        else ->
                                            "Задач на неделю нет" to "Скажите или напишите ассистенту, что нужно запланировать."
                                    }
                                    EmptyStateCard(
                                        title = emptyTitle,
                                        subtitle = emptySub
                                    )
                                }
                            } else {
                                organized.planDays.forEach { day ->
                                    item(key = "plan-hdr-${day.date}", contentType = "day-header") {
                                        PlanDayHeader(
                                            style = style,
                                            tokens = tokens,
                                            day = day,
                                            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)
                                        )
                                    }
                                    if (day.isToday) {
                                        item(key = "plan-day-${day.date}", contentType = "today-timeline") {
                                            DayTimelineBlock(
                                                day = day,
                                                style = style,
                                                tokens = tokens,
                                                persistedPreviousSnapshot = persistedBeaconSnapshot,
                                                onBeaconSettled = { dateIso, taskId ->
                                                    TimelineBeaconStore.save(context, dateIso, taskId)
                                                },
                                                modifier = Modifier.padding(bottom = 12.dp)
                                            ) { entry, glowProgress, dimProgress ->
                                                StyledPlanTimelineCard(
                                                    style = style,
                                                    tokens = tokens,
                                                    entry = entry,
                                                    glowProgress = glowProgress,
                                                    dimProgress = dimProgress,
                                                    busy = busy,
                                                    onComplete = {
                                                        requestComplete(
                                                            task = entry.task,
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
                                                        onCancelTask(entry.task, false)
                                                    },
                                                    onOpenDetails = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        selectedDetailTaskId = entry.task.id
                                                    }
                                                )
                                            }
                                        }
                                    } else {
                                        val dayEntries = day.entries
                                        val totalEntries = dayEntries.size
                                        itemsIndexed(
                                            items = dayEntries,
                                            key = { _, entry -> "plan-entry-${day.date}-${entry.task.id}" },
                                            contentType = { _, entry -> if (entry.isRoutine) "plan-routine" else "plan-task" }
                                        ) { index, entry ->
                                            StaticTimelineEntryRow(
                                                entry = entry,
                                                style = style,
                                                tokens = tokens,
                                                isFirst = index == 0,
                                                isLast = index == totalEntries - 1,
                                                totalCount = totalEntries,
                                                busy = busy,
                                                onComplete = {
                                                    requestComplete(
                                                        task = entry.task,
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
                                                    onCancelTask(entry.task, false)
                                                },
                                                onOpenDetails = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    selectedDetailTaskId = entry.task.id
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                FleetingThinkingBar(
                    active = busy && !isPullRefreshing,
                    flareKey = null,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .widthIn(max = metrics.maxContentWidth)
                        .padding(horizontal = metrics.horizontalPadding)
                )
            }
        }

        if (showHistorySheet && organized != null) {
            TasksHistorySheet(
                style = style,
                tokens = tokens,
                organized = organized,
                selectedTab = historyTab,
                onSelectTab = { tab ->
                    if (style != AppUiStyle.OBSIDIAN) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    historyTab = tab
                },
                onDismiss = { showHistorySheet = false }
            ) { task, tab ->
                StyledTaskRow(
                    style = style,
                    tokens = tokens,
                    task = task,
                    isActiveHighlight = false,
                    tab = tab,
                    busy = busy,
                    onComplete = {
                        if (style != AppUiStyle.OBSIDIAN) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onCompleteTask(task, null)
                    },
                    onCancel = {},
                    onOpenDetails = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedDetailTaskId = task.id
                    }
                )
            }
        }

        selectedDetailTask?.let { detailTask ->
            TaskDetailSheet(
                tokens = tokens,
                task = detailTask,
                busy = busy,
                onStartTask = onStartTask,
                onCompleteTask = { target ->
                    requestComplete(
                        task = target,
                        onNeedsConfirm = {
                            selectedDetailTaskId = null
                            confirmNote = ""
                            confirmingTask = it
                        },
                        onDirectComplete = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCompleteTask(it, null)
                        }
                    )
                },
                onUpdateTask = onUpdateTask,
                onCancelTask = onCancelTask,
                onDismiss = { selectedDetailTaskId = null }
            )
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
    showBackButton: Boolean,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val iconShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val iconSize = if (style == AppUiStyle.OBSIDIAN) 38.dp else 48.dp
    val hasMissed = (organized?.missedCount ?: 0) > 0

    Row(
        modifier = modifier.fillMaxWidth(),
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
            Text(
                text = "Задачи",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Surface(
            shape = iconShape,
            color = tokens.surface,
            shadowElevation = if (style == AppUiStyle.PAPER) 2.dp else 0.dp,
            border = BorderStroke(1.dp, tokens.borderSubtle),
            modifier = Modifier
                .size(iconSize)
                .clip(iconShape)
                .semantics { contentDescription = "История: готово и пропущено" }
                .clickable(enabled = organized != null, role = Role.Button, onClick = onOpenHistory)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AppIcons.History,
                    contentDescription = null,
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
                if (hasMissed) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 8.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(tokens.warning)
                    )
                }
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
private fun WeekdayFilterStrip(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    chips: List<TaskOverviewOrganizer.DayChip>,
    selectedDate: LocalDate?,
    onSelectDate: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier
) {
    val allChip = chips.firstOrNull { it.date == null }
    val dayChips = chips.filter { it.date != null }
    val capsuleShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 10.dp else 14.dp)

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (allChip != null) {
            val allSelected = selectedDate == null
            val allBg = when {
                allSelected && style == AppUiStyle.PAPER -> tokens.textPrimary
                allSelected -> tokens.surfaceInteractive
                else -> Color.Transparent
            }
            val allBorder = when {
                allSelected && style == AppUiStyle.PAPER -> BorderStroke(1.dp, tokens.textPrimary)
                allSelected -> BorderStroke(1.dp, tokens.borderStrong)
                else -> null
            }
            val allTextColor = when {
                allSelected && style == AppUiStyle.PAPER -> tokens.surface
                allSelected -> tokens.textPrimary
                else -> tokens.textMuted
            }

            Surface(
                shape = capsuleShape,
                color = allBg,
                border = allBorder,
                modifier = Modifier
                    .widthIn(min = 44.dp)
                    .heightIn(min = 50.dp)
                    .clip(capsuleShape)
                    .clickable(role = Role.Button) { onSelectDate(null) }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = allChip.weekdayShort,
                        style = if (style == AppUiStyle.FOCUS) {
                            MaterialTheme.typography.labelLarge.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (allSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        } else {
                            MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (allSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        color = allTextColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(26.dp)
                    .background(tokens.borderSubtle)
            )
        }

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(dayChips, key = { it.date!!.toString() }) { chip ->
                val selected = chip.date == selectedDate
                val weekdayColor = when {
                    selected -> tokens.onAccent.copy(alpha = 0.82f)
                    chip.isToday -> tokens.accentPrimary
                    else -> tokens.textMuted
                }
                val numeralColor = when {
                    selected -> tokens.onAccent
                    chip.isToday -> tokens.textPrimary
                    else -> tokens.textSecondary
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    modifier = Modifier
                        .widthIn(min = 44.dp)
                        .heightIn(min = 52.dp)
                        .clip(capsuleShape)
                        .background(if (selected) tokens.accentPrimary else Color.Transparent)
                        .clickable(role = Role.Button) { onSelectDate(chip.date) }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = chip.weekdayShort,
                        style = if (style == AppUiStyle.FOCUS) {
                            MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                        } else {
                            MaterialTheme.typography.labelSmall
                        },
                        color = weekdayColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = chip.dayNumber.orEmpty(),
                        style = if (style == AppUiStyle.FOCUS) {
                            MaterialTheme.typography.titleSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        },
                        color = numeralColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    Box(
                        modifier = Modifier.height(6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            chip.nonRoutineCount > 0 -> Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) tokens.onAccent else tokens.accentPrimary)
                            )

                            chip.routineCount > 0 -> Box(
                                modifier = Modifier
                                    .size(4.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) tokens.onAccent.copy(alpha = 0.85f)
                                        else tokens.accentSecondary.copy(alpha = 0.55f)
                                    )
                            )

                            chip.isToday -> Box(
                                modifier = Modifier
                                    .width(12.dp)
                                    .height(2.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) tokens.onAccent
                                        else tokens.accentPrimary.copy(alpha = 0.70f)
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
private fun PlanScopeFilterRow(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    selected: PlanScopeFilter,
    totalNonRoutine: Int,
    totalRoutine: Int,
    onSelect: (PlanScopeFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val options = listOf(
        PlanScopeFilter.ALL to "Все",
        PlanScopeFilter.TASKS_ONLY to "Задачи · $totalNonRoutine",
        PlanScopeFilter.ROUTINE_ONLY to "Рутина · $totalRoutine"
    )
    val trackShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 10.dp else 999.dp)
    val thumbShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 7.dp else 999.dp)

    Surface(
        shape = trackShape,
        color = if (style == AppUiStyle.PAPER) tokens.surfaceElevated else tokens.surface,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            options.forEach { (scope, label) ->
                val isSelected = selected == scope
                val activeAccent = when (scope) {
                    PlanScopeFilter.ROUTINE_ONLY -> tokens.accentSecondary
                    else -> tokens.accentPrimary
                }
                val contentColor = when {
                    !isSelected -> tokens.textMuted
                    scope == PlanScopeFilter.ALL -> tokens.textPrimary
                    else -> activeAccent
                }

                Surface(
                    shape = thumbShape,
                    color = when {
                        isSelected && style == AppUiStyle.PAPER -> tokens.surface
                        isSelected -> tokens.surfaceInteractive
                        else -> Color.Transparent
                    },
                    shadowElevation = if (isSelected && style == AppUiStyle.PAPER) 2.dp else 0.dp,
                    border = if (isSelected && style != AppUiStyle.PAPER) {
                        BorderStroke(1.dp, activeAccent.copy(alpha = 0.55f))
                    } else {
                        null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(thumbShape)
                        .clickable(role = Role.Tab) { onSelect(scope) }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    ) {
                        if (scope == PlanScopeFilter.TASKS_ONLY) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) tokens.accentPrimary else tokens.accentPrimary.copy(alpha = 0.65f))
                            )
                        } else if (scope == PlanScopeFilter.ROUTINE_ONLY) {
                            Icon(
                                imageVector = AppIcons.Repeat,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        Text(
                            text = label,
                            style = if (style == AppUiStyle.FOCUS) {
                                MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            } else {
                                MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            },
                            color = contentColor,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanDayHeader(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    day: PlanDayTimeline,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(if (style == AppUiStyle.FOCUS) RoundedCornerShape(2.dp) else CircleShape)
                .background(if (day.isToday) tokens.accentPrimary else tokens.textMuted)
        )
        Text(
            text = day.header,
            style = if (style == AppUiStyle.FOCUS) {
                MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.labelLarge
            },
            color = if (day.isToday) tokens.textPrimary else tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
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

private data class TaskBadge(
    val label: String,
    val color: Color,
    val icon: ImageVector? = null
)

@Composable
private fun StaticTimelineEntryRow(
    entry: PlanTimelineEntry,
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    isFirst: Boolean,
    isLast: Boolean,
    totalCount: Int,
    busy: Boolean,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    onOpenDetails: () -> Unit = {}
) {
    val gutterWidth = when (style) {
        AppUiStyle.FOCUS -> 26.dp
        AppUiStyle.OBSIDIAN -> 24.dp
        AppUiStyle.PAPER -> 22.dp
    }
    val bottomGap = if (isLast) 12.dp else 10.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val bottomGapPx = bottomGap.toPx()
                val cardHeight = (size.height - bottomGapPx).coerceAtLeast(0f)
                val centerY = cardHeight / 2f
                val railX = gutterWidth.toPx() / 2f

                if (totalCount >= 2) {
                    val lineColor = tokens.borderSubtle.copy(alpha = 0.85f)
                    val strokePx = 2.dp.toPx()
                    if (!isFirst) {
                        drawLine(
                            color = lineColor,
                            start = Offset(railX, 0f),
                            end = Offset(railX, centerY),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Butt
                        )
                    }
                    if (!isLast) {
                        drawLine(
                            color = lineColor,
                            start = Offset(railX, centerY),
                            end = Offset(railX, size.height),
                            strokeWidth = strokePx,
                            cap = StrokeCap.Butt
                        )
                    }
                }

                val center = Offset(railX, centerY)
                if (entry.isRoutine) {
                    drawCircle(
                        color = tokens.canvas,
                        radius = 4.8.dp.toPx(),
                        center = center
                    )
                    drawCircle(
                        color = tokens.accentSecondary.copy(alpha = 0.72f),
                        radius = 4.8.dp.toPx(),
                        center = center,
                        style = Stroke(width = 1.9.dp.toPx())
                    )
                } else {
                    val dotColor = if (entry.task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                        tokens.danger.copy(alpha = 0.85f)
                    } else {
                        tokens.accentPrimary.copy(alpha = 0.68f)
                    }
                    drawCircle(
                        color = tokens.canvas,
                        radius = 5.5.dp.toPx(),
                        center = center
                    )
                    drawCircle(
                        color = dotColor,
                        radius = 4.5.dp.toPx(),
                        center = center
                    )
                }
            }
            .padding(bottom = bottomGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(modifier = Modifier.width(gutterWidth))
        Box(modifier = Modifier.weight(1f)) {
            StyledPlanTimelineCard(
                style = style,
                tokens = tokens,
                entry = entry,
                glowProgress = 0f,
                dimProgress = 0f,
                busy = busy,
                onComplete = onComplete,
                onCancel = onCancel,
                onOpenDetails = onOpenDetails
            )
        }
    }
}

@Composable
private fun StyledPlanTimelineCard(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    entry: PlanTimelineEntry,
    glowProgress: Float,
    dimProgress: Float,
    busy: Boolean,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    onOpenDetails: () -> Unit = {}
) {
    val task = entry.task
    val isDone = entry.isCompletedToday
    val isRoutine = entry.isRoutine

    val routineBaseBg = when (style) {
        AppUiStyle.FOCUS -> Color(0xFF080A0D)
        AppUiStyle.PAPER -> Color(0xFFF1ECE3)
        AppUiStyle.OBSIDIAN -> Color(0xFF0B0D13)
    }
    val doneBaseBg = when (style) {
        AppUiStyle.PAPER -> Color(0xFFE9E4DA)
        else -> tokens.canvas
    }
    val activeBaseBg = if (isRoutine) routineBaseBg else tokens.surface
    val litBg = if (glowProgress > 0f) lerp(activeBaseBg, tokens.surfaceElevated, 0.65f * glowProgress) else activeBaseBg
    val containerColor = if (dimProgress > 0f) lerp(litBg, doneBaseBg, 0.58f * dimProgress) else litBg

    val baseBorder = if (isRoutine) tokens.borderSubtle.copy(alpha = 0.72f) else tokens.borderStrong
    val glowAccent = if (task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) tokens.danger else tokens.accentPrimary
    val litBorder = if (glowProgress > 0f) lerp(baseBorder, glowAccent.copy(alpha = 0.80f), glowProgress) else baseBorder
    val cardBorder = if (dimProgress > 0f) lerp(litBorder, tokens.borderSubtle.copy(alpha = 0.38f), dimProgress) else litBorder

    val badges = remember(entry, tokens) {
        buildList {
            if (isRoutine && !isDone) {
                add(TaskBadge("Рутина", tokens.accentSecondary, AppIcons.Repeat))
            }
            entry.checkInLabel?.let { label ->
                add(TaskBadge(label, tokens.accentPrimary))
            }
            entry.deadlineTag?.let { tag ->
                add(TaskBadge(tag, tokens.warning))
            }
            if (!isDone && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                add(TaskBadge("Важно", tokens.danger))
            }
            if (!isDone && (task.status == "snoozed" || task.snoozeCount > 0)) {
                add(TaskBadge("Перенесено", tokens.textMuted))
            }
            if (!task.notes.isNullOrBlank()) {
                add(TaskBadge("Заметка", tokens.accentSecondary))
            }
            if (isDone) {
                val doneTime = entry.completedTimeLabel ?: entry.scheduledTimeLabel
                add(TaskBadge("Готово $doneTime", tokens.success.copy(alpha = 0.85f)))
            }
        }
    }

    val contentAlpha = (1f - 0.50f * dimProgress).coerceIn(0.45f, 1f)
    val effectiveTab = if (isDone) MainTab.DONE else MainTab.PLAN

    when (style) {
        AppUiStyle.OBSIDIAN -> ObsidianTaskRowCard(
            tokens = tokens,
            task = task,
            tab = effectiveTab,
            busy = busy,
            barColor = glowAccent,
            cardBorder = cardBorder,
            containerColor = containerColor,
            contentAlpha = contentAlpha,
            isRoutine = isRoutine,
            isCompletedDisplay = dimProgress > 0.5f,
            showInternalBar = false,
            timeLabel = entry.scheduledTimeLabel,
            durationLabel = entry.durationLabel,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel
        )

        AppUiStyle.FOCUS -> FocusTimelineTaskCard(
            tokens = tokens,
            task = task,
            tab = effectiveTab,
            busy = busy,
            railColor = glowAccent,
            cardBorder = cardBorder,
            containerColor = containerColor,
            contentAlpha = contentAlpha,
            isRoutine = isRoutine,
            isCompletedDisplay = dimProgress > 0.5f,
            showInternalIndicator = false,
            timeLabel = entry.scheduledTimeLabel,
            durationLabel = entry.durationLabel,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel,
            onOpenDetails = onOpenDetails
        )

        AppUiStyle.PAPER -> PaperChecklistTaskCard(
            tokens = tokens,
            task = task,
            tab = effectiveTab,
            busy = busy,
            accentColor = glowAccent,
            cardBorder = cardBorder,
            containerColor = containerColor,
            contentAlpha = contentAlpha,
            isRoutine = isRoutine,
            isCompletedDisplay = dimProgress > 0.5f,
            timeLabel = entry.scheduledTimeLabel,
            durationLabel = entry.durationLabel,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel
        )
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
    onCancel: () -> Unit,
    onOpenDetails: () -> Unit = {}
) {
    val isRoutine = TaskOverviewOrganizer.isRoutine(task)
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
    val timeLabel = remember(task.id, timeSourceIso) { TaskOverviewOrganizer.formatTimeOnly(timeSourceIso) }
    val durationLabel = remember(task.durationMin) { TaskOverviewOrganizer.formatDuration(task.durationMin) }
    val badges = remember(task, tab, tokens) {
        val taskDate = TaskOverviewOrganizer.parseTaskLocalDate(task.scheduledAtLocalIso)
        val deadlineTag = if (tab == MainTab.PLAN) {
            TaskOverviewOrganizer.formatDeadlineTag(task.deadlineLocalIso, taskDate)
        } else {
            null
        }
        buildList {
            if (isRoutine) {
                add(TaskBadge("Рутина", tokens.accentSecondary, AppIcons.Repeat))
            }
            if (tab == MainTab.PLAN && task.status == "in_progress") {
                val checkLabel = task.checkInAtLocalIso
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "Проверка ${TaskOverviewOrganizer.formatTimeOnly(it)}" }
                    ?: "В работе"
                add(TaskBadge(checkLabel, tokens.accentPrimary))
            }
            if (deadlineTag != null) {
                add(TaskBadge(deadlineTag, tokens.warning))
            }
            if (tab == MainTab.PLAN && task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                add(TaskBadge("Важно", tokens.danger))
            }
            if (tab == MainTab.PLAN && (task.status == "snoozed" || task.snoozeCount > 0)) {
                add(TaskBadge("Перенесено", tokens.textMuted))
            }
            if (!task.notes.isNullOrBlank()) {
                add(TaskBadge("Заметка", tokens.accentSecondary))
            }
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
            containerColor = tokens.surface,
            contentAlpha = 1f,
            isRoutine = isRoutine,
            isCompletedDisplay = tab == MainTab.DONE,
            showInternalBar = true,
            timeLabel = timeLabel,
            durationLabel = durationLabel,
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
            containerColor = tokens.surface,
            contentAlpha = 1f,
            isRoutine = isRoutine,
            isCompletedDisplay = tab == MainTab.DONE,
            showInternalIndicator = true,
            timeLabel = timeLabel,
            durationLabel = durationLabel,
            badges = badges,
            onComplete = onComplete,
            onCancel = onCancel,
            onOpenDetails = onOpenDetails
        )

        AppUiStyle.PAPER -> PaperChecklistTaskCard(
            tokens = tokens,
            task = task,
            tab = tab,
            busy = busy,
            accentColor = barColor,
            cardBorder = cardBorder,
            containerColor = tokens.surface,
            contentAlpha = 1f,
            isRoutine = isRoutine,
            isCompletedDisplay = tab == MainTab.DONE,
            timeLabel = timeLabel,
            durationLabel = durationLabel,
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
    containerColor: Color,
    contentAlpha: Float,
    isRoutine: Boolean,
    isCompletedDisplay: Boolean,
    showInternalBar: Boolean,
    timeLabel: String,
    durationLabel: String,
    badges: List<TaskBadge>,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    ObsidianCard(borderColor = cardBorder, containerColor = containerColor) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showInternalBar) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .size(width = 3.dp, height = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(barColor)
                )
            }

            Column(
                modifier = Modifier.width(52.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isCompletedDisplay) tokens.textMuted else tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = durationLabel,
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
                    style = MaterialTheme.typography.titleSmall.copy(
                        textDecoration = if (isCompletedDisplay) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = when {
                        isCompletedDisplay -> tokens.textMuted
                        isRoutine -> tokens.textPrimary.copy(alpha = 0.85f)
                        else -> tokens.textPrimary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (badges.size == 1) {
                    val badge = badges[0]
                    StatusPill(
                        label = badge.label,
                        color = badge.color,
                        cornerRadius = 999.dp,
                        icon = badge.icon
                    )
                } else if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { badge ->
                            StatusPill(
                                label = badge.label,
                                color = badge.color,
                                cornerRadius = 999.dp,
                                icon = badge.icon
                            )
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
    containerColor: Color,
    contentAlpha: Float,
    isRoutine: Boolean,
    isCompletedDisplay: Boolean,
    showInternalIndicator: Boolean,
    timeLabel: String,
    durationLabel: String,
    badges: List<TaskBadge>,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    onOpenDetails: () -> Unit = {}
) {
    val actionShape = RoundedCornerShape(tokens.controlCorner)

    ObsidianCard(
        borderColor = cardBorder,
        containerColor = containerColor,
        modifier = Modifier.clickable(role = Role.Button, onClick = onOpenDetails)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha }
                .padding(horizontal = 10.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showInternalIndicator) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(railColor)
                )
            }

            Column(
                modifier = Modifier.width(54.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isCompletedDisplay) tokens.textMuted else tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = durationLabel,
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
                    style = MaterialTheme.typography.titleSmall.copy(
                        textDecoration = if (isCompletedDisplay) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = when {
                        isCompletedDisplay -> tokens.textMuted
                        isRoutine -> tokens.textPrimary.copy(alpha = 0.84f)
                        else -> tokens.textPrimary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (badges.size == 1) {
                    val badge = badges[0]
                    StatusPill(
                        label = badge.label,
                        color = badge.color,
                        cornerRadius = 6.dp,
                        icon = badge.icon
                    )
                } else if (badges.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        badges.forEach { badge ->
                            StatusPill(
                                label = badge.label,
                                color = badge.color,
                                cornerRadius = 6.dp,
                                icon = badge.icon
                            )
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
    containerColor: Color,
    contentAlpha: Float,
    isRoutine: Boolean,
    isCompletedDisplay: Boolean,
    timeLabel: String,
    durationLabel: String,
    badges: List<TaskBadge>,
    onComplete: () -> Unit,
    onCancel: () -> Unit
) {
    val isDone = tab == MainTab.DONE
    ObsidianCard(borderColor = cardBorder, containerColor = containerColor) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha }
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
                        textDecoration = if (isCompletedDisplay) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = when {
                        isCompletedDisplay -> tokens.textMuted
                        isRoutine -> tokens.textPrimary.copy(alpha = 0.85f)
                        else -> tokens.textPrimary
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val timeMeta = "$timeLabel · $durationLabel"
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
                    badges.forEach { badge ->
                        StatusPill(
                            label = badge.label,
                            color = badge.color,
                            cornerRadius = 999.dp,
                            icon = badge.icon
                        )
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
    cornerRadius: androidx.compose.ui.unit.Dp,
    icon: ImageVector? = null
) {
    val pillShape = RoundedCornerShape(cornerRadius)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(pillShape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.35f), pillShape)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false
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
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(containerColor)
            .then(
                if (borderColor == Color.Transparent) Modifier else Modifier.border(1.dp, borderColor, shape)
            )
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

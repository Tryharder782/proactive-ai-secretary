package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TasksOverviewResponse
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.onboarding.SetupItem
import ai.lifemanager.escalator.tasks.TaskCompletionConfirmDialog
import ai.lifemanager.escalator.tasks.TaskDetailSheet
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppNavDestination
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.ui.theme.StyleNavigationBar
import ai.lifemanager.escalator.voice.DictationState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun AssistantHomeScreen(
    setupItems: List<SetupItem>,
    coreSetupComplete: Boolean,
    textInput: String,
    onTextInputChange: (String) -> Unit,
    attachments: List<ComposerAttachment>,
    attachmentStatus: String?,
    attachmentStatusIsError: Boolean = false,
    textBusy: Boolean,
    textReply: String?,
    textToolBadge: String?,
    textToolError: Boolean,
    hasActiveTextSession: Boolean,
    activeStudyTaskId: String?,
    dictationState: DictationState,
    manualConfirmationRequired: Boolean = false,
    lastSubmittedPrompt: String?,
    isSpeakingReply: Boolean,
    snackbarMessage: String?,
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSubmitText: () -> Unit,
    onCancelText: () -> Unit,
    onResetTextSession: () -> Unit,
    onToggleVoiceInput: () -> Unit,
    onStopDictation: () -> Unit,
    onToggleSpeakReply: () -> Unit,
    onOpenStudySprint: (String) -> Unit,
    onOpenTodayTasks: () -> Unit,
    onOpenWallet: () -> Unit = {},
    onOpenIdeas: () -> Unit = {},
    onOpenSetup: () -> Unit,
    onSnackbarConsumed: () -> Unit,
    tasksOverview: TasksOverviewResponse? = null,
    taskActionBusy: Boolean = false,
    onStartTask: (TodayTaskItem) -> Unit = {},
    onCompleteTask: (TodayTaskItem, String?) -> Unit = { _, _ -> },
    onUpdateTask: (TodayTaskItem, TaskUpdateRequest) -> Unit = { _, _ -> },
    onCancelTask: (TodayTaskItem, Boolean) -> Unit = { _, _ -> },
    onQuickPrompt: (String) -> Unit = {}
) {
    val missingCount = setupItems.count { it.status != SetupItem.Status.GRANTED }
    val hasTextPanel = textReply != null ||
        textToolBadge != null ||
        activeStudyTaskId != null ||
        hasActiveTextSession ||
        textBusy ||
        !lastSubmittedPrompt.isNullOrBlank()

    AssistantTheme {
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val haptic = LocalHapticFeedback.current
        val density = LocalDensity.current
        val imeOpen = WindowInsets.ime.getBottom(density) > 0
        val summary = remember(tasksOverview) { HomeTaskSpotlight.build(tasksOverview) }
        var confirmingTask by remember { mutableStateOf<TodayTaskItem?>(null) }
        var confirmNote by remember { mutableStateOf("") }
        var detailTaskId by remember { mutableStateOf<String?>(null) }
        val detailTask = remember(tasksOverview, detailTaskId) {
            val targetId = detailTaskId ?: return@remember null
            tasksOverview?.tasks?.firstOrNull { it.id == targetId }
        }

        fun requestSpotlightComplete(task: TodayTaskItem) {
            if (task.deadlineLocalIso != null || (task.status != "in_progress" && task.durationMin >= 20)) {
                confirmNote = ""
                confirmingTask = task
            } else {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCompleteTask(task, null)
            }
        }

        Surface(
            color = tokens.canvas,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .then(
                        if (style == AppUiStyle.OBSIDIAN || imeOpen) {
                            Modifier.navigationBarsPadding()
                        } else {
                            Modifier
                        }
                    )
                    .imePadding()
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = metrics.maxContentWidth)
                            .padding(
                                horizontal = metrics.horizontalPadding,
                                vertical = metrics.verticalPadding
                            ),
                        verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)
                    ) {
                        when (style) {
                            AppUiStyle.OBSIDIAN -> ObsidianHomeHeader(
                                coreSetupComplete = coreSetupComplete,
                                onOpenTodayTasks = onOpenTodayTasks,
                                onOpenIdeas = onOpenIdeas,
                                onOpenSetup = onOpenSetup
                            )

                            AppUiStyle.FOCUS -> FocusHomeHeader(
                                summary = summary,
                                tokens = tokens,
                                onOpenTodayTasks = onOpenTodayTasks
                            )

                            AppUiStyle.PAPER -> PaperHomeHeader(
                                summary = summary,
                                tokens = tokens,
                                onOpenTodayTasks = onOpenTodayTasks
                            )
                        }

                        if (!coreSetupComplete) {
                            SetupWarningBanner(
                                missingCount = missingCount,
                                tokens = tokens,
                                onOpenSetup = onOpenSetup
                            )
                        }

                        if (!hasTextPanel) {
                            when (style) {
                                AppUiStyle.OBSIDIAN -> ObsidianEmptyHero(
                                    tokens = tokens,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                )

                                AppUiStyle.FOCUS -> FocusHomeDashboard(
                                    summary = summary,
                                    tokens = tokens,
                                    busy = taskActionBusy || textBusy,
                                    onStartTask = { task ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onStartTask(task)
                                    },
                                    onCompleteTask = ::requestSpotlightComplete,
                                    onOpenDetails = { task ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        detailTaskId = task.id
                                    },
                                    onQuickPrompt = { prompt ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onQuickPrompt(prompt)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                )

                                AppUiStyle.PAPER -> PaperHomeAgenda(
                                    summary = summary,
                                    tokens = tokens,
                                    busy = taskActionBusy || textBusy,
                                    onStartTask = { task ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onStartTask(task)
                                    },
                                    onCompleteTask = ::requestSpotlightComplete,
                                    onQuickPrompt = { prompt ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onQuickPrompt(prompt)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                )
                            }
                        }

                        snackbarMessage?.let { info ->
                            HomeSnackbarBanner(
                                info = info,
                                tokens = tokens,
                                onDismiss = onSnackbarConsumed
                            )
                        }

                        AssistantComposerCard(
                            text = textInput,
                            onTextChange = onTextInputChange,
                            attachments = attachments,
                            attachmentStatus = attachmentStatus,
                            attachmentStatusIsError = attachmentStatusIsError,
                            busy = textBusy,
                            reply = textReply,
                            toolBadge = textToolBadge,
                            isToolError = textToolError,
                            hasActiveSession = hasActiveTextSession,
                            studyTaskId = activeStudyTaskId,
                            primaryAttachLabel = "Прикрепить фото или файл",
                            onFieldFocused = onStopDictation,
                            onPickMedia = onPickMedia,
                            onPickFiles = onPickFiles,
                            onRemoveAttachment = onRemoveAttachment,
                            onAttachmentMenuOpened = onStopDictation,
                            onSubmit = onSubmitText,
                            onCancel = onCancelText,
                            onResetSession = onResetTextSession,
                            onOpenStudySprint = onOpenStudySprint,
                            isListening = dictationState.isListening,
                            isPaused = dictationState.isPaused,
                            manualConfirmationRequired = manualConfirmationRequired,
                            dictationStatus = if (dictationState.isListening) "Слушаю…" else dictationState.message,
                            dictationError = dictationState.phase == DictationState.Phase.ERROR,
                            onToggleVoiceInput = onToggleVoiceInput,
                            isSpeakingReply = isSpeakingReply,
                            onToggleSpeakReply = onToggleSpeakReply,
                            lastSubmittedPrompt = lastSubmittedPrompt,
                            modifier = if (hasTextPanel) Modifier.weight(1f) else Modifier,
                            fillAvailableHeight = hasTextPanel
                        )
                    }
                }

                if (style != AppUiStyle.OBSIDIAN && !imeOpen) {
                    StyleNavigationBar(
                        current = AppNavDestination.HOME,
                        activeTaskCount = summary.nonRoutinePlanCount,
                        setupNeedsAttention = !coreSetupComplete,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> Unit
                                AppNavDestination.TASKS -> onOpenTodayTasks()
                                AppNavDestination.WALLET -> onOpenWallet()
                                AppNavDestination.IDEAS -> onOpenIdeas()
                                AppNavDestination.SETTINGS -> onOpenSetup()
                            }
                        }
                    )
                }
            }
        }

        confirmingTask?.let { pending ->
            TaskCompletionConfirmDialog(
                task = pending,
                busy = taskActionBusy,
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

        detailTask?.let { task ->
            TaskDetailSheet(
                tokens = tokens,
                task = task,
                busy = taskActionBusy,
                onStartTask = onStartTask,
                onCompleteTask = { target ->
                    detailTaskId = null
                    requestSpotlightComplete(target)
                },
                onUpdateTask = onUpdateTask,
                onCancelTask = onCancelTask,
                onDismiss = { detailTaskId = null }
            )
        }
    }
}

@Composable
private fun ObsidianHomeHeader(
    coreSetupComplete: Boolean,
    onOpenTodayTasks: () -> Unit,
    onOpenIdeas: () -> Unit,
    onOpenSetup: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        ) {
            Text(
                text = "Секретарь",
                style = MaterialTheme.typography.headlineSmall,
                color = AssistantPalette.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = AppIcons.Sparkle,
                contentDescription = null,
                tint = AssistantPalette.AccentBlue,
                modifier = Modifier.size(16.dp)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NavCircleIcon(
                icon = AppIcons.Tasks,
                label = "Задачи",
                onClick = onOpenTodayTasks
            )
            NavCircleIcon(
                icon = AppIcons.Lightbulb,
                label = "Идеи",
                onClick = onOpenIdeas
            )
            NavCircleIcon(
                icon = AppIcons.Settings,
                label = "Настройки",
                showAttentionDot = !coreSetupComplete,
                onClick = onOpenSetup
            )
        }
    }
}

@Composable
private fun FocusHomeHeader(
    summary: HomeTaskSpotlight.Summary,
    tokens: AssistantThemeTokens,
    onOpenTodayTasks: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Секретарь",
            style = MaterialTheme.typography.headlineSmall,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )

        Surface(
            shape = RoundedCornerShape(tokens.chipCorner),
            color = tokens.surfaceElevated,
            border = BorderStroke(1.dp, tokens.borderStrong),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(tokens.chipCorner))
                .semantics { contentDescription = "Задачи" }
                .clickable(role = Role.Button, onClick = onOpenTodayTasks)
        ) {
            Box(contentAlignment = Alignment.Center) {
                val badgeText = if (summary.activeCount > 0) {
                    "АКТ ${summary.activeCount} · ПЛАН ${summary.nonRoutinePlanCount}"
                } else {
                    "ПЛАН ${summary.nonRoutinePlanCount}"
                }
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = if (summary.activeCount > 0) tokens.accentPrimary else tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun PaperHomeHeader(
    summary: HomeTaskSpotlight.Summary,
    tokens: AssistantThemeTokens,
    onOpenTodayTasks: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summary.greeting,
            style = MaterialTheme.typography.headlineSmall,
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = tokens.surface,
            shadowElevation = 2.dp,
            border = BorderStroke(1.dp, tokens.borderSubtle),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(999.dp))
                .semantics { contentDescription = "Задачи" }
                .clickable(role = Role.Button, onClick = onOpenTodayTasks)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (summary.activeCount > 0) tokens.accentPrimary else tokens.success)
                )
                val pillLabel = if (summary.totalTodayCount > 0) {
                    "Сегодня ${summary.doneTodayCount}/${summary.totalTodayCount}"
                } else {
                    "План · ${summary.nonRoutinePlanCount}"
                }
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SetupWarningBanner(
    missingCount: Int,
    tokens: AssistantThemeTokens,
    onOpenSetup: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.warning.copy(alpha = if (tokens.isDark) 0.10f else 0.12f),
        border = BorderStroke(1.dp, tokens.warning.copy(alpha = 0.40f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(tokens.controlCorner))
            .clickable(role = Role.Button, onClick = onOpenSetup)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Базовые разрешения не завершены ($missingCount)",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.warning,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Нужны для напоминаний поверх экрана и микрофона",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "Открыть",
                style = MaterialTheme.typography.labelLarge,
                color = tokens.warning,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun ObsidianEmptyHero(
    tokens: AssistantThemeTokens,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 24.dp)
        ) {
            Icon(
                imageVector = AppIcons.Sparkle,
                contentDescription = null,
                tint = tokens.accentPrimary,
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = "Чем помочь?",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Нажмите на микрофон или напишите сообщение",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun FocusHomeDashboard(
    summary: HomeTaskSpotlight.Summary,
    tokens: AssistantThemeTokens,
    busy: Boolean,
    onStartTask: (TodayTaskItem) -> Unit,
    onCompleteTask: (TodayTaskItem) -> Unit,
    onOpenDetails: (TodayTaskItem) -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val quickCommands = remember {
        listOf("План на сегодня", "Что горит?", "Погода")
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomStart
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val task = summary.spotlightTask
            if (task != null) {
                val stripeColor = when {
                    task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK -> tokens.danger
                    summary.isSpotlightActive -> tokens.accentPrimary
                    else -> tokens.accentSecondary
                }
                ObsidianCard(
                    borderColor = stripeColor.copy(alpha = 0.55f),
                    containerColor = tokens.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpenDetails(task) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawRect(
                                    color = stripeColor,
                                    size = Size(3.dp.toPx(), size.height)
                                )
                            }
                            .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val eyebrow = buildString {
                            append(if (summary.isSpotlightActive) "СЕЙЧАС В ФОКУСЕ" else "БЛИЖАЙШАЯ ЗАДАЧА")
                            summary.spotlightDatePrefix?.let { append(" · $it") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = eyebrow,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = stripeColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (task.status == "in_progress") {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = tokens.accentPrimary.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "В РАБОТЕ",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                        color = tokens.accentPrimary,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = TaskOverviewOrganizer.formatTimeOnly(task.scheduledAtLocalIso),
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = tokens.textPrimary,
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                text = "· ${TaskOverviewOrganizer.formatDuration(task.durationMin)}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.textSecondary,
                                modifier = Modifier.alignByBaseline()
                            )
                            val taskDate = TaskOverviewOrganizer.parseTaskLocalDate(task.scheduledAtLocalIso)
                            TaskOverviewOrganizer.formatDeadlineTag(task.deadlineLocalIso, taskDate)?.let { dl ->
                                Text(
                                    text = "· $dl",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.warning,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.alignByBaseline()
                                )
                            }
                        }

                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = tokens.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (task.status != "in_progress") {
                                Button(
                                    onClick = { onStartTask(task) },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.accentPrimary,
                                        contentColor = tokens.onAccent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Play,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Начать",
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onCompleteTask(task) },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    border = BorderStroke(1.dp, tokens.success.copy(alpha = 0.55f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.success),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Готово",
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                            } else {
                                Button(
                                    onClick = { onCompleteTask(task) },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.success,
                                        contentColor = tokens.onSuccess
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Готово",
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                ObsidianCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "СВОБОДНОЕ ОКНО",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.success
                        )
                        Text(
                            text = "Активных задач на сейчас нет",
                            style = MaterialTheme.typography.titleMedium,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Продиктуйте новое дело или задайте вопрос ниже.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textMuted
                        )
                    }
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(quickCommands) { prompt ->
                    Surface(
                        shape = RoundedCornerShape(tokens.chipCorner),
                        color = tokens.surfaceElevated,
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(tokens.chipCorner))
                            .clickable(enabled = !busy, role = Role.Button) { onQuickPrompt(prompt) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelLarge,
                                color = tokens.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaperHomeAgenda(
    summary: HomeTaskSpotlight.Summary,
    tokens: AssistantThemeTokens,
    busy: Boolean,
    onStartTask: (TodayTaskItem) -> Unit,
    onCompleteTask: (TodayTaskItem) -> Unit,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val quickPrompts = remember {
        listOf("План на сегодня", "Какие дедлайны?", "Погода")
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val task = summary.spotlightTask
            if (task != null) {
                ObsidianCard(
                    borderColor = if (summary.isSpotlightActive) {
                        tokens.accentPrimary.copy(alpha = 0.35f)
                    } else {
                        tokens.borderSubtle
                    },
                    containerColor = tokens.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .semantics { contentDescription = "Выполнено: ${task.title}" }
                                .clickable(enabled = !busy, role = Role.Button) { onCompleteTask(task) }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .border(
                                        width = 2.dp,
                                        color = if (summary.isSpotlightActive) tokens.accentPrimary else tokens.borderStrong,
                                        shape = CircleShape
                                    )
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val eyebrow = buildString {
                                append(if (summary.isSpotlightActive) "Активное дело" else "Ближайшее дело")
                                summary.spotlightDatePrefix?.let { append(" · $it") }
                            }
                            Text(
                                text = eyebrow,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (summary.isSpotlightActive) tokens.accentPrimary else tokens.textMuted,
                                maxLines = 1
                            )
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val taskDate = TaskOverviewOrganizer.parseTaskLocalDate(task.scheduledAtLocalIso)
                            val deadline = TaskOverviewOrganizer.formatDeadlineTag(task.deadlineLocalIso, taskDate)
                            val meta = buildString {
                                append(TaskOverviewOrganizer.formatTimeOnly(task.scheduledAtLocalIso))
                                append(" · ")
                                append(TaskOverviewOrganizer.formatDuration(task.durationMin))
                                deadline?.let { append(" · $it") }
                            }
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (task.status != "in_progress") {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = tokens.accentPrimary.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(enabled = !busy, role = Role.Button) { onStartTask(task) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Начать",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = tokens.accentPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                ObsidianCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Sparkle,
                            contentDescription = null,
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = "День свободен",
                            style = MaterialTheme.typography.titleLarge,
                            color = tokens.textPrimary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Запланируйте дело голосом или напишите вопрос ниже.",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textMuted,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(quickPrompts) { prompt ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tokens.surface,
                        shadowElevation = 1.dp,
                        border = BorderStroke(1.dp, tokens.borderSubtle),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !busy, role = Role.Button) { onQuickPrompt(prompt) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelLarge,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSnackbarBanner(
    info: String,
    tokens: AssistantThemeTokens,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderStrong),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = info,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = CircleShape,
                color = tokens.surfaceInteractive,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Скрыть" }
                    .clickable(role = Role.Button, onClick = onDismiss)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun NavCircleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    showAttentionDot: Boolean = false,
    onClick: () -> Unit
) {
    Box(modifier = Modifier.size(40.dp)) {
        Surface(
            shape = CircleShape,
            color = AssistantPalette.Surface,
            border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .semantics { contentDescription = label }
                .clickable(role = Role.Button, onClick = onClick)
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
        if (showAttentionDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(AssistantPalette.Warning)
            )
        }
    }
}

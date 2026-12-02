package ai.lifemanager.escalator.ideas

import ai.lifemanager.escalator.net.dto.IdeaItem
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppNavDestination
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.ui.theme.StyleNavigationBar
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeasScreen(
    ideas: List<IdeaItem>,
    busy: Boolean,
    message: String?,
    activeTaskCount: Int = 0,
    onRefresh: () -> Unit,
    onCreateIdea: (title: String, body: String, tag: String?, pinned: Boolean) -> Unit,
    onUpdateIdea: (idea: IdeaItem, title: String, body: String, tag: String?, pinned: Boolean) -> Unit,
    onTogglePin: (IdeaItem) -> Unit,
    onToggleArchive: (IdeaItem) -> Unit,
    onDeleteIdea: (IdeaItem) -> Unit,
    onBack: () -> Unit,
    onOpenTodayTasks: (() -> Unit)? = null,
    onOpenWallet: (() -> Unit)? = null,
    onOpenSetup: (() -> Unit)? = null,
    setupNeedsAttention: Boolean = false
) {
    val snackbar = remember { SnackbarHostState() }
    var pullRefreshing by remember { mutableStateOf(false) }
    var showArchived by remember { mutableStateOf(false) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var editorVisible by remember { mutableStateOf(false) }
    var editingIdea by remember { mutableStateOf<IdeaItem?>(null) }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }
    LaunchedEffect(busy) {
        if (!busy) pullRefreshing = false
    }

    val feed = remember(ideas, selectedTag, showArchived, searchQuery) {
        IdeasOrganizer.organize(
            items = ideas,
            selectedTag = selectedTag,
            showArchived = showArchived,
            query = searchQuery
        )
    }

    LaunchedEffect(feed.availableTags) {
        val current = selectedTag
        if (current != null && feed.availableTags.none { it.equals(current, ignoreCase = true) }) {
            selectedTag = null
        }
    }

    val showSearch = (if (showArchived) feed.archivedCount else feed.activeCount) >= 4 || searchQuery.isNotEmpty()
    val pullToRefreshState = rememberPullToRefreshState()
    val isPullRefreshing = pullRefreshing && busy

    AssistantTheme {
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val haptic = LocalHapticFeedback.current
        val showBottomNav = style != AppUiStyle.OBSIDIAN && onOpenTodayTasks != null && onOpenSetup != null
        val fabShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape

        Scaffold(
            containerColor = tokens.canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                Surface(
                    shape = fabShape,
                    color = tokens.accentPrimary,
                    shadowElevation = if (style == AppUiStyle.PAPER) 6.dp else 4.dp,
                    modifier = Modifier
                        .then(if (showBottomNav) Modifier else Modifier.navigationBarsPadding())
                        .size(56.dp)
                        .clip(fabShape)
                        .semantics { contentDescription = "Новая идея" }
                        .clickable(role = Role.Button) {
                            if (style != AppUiStyle.OBSIDIAN) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            editingIdea = null
                            editorVisible = true
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Plus,
                            contentDescription = null,
                            tint = tokens.onAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            },
            bottomBar = {
                if (showBottomNav) {
                    StyleNavigationBar(
                        current = AppNavDestination.IDEAS,
                        activeTaskCount = activeTaskCount,
                        setupNeedsAttention = setupNeedsAttention,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> onBack()
                                AppNavDestination.TASKS -> onOpenTodayTasks?.invoke()
                                AppNavDestination.WALLET -> onOpenWallet?.invoke()
                                AppNavDestination.IDEAS -> Unit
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
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "ideas-header", contentType = "header") {
                            IdeasHeader(
                                style = style,
                                tokens = tokens,
                                showBackButton = !showBottomNav,
                                showArchived = showArchived,
                                archivedCount = feed.archivedCount,
                                onBack = onBack,
                                onToggleArchiveView = {
                                    if (style != AppUiStyle.OBSIDIAN) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    showArchived = !showArchived
                                    selectedTag = null
                                }
                            )
                        }

                        if (showSearch) {
                            item(key = "ideas-search", contentType = "search") {
                                IdeasSearchField(
                                    style = style,
                                    tokens = tokens,
                                    query = searchQuery,
                                    onQueryChange = { searchQuery = it }
                                )
                            }
                        }

                        if (feed.availableTags.isNotEmpty()) {
                            item(key = "ideas-tags", contentType = "tags") {
                                IdeasTagFilterRow(
                                    style = style,
                                    tokens = tokens,
                                    tags = feed.availableTags,
                                    selectedTag = selectedTag,
                                    onSelectTag = { next ->
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        selectedTag = next
                                    }
                                )
                            }
                        }

                        if (feed.visibleItems.isEmpty()) {
                            item(key = "ideas-empty", contentType = "empty") {
                                IdeasEmptyState(
                                    tokens = tokens,
                                    showArchived = showArchived,
                                    hasFilter = selectedTag != null || searchQuery.isNotBlank()
                                )
                            }
                        } else {
                            items(
                                items = feed.visibleItems,
                                key = { it.id },
                                contentType = { "idea-card" }
                            ) { idea ->
                                IdeaCard(
                                    style = style,
                                    tokens = tokens,
                                    idea = idea,
                                    busy = busy,
                                    onOpen = {
                                        editingIdea = idea
                                        editorVisible = true
                                    },
                                    onTogglePin = {
                                        if (style != AppUiStyle.OBSIDIAN) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        onTogglePin(idea)
                                    }
                                )
                            }
                        }

                        item(key = "ideas-fab-spacer", contentType = "spacer") {
                            Spacer(modifier = Modifier.height(76.dp))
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

        if (editorVisible) {
            IdeaEditorSheet(
                style = style,
                tokens = tokens,
                editingIdea = editingIdea,
                availableTags = feed.availableTags,
                busy = busy,
                onSave = { title, body, tag, pinned ->
                    val current = editingIdea
                    if (current == null) {
                        onCreateIdea(title, body, tag, pinned)
                    } else {
                        onUpdateIdea(current, title, body, tag, pinned)
                    }
                    editorVisible = false
                    editingIdea = null
                },
                onToggleArchive = editingIdea?.let { item ->
                    {
                        onToggleArchive(item)
                        editorVisible = false
                        editingIdea = null
                    }
                },
                onDelete = editingIdea?.let { item ->
                    {
                        onDeleteIdea(item)
                        editorVisible = false
                        editingIdea = null
                    }
                },
                onDismiss = {
                    editorVisible = false
                    editingIdea = null
                }
            )
        }
    }
}

@Composable
private fun IdeasHeader(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    showBackButton: Boolean,
    showArchived: Boolean,
    archivedCount: Int,
    onBack: () -> Unit,
    onToggleArchiveView: () -> Unit
) {
    val iconShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val iconSize = if (style == AppUiStyle.OBSIDIAN) 38.dp else 48.dp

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
                IdeasHeaderIcon(
                    icon = AppIcons.Back,
                    description = "Назад",
                    shape = iconShape,
                    size = iconSize,
                    containerColor = tokens.surface,
                    borderColor = tokens.borderSubtle,
                    tint = tokens.textPrimary,
                    elevation = if (style == AppUiStyle.PAPER) 2.dp else 0.dp,
                    onClick = onBack
                )
            }
            Text(
                text = if (showArchived) "Архив идей" else "Идеи",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        if (archivedCount > 0 || showArchived) {
            IdeasHeaderIcon(
                icon = AppIcons.Archive,
                description = if (showArchived) "Вернуться к активным идеям" else "Открыть архив идей",
                shape = iconShape,
                size = iconSize,
                containerColor = if (showArchived) tokens.accentPrimary.copy(alpha = 0.14f) else tokens.surface,
                borderColor = if (showArchived) tokens.accentPrimary.copy(alpha = 0.6f) else tokens.borderSubtle,
                tint = if (showArchived) tokens.accentPrimary else tokens.textSecondary,
                elevation = if (style == AppUiStyle.PAPER) 2.dp else 0.dp,
                onClick = onToggleArchiveView
            )
        }
    }
}

@Composable
private fun IdeasHeaderIcon(
    icon: ImageVector,
    description: String,
    shape: Shape,
    size: Dp,
    containerColor: Color,
    borderColor: Color,
    tint: Color,
    elevation: Dp,
    onClick: () -> Unit
) {
    Surface(
        shape = shape,
        color = containerColor,
        shadowElevation = elevation,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .size(size)
            .clip(shape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick)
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

@Composable
private fun IdeasSearchField(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text("Поиск по идеям и тегам…") },
        singleLine = true,
        trailingIcon = if (query.isNotEmpty()) {
            {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = "Очистить поиск" }
                        .clickable(role = Role.Button) { onQueryChange("") }
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = null,
                        tint = tokens.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        } else null,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = if (style == AppUiStyle.PAPER) tokens.surface else tokens.surfaceElevated,
            unfocusedContainerColor = if (style == AppUiStyle.PAPER) tokens.surface else tokens.surfaceElevated,
            focusedTextColor = tokens.textPrimary,
            unfocusedTextColor = tokens.textPrimary,
            focusedBorderColor = tokens.accentPrimary,
            unfocusedBorderColor = tokens.borderSubtle,
            cursorColor = tokens.accentPrimary
        ),
        shape = RoundedCornerShape(tokens.controlCorner),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun IdeasTagFilterRow(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    tags: List<String>,
    selectedTag: String?,
    onSelectTag: (String?) -> Unit
) {
    val chipShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 8.dp else 999.dp)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    ) {
        IdeaTagChip(
            label = "Все",
            selected = selectedTag == null,
            style = style,
            tokens = tokens,
            shape = chipShape,
            onClick = { onSelectTag(null) }
        )
        tags.forEach { tag ->
            val selected = selectedTag.equals(tag, ignoreCase = true)
            IdeaTagChip(
                label = tag,
                selected = selected,
                style = style,
                tokens = tokens,
                shape = chipShape,
                onClick = { onSelectTag(if (selected) null else tag) }
            )
        }
    }
}

@Composable
private fun IdeaTagChip(
    label: String,
    selected: Boolean,
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    shape: Shape,
    onClick: () -> Unit
) {
    val bg = when {
        selected && style == AppUiStyle.PAPER -> tokens.textPrimary
        selected -> tokens.accentPrimary.copy(alpha = 0.16f)
        else -> tokens.surface
    }
    val border = when {
        selected && style == AppUiStyle.PAPER -> tokens.textPrimary
        selected -> tokens.accentPrimary.copy(alpha = 0.7f)
        else -> tokens.borderSubtle
    }
    val fg = when {
        selected && style == AppUiStyle.PAPER -> tokens.surface
        selected -> tokens.accentPrimary
        else -> tokens.textSecondary
    }
    Surface(
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = fg,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun IdeaCard(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    idea: IdeaItem,
    busy: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit
) {
    val borderColor = if (idea.pinned) tokens.accentPrimary.copy(alpha = 0.45f) else tokens.borderSubtle
    val pinShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(8.dp) else CircleShape
    val dateLabel = remember(idea.updatedAtIso) { IdeasOrganizer.formatDate(idea.updatedAtIso) }

    ObsidianCard(
        borderColor = borderColor,
        modifier = Modifier.clickable(enabled = !busy, role = Role.Button, onClick = onOpen)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 15.dp, end = 8.dp, top = 12.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).padding(end = 4.dp)
                ) {
                    idea.tag?.takeIf { it.isNotBlank() }?.let { tag ->
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = tokens.accentPrimary.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.accentPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (dateLabel.isNotEmpty()) {
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.labelMedium.let {
                                if (tokens.useMonospaceTime) it.copy(fontFamily = FontFamily.Monospace) else it
                            },
                            color = tokens.textMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(pinShape)
                        .semantics {
                            contentDescription = if (idea.pinned) "Открепить идею" else "Закрепить идею"
                        }
                        .clickable(enabled = !busy, role = Role.Button, onClick = onTogglePin)
                ) {
                    Icon(
                        imageVector = AppIcons.Pin,
                        contentDescription = null,
                        tint = if (idea.pinned) tokens.accentPrimary else tokens.textMuted,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 7.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = idea.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textPrimary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (idea.body.isNotBlank()) {
                    Text(
                        text = idea.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun IdeasEmptyState(
    tokens: AssistantThemeTokens,
    showArchived: Boolean,
    hasFilter: Boolean
) {
    val (title, subtitle) = when {
        hasFilter -> "Ничего не найдено" to "Попробуйте сбросить тег или изменить поисковый запрос."
        showArchived -> "Архив идей пуст" to "Сюда попадают идеи, которые вы решили отложить в сторону."
        else -> "Пока нет сохранённых идей" to "Нажмите «+» внизу или скажите секретарю: «Запиши идею…»"
    }
    ObsidianCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textSecondary
            )
        }
    }
}

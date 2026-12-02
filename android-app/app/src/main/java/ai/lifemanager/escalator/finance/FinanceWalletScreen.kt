package ai.lifemanager.escalator.finance

import ai.lifemanager.escalator.net.dto.FinanceCategoryBreakdownItem
import ai.lifemanager.escalator.net.dto.FinanceOverviewResponse
import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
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
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinanceWalletScreen(
    overview: FinanceOverviewResponse?,
    selectedRange: String,
    busy: Boolean,
    message: String?,
    activeTaskCount: Int = 0,
    onSelectRange: (String) -> Unit,
    onRefresh: () -> Unit,
    onCreateTransaction: (
        kind: String,
        category: String,
        title: String,
        amount: Double,
        currency: String,
        note: String
    ) -> Unit,
    onUpdateTransaction: (
        tx: FinanceTransactionItem,
        kind: String,
        category: String,
        title: String,
        amount: Double,
        currency: String,
        note: String
    ) -> Unit,
    onDeleteTransaction: (FinanceTransactionItem) -> Unit,
    onUpdateSettings: (
        baseCurrency: String,
        monthlyLimit: Double?,
        clearLimit: Boolean,
        nightlyAdviceEnabled: Boolean
    ) -> Unit,
    onQuickVoiceLog: () -> Unit,
    onBack: () -> Unit,
    onOpenTodayTasks: (() -> Unit)? = null,
    onOpenIdeas: (() -> Unit)? = null,
    onOpenSetup: (() -> Unit)? = null,
    setupNeedsAttention: Boolean = false
) {
    val snackbar = remember { SnackbarHostState() }
    var pullRefreshing by remember { mutableStateOf(false) }
    var breakdownMode by remember { mutableStateOf("debit") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var showAllCategories by remember { mutableStateOf(false) }
    var showTxSheet by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<FinanceTransactionItem?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }
    LaunchedEffect(busy) { if (!busy) pullRefreshing = false }

    val pullState = rememberPullToRefreshState()
    val isPullRefreshing = pullRefreshing && busy

    val visibleCategories = remember(overview, breakdownMode) {
        if (overview == null) emptyList()
        else if (breakdownMode == "credit") overview.incomeCategories else overview.expenseCategories
    }

    LaunchedEffect(visibleCategories) {
        val current = selectedCategory ?: return@LaunchedEffect
        if (visibleCategories.none { it.category == current }) {
            selectedCategory = null
        }
    }

    val filteredTransactions = remember(overview, selectedCategory) {
        val list = overview?.transactions.orEmpty()
        val filter = selectedCategory
        if (filter == null) list else list.filter { it.category == filter }
    }
    val dayGroups = remember(filteredTransactions) {
        FinanceFormatter.groupTransactionsByDay(filteredTransactions, LocalDate.now())
    }

    AssistantTheme {
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val showBottomNav = style != AppUiStyle.OBSIDIAN && onOpenSetup != null

        Scaffold(
            containerColor = tokens.canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = tokens.accentPrimary,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .then(if (showBottomNav) Modifier else Modifier.navigationBarsPadding())
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = onQuickVoiceLog)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Mic,
                            contentDescription = null,
                            tint = tokens.onAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Сказать трату",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.onAccent,
                            maxLines = 1
                        )
                    }
                }
            },
            bottomBar = {
                if (showBottomNav) {
                    StyleNavigationBar(
                        current = AppNavDestination.WALLET,
                        activeTaskCount = activeTaskCount,
                        setupNeedsAttention = setupNeedsAttention,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> onBack()
                                AppNavDestination.TASKS -> onOpenTodayTasks?.invoke()
                                AppNavDestination.WALLET -> Unit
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
                        pullRefreshing = true
                        onRefresh()
                    },
                    state = pullState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = isPullRefreshing,
                            color = tokens.accentPrimary,
                            containerColor = tokens.surfaceElevated,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = metrics.maxContentWidth)
                            .align(Alignment.TopCenter)
                            .padding(horizontal = metrics.horizontalPadding, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WalletHeader(
                            periodLabel = overview?.periodLabelRu,
                            tokens = tokens,
                            onAddClick = {
                                editingTx = null
                                showTxSheet = true
                            },
                            onSettingsClick = { showSettingsSheet = true }
                        )

                        FleetingThinkingBar(
                            active = busy && !isPullRefreshing,
                            flareKey = overview?.generatedAtLocalIso
                        )

                        PeriodSwitchRow(
                            selectedRange = selectedRange,
                            tokens = tokens,
                            onSelectRange = onSelectRange
                        )

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 84.dp)
                        ) {
                            if (overview == null) {
                                item(key = "loading_wallet") {
                                    EmptyWalletCard(
                                        busy = busy,
                                        tokens = tokens,
                                        onQuickVoiceLog = onQuickVoiceLog,
                                        onManualAdd = {
                                            editingTx = null
                                            showTxSheet = true
                                        }
                                    )
                                }
                            } else {
                                item(key = "hero_card") {
                                    WalletHeroCard(
                                        overview = overview,
                                        tokens = tokens,
                                        onOpenSettings = { showSettingsSheet = true }
                                    )
                                }

                                if (overview.expenseCategories.isNotEmpty() || overview.incomeCategories.isNotEmpty()) {
                                    item(key = "breakdown_card") {
                                        CategoryBreakdownCard(
                                            overview = overview,
                                            mode = breakdownMode,
                                            categories = visibleCategories,
                                            selectedCategory = selectedCategory,
                                            showAll = showAllCategories,
                                            tokens = tokens,
                                            onSelectMode = {
                                                breakdownMode = it
                                                selectedCategory = null
                                                showAllCategories = false
                                            },
                                            onToggleCategory = { code ->
                                                selectedCategory = if (selectedCategory == code) null else code
                                            },
                                            onToggleShowAll = { showAllCategories = !showAllCategories }
                                        )
                                    }
                                }

                                if (selectedCategory != null) {
                                    item(key = "active_filter") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Фильтр: ${FinanceFormatter.categoryLabel(selectedCategory!!)}",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = tokens.accentPrimary
                                            )
                                            TextButton(onClick = { selectedCategory = null }) {
                                                Text("Показать все")
                                            }
                                        }
                                    }
                                }

                                if (dayGroups.isEmpty()) {
                                    item(key = "empty_feed") {
                                        EmptyWalletCard(
                                            busy = busy,
                                            tokens = tokens,
                                            onQuickVoiceLog = onQuickVoiceLog,
                                            onManualAdd = {
                                                editingTx = null
                                                showTxSheet = true
                                            }
                                        )
                                    }
                                } else {
                                    for ((dayTitle, dayItems) in dayGroups) {
                                        item(key = "day_$dayTitle") {
                                            Text(
                                                text = dayTitle.uppercase(),
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = tokens.textMuted,
                                                modifier = Modifier.padding(top = 4.dp, start = 2.dp)
                                            )
                                        }
                                        items(dayItems, key = { it.id }) { tx ->
                                            TransactionRowCard(
                                                tx = tx,
                                                tokens = tokens,
                                                onClick = {
                                                    editingTx = tx
                                                    showTxSheet = true
                                                }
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
    }

    if (showTxSheet) {
        FinanceTransactionSheet(
            editing = editingTx,
            defaultCurrency = overview?.baseCurrency ?: "JPY",
            busy = busy,
            onSave = { kind, category, title, amount, currency, note ->
                val target = editingTx
                showTxSheet = false
                editingTx = null
                if (target == null) {
                    onCreateTransaction(kind, category, title, amount, currency, note)
                } else {
                    onUpdateTransaction(target, kind, category, title, amount, currency, note)
                }
            },
            onDelete = editingTx?.let { target ->
                {
                    showTxSheet = false
                    editingTx = null
                    onDeleteTransaction(target)
                }
            },
            onDismiss = {
                showTxSheet = false
                editingTx = null
            }
        )
    }

    if (showSettingsSheet) {
        FinanceSettingsSheet(
            settings = overview?.settings,
            busy = busy,
            onSave = { baseCurrency, monthlyLimit, clearLimit, nightlyAdvice ->
                showSettingsSheet = false
                onUpdateSettings(baseCurrency, monthlyLimit, clearLimit, nightlyAdvice)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun WalletHeader(
    periodLabel: String?,
    tokens: AssistantThemeTokens,
    onAddClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Бюджет",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!periodLabel.isNullOrBlank()) {
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                    maxLines = 1
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HeaderIconChip(
                icon = AppIcons.Plus,
                description = "Добавить операцию вручную",
                tokens = tokens,
                onClick = onAddClick
            )
            HeaderIconChip(
                icon = AppIcons.Settings,
                description = "Настройки кошелька",
                tokens = tokens,
                onClick = onSettingsClick
            )
        }
    }
}

@Composable
private fun HeaderIconChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tokens: AssistantThemeTokens,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(tokens.controlCorner)
    Surface(
        shape = shape,
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier
            .size(40.dp)
            .clip(shape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick)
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
private fun PeriodSwitchRow(
    selectedRange: String,
    tokens: AssistantThemeTokens,
    onSelectRange: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(tokens.chipCorner),
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("week" to "Неделя", "month" to "Месяц").forEach { (key, label) ->
                val selected = selectedRange == key
                Surface(
                    shape = RoundedCornerShape(tokens.chipCorner),
                    color = if (selected) tokens.surfaceInteractive else Color.Transparent,
                    border = if (selected) BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(tokens.chipCorner))
                        .clickable(role = Role.Tab) { if (!selected) onSelectRange(key) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) tokens.accentPrimary else tokens.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WalletHeroCard(
    overview: FinanceOverviewResponse,
    tokens: AssistantThemeTokens,
    onOpenSettings: () -> Unit
) {
    val isPositive = overview.heroAmountBase >= 0.0
    val heroColor = if (isPositive) tokens.success else tokens.danger
    val borderColor = if (isPositive) tokens.borderSubtle else tokens.danger.copy(alpha = 0.45f)

    ObsidianCard(borderColor = borderColor) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = FinanceFormatter.heroTitle(overview),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = tokens.textMuted
                )
                Text(
                    text = overview.baseCurrency,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textMuted,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onOpenSettings)
                )
            }

            Text(
                text = FinanceFormatter.formatMoney(
                    overview.heroAmountBase,
                    overview.baseCurrency,
                    signed = true
                ),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = heroColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = FinanceFormatter.heroSubtitle(overview),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )

            overview.spentFraction?.let { ratio ->
                PaceBar(
                    spentFraction = ratio.toFloat(),
                    elapsedFraction = overview.elapsedFraction.toFloat(),
                    tokens = tokens
                )
            }

            HorizontalDivider(color = tokens.borderSubtle)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Доход ↑",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                    Text(
                        text = FinanceFormatter.formatMoney(overview.totalIncomeBase, overview.baseCurrency),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.success
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Расход ↓",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                    Text(
                        text = FinanceFormatter.formatMoney(overview.totalExpenseBase, overview.baseCurrency),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun PaceBar(
    spentFraction: Float,
    elapsedFraction: Float,
    tokens: AssistantThemeTokens
) {
    val fillColor = when {
        spentFraction > 1.0f -> tokens.danger
        spentFraction > elapsedFraction + 0.12f || spentFraction > 0.80f -> tokens.warning
        else -> tokens.success
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
        ) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(
                color = tokens.surfaceInteractive,
                cornerRadius = radius
            )
            val fillW = size.width * spentFraction.coerceIn(0f, 1f)
            if (fillW > 0f) {
                drawRoundRect(
                    color = fillColor,
                    size = Size(fillW, size.height),
                    cornerRadius = radius
                )
            }
            val markerX = (size.width * elapsedFraction.coerceIn(0.02f, 0.98f))
            drawLine(
                color = tokens.textPrimary,
                start = Offset(markerX, -2.dp.toPx()),
                end = Offset(markerX, size.height + 2.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Использовано ${(spentFraction * 100f).roundToInt().coerceAtLeast(0)}%",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
            Text(
                text = "│ сегодня",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
        }
    }
}

@Composable
private fun CategoryBreakdownCard(
    overview: FinanceOverviewResponse,
    mode: String,
    categories: List<FinanceCategoryBreakdownItem>,
    selectedCategory: String?,
    showAll: Boolean,
    tokens: AssistantThemeTokens,
    onSelectMode: (String) -> Unit,
    onToggleCategory: (String) -> Unit,
    onToggleShowAll: () -> Unit
) {
    val bothSides = overview.expenseCategories.isNotEmpty() && overview.incomeCategories.isNotEmpty()
    val displayed = if (showAll || categories.size <= 4) categories else categories.take(4)

    ObsidianCard(borderColor = tokens.borderSubtle) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (mode == "credit") "Откуда пришли деньги" else "Куда уходят деньги",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.textPrimary
                )
                if (bothSides) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("debit" to "Траты", "credit" to "Доходы").forEach { (key, label) ->
                            val active = mode == key
                            Surface(
                                shape = RoundedCornerShape(tokens.chipCorner),
                                color = if (active) tokens.surfaceInteractive else Color.Transparent,
                                border = BorderStroke(1.dp, if (active) tokens.borderStrong else tokens.borderSubtle),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(tokens.chipCorner))
                                    .clickable(role = Role.Tab) { onSelectMode(key) }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (active) tokens.textPrimary else tokens.textMuted,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (categories.isNotEmpty()) {
                SegmentedCategoryBar(categories = categories, tokens = tokens)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    displayed.forEach { cat ->
                        val catColor = FinanceFormatter.categoryColor(cat.category)
                        val selected = selectedCategory == cat.category
                        val pct = cat.sharePct.roundToInt().coerceIn(0, 100)
                        Surface(
                            shape = RoundedCornerShape(tokens.controlCorner),
                            color = if (selected) catColor.copy(alpha = 0.14f) else Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(tokens.controlCorner))
                                .clickable(role = Role.Button) { onToggleCategory(cat.category) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(catColor)
                                )
                                Text(
                                    text = cat.labelRu,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = tokens.textMuted
                                )
                                Text(
                                    text = FinanceFormatter.formatMoney(cat.amountBase, overview.baseCurrency),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = tokens.textPrimary
                                )
                            }
                        }
                    }
                }
                if (categories.size > 4) {
                    TextButton(
                        onClick = onToggleShowAll,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (showAll) "Свернуть" else "Ещё ${categories.size - 4} категории",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.accentPrimary
                        )
                    }
                }
            } else {
                Text(
                    text = "Пока нет записей в этом разделе.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted
                )
            }
        }
    }
}

@Composable
private fun SegmentedCategoryBar(
    categories: List<FinanceCategoryBreakdownItem>,
    tokens: AssistantThemeTokens
) {
    val total = categories.sumOf { it.amountBase }.coerceAtLeast(0.01)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
    ) {
        val gap = if (categories.size > 1) 3.dp.toPx() else 0f
        val availableWidth = (size.width - gap * (categories.size - 1)).coerceAtLeast(1f)
        var x = 0f
        categories.forEach { cat ->
            val segW = (availableWidth * (cat.amountBase / total).toFloat()).coerceAtLeast(4.dp.toPx())
            drawRoundRect(
                color = FinanceFormatter.categoryColor(cat.category),
                topLeft = Offset(x, 0f),
                size = Size(segW, size.height),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            x += segW + gap
        }
        if (x == 0f) {
            drawRoundRect(
                color = tokens.surfaceInteractive,
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: FinanceTransactionItem,
    tokens: AssistantThemeTokens,
    onClick: () -> Unit
) {
    val catColor = FinanceFormatter.categoryColor(tx.category)
    val isCredit = tx.kind == "credit"
    val subtitleParts = buildList {
        add(tx.categoryLabelRu)
        FinanceFormatter.formatTime(tx.occurredAtLocalIso).takeIf { it.isNotEmpty() }?.let(::add)
        FinanceFormatter.sourceBadge(tx.source)?.let(::add)
    }

    ObsidianCard(borderColor = tokens.borderSubtle) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(catColor)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = tx.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                val signedBase = if (isCredit) tx.baseAmount else -tx.baseAmount
                Text(
                    text = FinanceFormatter.formatMoney(signedBase, tx.baseCurrency, signed = true),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (isCredit) tokens.success else tokens.textPrimary
                )
                if (!tx.currency.equals(tx.baseCurrency, ignoreCase = true)) {
                    Text(
                        text = FinanceFormatter.formatMoney(tx.amount, tx.currency),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = tokens.textMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyWalletCard(
    busy: Boolean,
    tokens: AssistantThemeTokens,
    onQuickVoiceLog: () -> Unit,
    onManualAdd: () -> Unit
) {
    ObsidianCard(borderColor = tokens.borderSubtle) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Кошелёк пока пуст",
                style = MaterialTheme.typography.titleMedium,
                color = tokens.textPrimary
            )
            Text(
                text = "Не нужно заполнять всё вручную: просто скажите секретарю «кофе 480 иен» или отправьте фото чека в чат.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onQuickVoiceLog,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = tokens.onAccent
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Сказать трату", maxLines = 1)
                }
                TextButton(
                    onClick = onManualAdd,
                    enabled = !busy,
                    modifier = Modifier.weight(0.9f)
                ) {
                    Text("Добавить вручную", maxLines = 1)
                }
            }
        }
    }
}

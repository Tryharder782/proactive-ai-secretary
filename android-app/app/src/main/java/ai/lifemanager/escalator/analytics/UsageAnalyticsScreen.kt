@file:Suppress("UNUSED_VALUE")

package ai.lifemanager.escalator.analytics

import ai.lifemanager.escalator.net.dto.UsageAnalyticsSummaryResponse
import ai.lifemanager.escalator.net.dto.UsageBreakdownItem
import ai.lifemanager.escalator.net.dto.UsageEventItem
import ai.lifemanager.escalator.net.dto.UsagePeriodTotal
import ai.lifemanager.escalator.net.dto.UsageTimeBucket
import ai.lifemanager.escalator.net.dto.UsageToolBreakdownItem
import ai.lifemanager.escalator.net.dto.UsageToolDetail
import ai.lifemanager.escalator.net.dto.UsageTurnItem
import ai.lifemanager.escalator.net.dto.UsageTurnsResponse
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.LocalAppUiStyle
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import kotlin.math.max

private enum class BreakdownTab(val labelRu: String) {
    MODELS("Модели"),
    PURPOSES("Назначение"),
    TOOLS("Инструменты")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UsageAnalyticsScreen(
    summary: UsageAnalyticsSummaryResponse?,
    turns: UsageTurnsResponse?,
    selectedRange: UsageRangeOption,
    customStartIso: String?,
    customEndIso: String?,
    selectedModel: String?,
    selectedPurpose: String?,
    busy: Boolean,
    loadingMore: Boolean,
    errorMessage: String?,
    onSelectRange: (UsageRangeOption) -> Unit,
    onSelectCustomRange: (startIso: String, endIso: String) -> Unit,
    onSelectModel: (String?) -> Unit,
    onSelectPurpose: (String?) -> Unit,
    onRefresh: () -> Unit,
    onLoadMoreTurns: () -> Unit,
    onBack: () -> Unit
) {
    var selectedMetric by remember { mutableStateOf(UsageChartMetric.COST_USD) }
    var selectedBreakdown by remember { mutableStateOf(BreakdownTab.MODELS) }
    var expandedTurnId by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var pickingStartDate by remember { mutableStateOf(true) }
    var pendingStartMillis by remember { mutableStateOf<Long?>(null) }
    var pullRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(busy) {
        if (!busy) pullRefreshing = false
    }

    val pullToRefreshState = rememberPullToRefreshState()
    val isPullRefreshing = pullRefreshing && busy

    AssistantTheme {
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val zoneId = remember(summary?.timezone) {
            runCatching { ZoneId.of(summary?.timezone ?: "Asia/Tokyo") }.getOrElse { ZoneId.of("Asia/Tokyo") }
        }

        Scaffold(containerColor = tokens.canvas) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = {
                        if (!busy) {
                            pullRefreshing = true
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
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "analytics-header") {
                            AnalyticsHeader(
                                style = style,
                                busy = busy,
                                onBack = onBack,
                                onRefresh = onRefresh
                            )
                        }

                        item(key = "analytics-ranges") {
                            RangeSelectorRow(
                                selectedRange = selectedRange,
                                customStartIso = customStartIso,
                                customEndIso = customEndIso,
                                onSelectRange = { option ->
                                    if (option == UsageRangeOption.CUSTOM) {
                                        pickingStartDate = true
                                        pendingStartMillis = null
                                        showDatePicker = true
                                    } else {
                                        onSelectRange(option)
                                    }
                                },
                                onEditCustom = {
                                    pickingStartDate = true
                                    pendingStartMillis = null
                                    showDatePicker = true
                                }
                            )
                        }

                        if (!selectedModel.isNullOrBlank() || !selectedPurpose.isNullOrBlank()) {
                            item(key = "analytics-active-filters") {
                                ActiveFiltersRow(
                                    selectedModel = selectedModel,
                                    selectedPurpose = selectedPurpose,
                                    onClearModel = { onSelectModel(null) },
                                    onClearPurpose = { onSelectPurpose(null) }
                                )
                            }
                        }

                        if (errorMessage != null) {
                            item(key = "analytics-error") {
                                ObsidianCard(
                                    borderColor = tokens.danger.copy(alpha = 0.55f),
                                    containerColor = tokens.danger.copy(alpha = 0.08f)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = errorMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.danger,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = onRefresh, enabled = !busy) {
                                            Text("Повторить")
                                        }
                                    }
                                }
                            }
                        }

                        if (summary == null && busy) {
                            item(key = "analytics-loading") {
                                ObsidianCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = tokens.accentPrimary
                                        )
                                        Text(
                                            text = "Загружаю метрики и историю запросов…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                            }
                        } else if (summary != null) {
                            item(key = "analytics-today-month") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PeriodSummaryCard(
                                        title = "Сегодня",
                                        period = summary.todayTotal,
                                        modifier = Modifier.weight(1f)
                                    )
                                    PeriodSummaryCard(
                                        title = "Этот месяц",
                                        period = summary.monthTotal,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            item(key = "analytics-disclaimer") {
                                ObsidianCard(
                                    borderColor = tokens.borderSubtle,
                                    containerColor = tokens.surfaceElevated
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(13.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = UsageAnalyticsFormatter.formatCompletenessBadge(
                                                    summary.summary.costCompleteness,
                                                    summary.summary.unpricedRequests
                                                ),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (summary.summary.costCompleteness == "complete") {
                                                    tokens.success
                                                } else if (summary.summary.costCompleteness == "partial") {
                                                    tokens.warning
                                                } else {
                                                    tokens.textSecondary
                                                }
                                            )
                                            Text(
                                                text = summary.priceVersion,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = tokens.textMuted
                                            )
                                        }
                                        Text(
                                            text = summary.billingDisclaimer,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                            }

                            item(key = "analytics-kpi-grid") {
                                KpiGrid(summary = summary)
                            }

                            item(key = "analytics-timeseries") {
                                TimeSeriesChartCard(
                                    buckets = summary.buckets,
                                    bucketSize = summary.bucketSize,
                                    selectedMetric = selectedMetric,
                                    onSelectMetric = { selectedMetric = it }
                                )
                            }

                            item(key = "analytics-breakdowns") {
                                BreakdownCard(
                                    selectedTab = selectedBreakdown,
                                    onSelectTab = { selectedBreakdown = it },
                                    byModel = summary.byModel,
                                    byPurpose = summary.byPurpose,
                                    byTool = summary.byTool,
                                    selectedModel = selectedModel,
                                    selectedPurpose = selectedPurpose,
                                    onSelectModel = onSelectModel,
                                    onSelectPurpose = onSelectPurpose
                                )
                            }
                        }

                        val turnItems = turns?.items.orEmpty()
                        item(key = "analytics-history-header") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "История запросов",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = tokens.textPrimary
                                )
                                turns?.let {
                                    Text(
                                        text = "${it.items.size} / ${it.totalCount}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                        color = tokens.textSecondary
                                    )
                                }
                            }
                        }

                        if (turnItems.isEmpty() && !busy) {
                            item(key = "analytics-history-empty") {
                                ObsidianCard {
                                    Text(
                                        text = "За выбранный период нет записанных обращений с текущими фильтрами.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                        } else {
                            items(turnItems, key = { it.turnId }) { turn ->
                                UsageTurnCard(
                                    turn = turn,
                                    expanded = expandedTurnId == turn.turnId,
                                    onToggleExpand = {
                                        expandedTurnId = if (expandedTurnId == turn.turnId) null else turn.turnId
                                    }
                                )
                            }
                        }

                        if (turns?.hasMore == true) {
                            item(key = "analytics-load-more") {
                                Button(
                                    onClick = onLoadMoreTurns,
                                    enabled = !loadingMore && !busy,
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.surfaceInteractive,
                                        contentColor = tokens.textPrimary
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    if (loadingMore) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = tokens.accentPrimary
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Загружаю…")
                                    } else {
                                        Text("Загрузить ещё (${turns.totalCount - turns.items.size})")
                                    }
                                }
                            }
                        }
                    }
                }

                FleetingThinkingBar(
                    active = busy,
                    flareKey = null,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .widthIn(max = metrics.maxContentWidth)
                        .padding(horizontal = metrics.horizontalPadding)
                )
            }
        }

        if (showDatePicker) {
            val pickerState = rememberDatePickerState()
            DatePickerDialog(
                onDismissRequest = {
                    showDatePicker = false
                    pendingStartMillis = null
                },
                colors = DatePickerDefaults.colors(containerColor = tokens.surfaceElevated),
                confirmButton = {
                    TextButton(
                        enabled = pickerState.selectedDateMillis != null,
                        onClick = {
                            val picked = pickerState.selectedDateMillis ?: return@TextButton
                            if (pickingStartDate) {
                                pendingStartMillis = picked
                                pickingStartDate = false
                            } else {
                                val start = pendingStartMillis ?: picked
                                val (startIso, endIso) = UsageAnalyticsFormatter.buildCustomRangeIso(
                                    startEpochMillis = start,
                                    endEpochMillis = picked,
                                    zoneId = zoneId
                                )
                                showDatePicker = false
                                pendingStartMillis = null
                                onSelectCustomRange(startIso, endIso)
                            }
                        }
                    ) {
                        Text(if (pickingStartDate) "Далее → конец" else "Применить")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showDatePicker = false
                            pendingStartMillis = null
                        }
                    ) {
                        Text("Отмена")
                    }
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (pickingStartDate) {
                            "Шаг 1 из 2: выберите дату начала"
                        } else {
                            "Шаг 2 из 2: выберите дату окончания"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = tokens.textPrimary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                    )
                    DatePicker(
                        state = pickerState,
                        colors = DatePickerDefaults.colors(
                            containerColor = tokens.surfaceElevated,
                            titleContentColor = tokens.textPrimary,
                            headlineContentColor = tokens.textPrimary,
                            weekdayContentColor = tokens.textMuted,
                            dayContentColor = tokens.textPrimary,
                            selectedDayContainerColor = tokens.accentPrimary,
                            selectedDayContentColor = tokens.onAccent,
                            todayDateBorderColor = tokens.accentPrimary,
                            todayContentColor = tokens.accentPrimary
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalyticsHeader(
    style: AppUiStyle,
    busy: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val iconShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val iconSize = if (style == AppUiStyle.OBSIDIAN) 40.dp else 48.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnalyticsIconButton(
            icon = AppIcons.Back,
            description = "Назад в Пульт",
            shape = iconShape,
            size = iconSize,
            enabled = true,
            onClick = onBack
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Аналитика и затраты",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Метрики запросов и оценка Gemini API",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        AnalyticsIconButton(
            icon = AppIcons.Refresh,
            description = "Обновить аналитику",
            shape = iconShape,
            size = iconSize,
            enabled = !busy,
            onClick = onRefresh
        )
    }
}

@Composable
private fun AnalyticsIconButton(
    icon: ImageVector,
    description: String,
    shape: RoundedCornerShape,
    size: Dp,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    Surface(
        shape = shape,
        color = tokens.surface,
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
                tint = if (enabled) tokens.textPrimary else tokens.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun RangeSelectorRow(
    selectedRange: UsageRangeOption,
    customStartIso: String?,
    customEndIso: String?,
    onSelectRange: (UsageRangeOption) -> Unit,
    onEditCustom: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        UsageRangeOption.entries.forEach { option ->
            val selected = option == selectedRange
            val label = if (option == UsageRangeOption.CUSTOM && selected && !customStartIso.isNullOrBlank() && !customEndIso.isNullOrBlank()) {
                "$customStartIso — $customEndIso"
            } else {
                option.labelRu
            }
            Surface(
                shape = RoundedCornerShape(tokens.chipCorner),
                color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) tokens.accentPrimary else tokens.borderSubtle
                ),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(tokens.chipCorner))
                    .clickable(role = Role.Button) {
                        if (option == UsageRangeOption.CUSTOM && selected) {
                            onEditCustom()
                        } else {
                            onSelectRange(option)
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFiltersRow(
    selectedModel: String?,
    selectedPurpose: String?,
    onClearModel: () -> Unit,
    onClearPurpose: () -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!selectedModel.isNullOrBlank()) {
            FilterChipPill(label = "Модель: $selectedModel", onClear = onClearModel)
        }
        if (!selectedPurpose.isNullOrBlank()) {
            FilterChipPill(label = "Назначение: $selectedPurpose", onClear = onClearPurpose)
        }
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    onClear: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    Surface(
        shape = RoundedCornerShape(tokens.chipCorner),
        color = tokens.accentPrimary.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.55f)),
        modifier = Modifier
            .clip(RoundedCornerShape(tokens.chipCorner))
            .clickable(role = Role.Button, onClick = onClear)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.accentPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = "Сбросить фильтр",
                tint = tokens.accentPrimary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun PeriodSummaryCard(
    title: String,
    period: UsagePeriodTotal,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = tokens.textSecondary
            )
            Text(
                text = UsageAnalyticsFormatter.formatUsd(period.estimatedCostUsd, period.costCompleteness),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val totalTok = if (period.inputTokens == null && period.outputTokens == null) {
                null
            } else {
                (period.inputTokens ?: 0L) + (period.outputTokens ?: 0L)
            }
            Text(
                text = "${period.requests} запр. • ${period.errors} ош. • ${UsageAnalyticsFormatter.formatCompactInt(totalTok)} tok",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textMuted,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun KpiGrid(summary: UsageAnalyticsSummaryResponse) {
    val tokens = LocalAssistantTokens.current
    val kpi = summary.summary
    val tokensPair = if (kpi.inputTokens == null && kpi.outputTokens == null) {
        "н/д"
    } else {
        "${UsageAnalyticsFormatter.formatCompactInt(kpi.inputTokens)} / ${UsageAnalyticsFormatter.formatCompactInt(kpi.outputTokens)}"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                label = "Запросы",
                value = kpi.requestsTotal.toString(),
                subtitle = "усп: ${kpi.requestsCompleted}",
                valueColor = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            KpiTile(
                label = "Ошибки",
                value = UsageAnalyticsFormatter.formatPercent(kpi.errorRatePct),
                subtitle = "${kpi.requestsFailed} сбоев",
                valueColor = if (kpi.requestsFailed > 0) tokens.danger else tokens.success,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                label = "Латентность p50/p95",
                value = "${UsageAnalyticsFormatter.formatLatencyMs(kpi.latencyP50Ms)} / ${UsageAnalyticsFormatter.formatLatencyMs(kpi.latencyP95Ms)}",
                subtitle = "avg ${UsageAnalyticsFormatter.formatLatencyMs(kpi.latencyAvgMs)}",
                valueColor = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            KpiTile(
                label = "Токены in / out",
                value = tokensPair,
                subtitle = "кэш: ${UsageAnalyticsFormatter.formatCompactInt(kpi.cachedTokens)}",
                valueColor = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                label = "Кэш-хит",
                value = UsageAnalyticsFormatter.formatPercent(kpi.cacheHitRatioPct),
                subtitle = if (kpi.missingCounterRequests > 0) "без счётч.: ${kpi.missingCounterRequests}" else "все со счётч.",
                valueColor = tokens.accentInfo,
                modifier = Modifier.weight(1f)
            )
            KpiTile(
                label = "Оценка за период",
                value = UsageAnalyticsFormatter.formatUsd(kpi.estimatedCostUsd, kpi.costCompleteness),
                subtitle = summary.range,
                valueColor = tokens.accentPrimary,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    subtitle: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TimeSeriesChartCard(
    buckets: List<UsageTimeBucket>,
    bucketSize: String,
    selectedMetric: UsageChartMetric,
    onSelectMetric: (UsageChartMetric) -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val series = remember(buckets, selectedMetric) {
        UsageAnalyticsFormatter.extractChartSeries(buckets, selectedMetric)
    }
    var selectedBucketIndex by remember(buckets) {
        val lastActive = buckets.indexOfLast { it.requests > 0 }
        mutableIntStateOf(if (lastActive >= 0) lastActive else max(0, buckets.lastIndex))
    }
    val safeIndex = selectedBucketIndex.coerceIn(0, max(0, buckets.lastIndex))
    val activeBucket = buckets.getOrNull(safeIndex)
    val activeValue = series.getOrNull(safeIndex)

    ObsidianCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Динамика (шаг $bucketSize)",
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.textPrimary
                )
                Text(
                    text = "Нажмите на столбец",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                UsageChartMetric.entries.forEach { metric ->
                    val active = metric == selectedMetric
                    Surface(
                        shape = RoundedCornerShape(tokens.chipCorner),
                        color = if (active) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else tokens.borderSubtle),
                        modifier = Modifier
                            .clip(RoundedCornerShape(tokens.chipCorner))
                            .clickable(role = Role.Button) { onSelectMetric(metric) }
                    ) {
                        Text(
                            text = metric.labelRu,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) tokens.accentPrimary else tokens.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (activeBucket != null) {
                Surface(
                    shape = RoundedCornerShape(tokens.controlCorner),
                    color = tokens.surfaceElevated,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Интервал ${activeBucket.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            Text(
                                text = "${activeBucket.requests} запр. • ${activeBucket.errors} ош.",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textMuted
                            )
                        }
                        Text(
                            text = formatBucketMetricValue(selectedMetric, activeValue, activeBucket.costCompleteness),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (selectedMetric == UsageChartMetric.ERROR_RATE && (activeValue ?: 0.0) > 0.0) {
                                tokens.danger
                            } else {
                                tokens.accentPrimary
                            }
                        )
                    }
                }
            }

            val nonNullValues = series.filterNotNull()
            if (buckets.isEmpty() || nonNullValues.all { it == 0.0 } && buckets.all { it.requests == 0 }) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Нет активности в выбранном окне времени",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textMuted
                    )
                }
            } else {
                val maxVal = max(nonNullValues.maxOrNull() ?: 0.0, 1e-9)
                val gridColor = tokens.borderSubtle
                val accent = tokens.accentPrimary
                val danger = tokens.danger
                val neutralBar = tokens.accentPrimary.copy(alpha = 0.42f)
                val highlightBg = tokens.accentPrimary.copy(alpha = 0.12f)
                val nullDot = tokens.textMuted.copy(alpha = 0.4f)

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .pointerInput(buckets.size) {
                            detectTapGestures { offset ->
                                if (buckets.isNotEmpty() && size.width > 0) {
                                    val idx = ((offset.x / size.width.toFloat()) * buckets.size)
                                        .toInt()
                                        .coerceIn(0, buckets.lastIndex)
                                    selectedBucketIndex = idx
                                }
                            }
                        }
                ) {
                    val chartHeight = size.height
                    val chartWidth = size.width
                    // 3 subtle horizontal gridlines
                    listOf(0.25f, 0.5f, 0.75f, 1.0f).forEach { frac ->
                        val y = chartHeight * frac
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(chartWidth, y),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                    val count = buckets.size.coerceAtLeast(1)
                    val slotWidth = chartWidth / count.toFloat()
                    val barWidth = (slotWidth * 0.62f).coerceIn(3.dp.toPx(), 24.dp.toPx())
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                    series.forEachIndexed { idx, value ->
                        val slotLeft = idx * slotWidth
                        if (idx == safeIndex) {
                            drawRect(
                                color = highlightBg,
                                topLeft = Offset(slotLeft, 0f),
                                size = Size(slotWidth, chartHeight)
                            )
                        }
                        val barLeft = slotLeft + (slotWidth - barWidth) / 2f
                        if (value == null) {
                            drawCircle(
                                color = nullDot,
                                radius = 2.dp.toPx(),
                                center = Offset(slotLeft + slotWidth / 2f, chartHeight - 4.dp.toPx())
                            )
                        } else if (value > 0.0) {
                            val ratio = (value / maxVal).toFloat().coerceIn(0.05f, 1.0f)
                            val barHeight = (chartHeight - 8.dp.toPx()) * ratio
                            val top = chartHeight - barHeight
                            val isErrMetric = selectedMetric == UsageChartMetric.ERROR_RATE
                            val color = when {
                                isErrMetric -> if (idx == safeIndex) danger else danger.copy(alpha = 0.6f)
                                idx == safeIndex -> accent
                                else -> neutralBar
                            }
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(barLeft, top),
                                size = Size(barWidth, barHeight),
                                cornerRadius = corner
                            )
                        }
                    }
                }

                if (buckets.size >= 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = buckets.first().label,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.textMuted
                        )
                        if (buckets.size >= 5) {
                            Text(
                                text = buckets[buckets.size / 2].label,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.textMuted
                            )
                        }
                        Text(
                            text = buckets.last().label,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = tokens.textMuted
                        )
                    }
                }
            }
        }
    }
}

private fun formatBucketMetricValue(
    metric: UsageChartMetric,
    value: Double?,
    completeness: String
): String {
    if (value == null) return "н/д"
    return when (metric) {
        UsageChartMetric.REQUESTS -> value.toInt().toString()
        UsageChartMetric.COST_USD -> UsageAnalyticsFormatter.formatUsd(value, completeness)
        UsageChartMetric.TOKENS -> UsageAnalyticsFormatter.formatCompactInt(value.toLong())
        UsageChartMetric.LATENCY_P95 -> UsageAnalyticsFormatter.formatLatencyMs(value.toInt())
        UsageChartMetric.ERROR_RATE -> UsageAnalyticsFormatter.formatPercent(value)
        UsageChartMetric.CACHE_HIT -> UsageAnalyticsFormatter.formatPercent(value)
    }
}

@Composable
private fun BreakdownCard(
    selectedTab: BreakdownTab,
    onSelectTab: (BreakdownTab) -> Unit,
    byModel: List<UsageBreakdownItem>,
    byPurpose: List<UsageBreakdownItem>,
    byTool: List<UsageToolBreakdownItem>,
    selectedModel: String?,
    selectedPurpose: String?,
    onSelectModel: (String?) -> Unit,
    onSelectPurpose: (String?) -> Unit
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BreakdownTab.entries.forEach { tab ->
                    val active = tab == selectedTab
                    Surface(
                        shape = RoundedCornerShape(tokens.chipCorner),
                        color = if (active) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else tokens.borderSubtle),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(tokens.chipCorner))
                            .clickable(role = Role.Button) { onSelectTab(tab) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tab.labelRu,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) tokens.accentPrimary else tokens.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            when (selectedTab) {
                BreakdownTab.MODELS -> {
                    if (byModel.isEmpty()) {
                        EmptyBreakdownText("Нет данных по моделям")
                    } else {
                        byModel.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider(color = tokens.borderSubtle)
                            BreakdownRow(
                                item = item,
                                selected = selectedModel == item.key,
                                onClick = {
                                    onSelectModel(if (selectedModel == item.key) null else item.key)
                                }
                            )
                        }
                    }
                }
                BreakdownTab.PURPOSES -> {
                    if (byPurpose.isEmpty()) {
                        EmptyBreakdownText("Нет данных по назначениям")
                    } else {
                        byPurpose.forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider(color = tokens.borderSubtle)
                            BreakdownRow(
                                item = item,
                                selected = selectedPurpose == item.key,
                                onClick = {
                                    onSelectPurpose(if (selectedPurpose == item.key) null else item.key)
                                }
                            )
                        }
                    }
                }
                BreakdownTab.TOOLS -> {
                    if (byTool.isEmpty()) {
                        EmptyBreakdownText("Инструменты не вызывались за этот период")
                    } else {
                        byTool.forEachIndexed { index, tool ->
                            if (index > 0) HorizontalDivider(color = tokens.borderSubtle)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = tool.tool,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "ср. ход: ${UsageAnalyticsFormatter.formatLatencyMs(tool.avgTurnLatencyMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textMuted
                                    )
                                }
                                Text(
                                    text = "${tool.calls} вызов. • ${tool.errors} ош.",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = if (tool.errors > 0) tokens.warning else tokens.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyBreakdownText(message: String) {
    val tokens = LocalAssistantTokens.current
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = tokens.textMuted,
        modifier = Modifier.padding(vertical = 6.dp)
    )
}

@Composable
private fun BreakdownRow(
    item: UsageBreakdownItem,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(tokens.controlCorner))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${item.requests} запр. • ${item.errors} ош. • p50 ${UsageAnalyticsFormatter.formatLatencyMs(item.latencyP50Ms)}",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = UsageAnalyticsFormatter.formatUsd(item.estimatedCostUsd, item.costCompleteness),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (selected) tokens.accentPrimary else tokens.textPrimary
            )
            val totalTok = if (item.inputTokens == null && item.outputTokens == null) {
                null
            } else {
                (item.inputTokens ?: 0L) + (item.outputTokens ?: 0L)
            }
            Text(
                text = "${UsageAnalyticsFormatter.formatCompactInt(totalTok)} tok",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsageTurnCard(
    turn: UsageTurnItem,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val outcomeColor = when (turn.outcome) {
        "completed" -> tokens.success
        "timeout" -> tokens.warning
        else -> tokens.danger
    }
    ObsidianCard(
        borderColor = if (turn.outcome == "completed") tokens.borderSubtle else outcomeColor.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggleExpand)
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = turn.primaryPurposeLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (turn.stepCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = tokens.surfaceElevated,
                            border = BorderStroke(1.dp, tokens.borderSubtle)
                        ) {
                            Text(
                                text = "${turn.stepCount} шаг.",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.textSecondary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = UsageAnalyticsFormatter.formatUsd(turn.estimatedCostUsd, turn.costCompleteness),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (turn.estimatedCostUsd != null) tokens.accentPrimary else tokens.textMuted
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${UsageAnalyticsFormatter.formatShortTimestamp(turn.startedAtLocal)} • ${turn.models.joinToString(" + ")}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = UsageAnalyticsFormatter.formatOutcome(turn.outcome),
                    style = MaterialTheme.typography.labelSmall,
                    color = outcomeColor
                )
            }

            if (!turn.inputPreview.isNullOrBlank()) {
                Text(
                    text = "«${turn.inputPreview}»",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textPrimary,
                    maxLines = if (expanded) 12 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!turn.outputPreview.isNullOrBlank()) {
                Text(
                    text = turn.outputPreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary,
                    maxLines = if (expanded) 16 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (turn.inputPreview.isNullOrBlank() && turn.outputPreview.isNullOrBlank()) {
                Text(
                    text = "Текст запроса и ответа не сохранён (запись до P-62)",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }

            if (turn.toolsInvoked.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    turn.toolsInvoked.forEach { toolName ->
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = tokens.accentPrimary.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = toolName,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.accentPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            Text(
                text = "вх: ${UsageAnalyticsFormatter.formatCompactInt(turn.inputTokens)} • кэш: ${UsageAnalyticsFormatter.formatCompactInt(turn.cachedTokens)} • вых: ${UsageAnalyticsFormatter.formatCompactInt(turn.outputTokens)} • ${UsageAnalyticsFormatter.formatLatencyMs(turn.totalLatencyMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )

            if (expanded) {
                HorizontalDivider(color = tokens.borderSubtle)
                EventDetailLine("Endpoint", turn.endpoint)
                EventDetailLine("Начало", turn.startedAtLocal)
                EventDetailLine("Финиш", turn.finishedAtLocal)
                EventDetailLine("Модальность", UsageAnalyticsFormatter.formatModality(turn.modality))
                if (turn.unpricedSteps > 0) {
                    EventDetailLine("Не посчитано", "${turn.unpricedSteps} из ${turn.stepCount} шагов")
                }

                if (turn.toolDetails.isNotEmpty()) {
                    Text(
                        text = "Инструменты (${turn.toolDetails.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.textPrimary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    turn.toolDetails.forEach { tool ->
                        ToolDetailBox(tool)
                    }
                }

                Text(
                    text = "Шаги запроса (${turn.steps.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textPrimary,
                    modifier = Modifier.padding(top = 4.dp)
                )
                turn.steps.forEach { step ->
                    StepDetailBox(step)
                }
            }
        }
    }
}

@Composable
private fun ToolDetailBox(tool: UsageToolDetail) {
    val tokens = LocalAssistantTokens.current
    val statusColor = when (tool.status.lowercase()) {
        "error", "failed", "unavailable" -> tokens.danger
        "requested", "called" -> tokens.warning
        else -> tokens.success
    }
    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tool.name,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                val rightMeta = buildString {
                    append(tool.status)
                    tool.durationMs?.let { append(" • ${UsageAnalyticsFormatter.formatLatencyMs(it)}") }
                }
                Text(
                    text = rightMeta,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = statusColor
                )
            }
            if (!tool.argsSummary.isNullOrBlank()) {
                Text(
                    text = "арг: ${tool.argsSummary}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textSecondary
                )
            }
            if (!tool.resultSummary.isNullOrBlank()) {
                Text(
                    text = "рез: ${tool.resultSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
            }
        }
    }
}

@Composable
private fun StepDetailBox(step: UsageEventItem) {
    val tokens = LocalAssistantTokens.current
    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "#${step.roundIndex} • ${step.purposeLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                )
                Text(
                    text = UsageAnalyticsFormatter.formatUsd(step.estimatedCostUsd),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = if (step.estimatedCostUsd != null) tokens.accentPrimary else tokens.textMuted
                )
            }
            Text(
                text = "${step.configuredModel} • ${UsageAnalyticsFormatter.formatLatencyMs(step.latencyMs)} • ${UsageAnalyticsFormatter.formatPricingStatus(step.pricingStatus)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = tokens.textSecondary
            )
            Text(
                text = "вх: ${UsageAnalyticsFormatter.formatCompactInt(step.inputTokens)} • кэш: ${UsageAnalyticsFormatter.formatCompactInt(step.cachedTokens)} • вых: ${UsageAnalyticsFormatter.formatCompactInt(step.outputTokens)}",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
            Text(
                text = "${step.createdAtLocal} (UTC: ${step.createdAtUtc})",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = tokens.textMuted
            )
            if (!step.requestId.isNullOrBlank()) {
                Text(
                    text = "req: ${step.requestId}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.textMuted
                )
            }
        }
    }
}

@Composable
private fun EventDetailLine(label: String, value: String) {
    val tokens = LocalAssistantTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textMuted,
            modifier = Modifier.widthIn(min = 84.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = tokens.textSecondary,
            modifier = Modifier.weight(1f)
        )
    }
}

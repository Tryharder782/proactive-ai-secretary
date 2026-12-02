@file:Suppress("UNUSED_VALUE")

package ai.lifemanager.escalator.appusage

import ai.lifemanager.escalator.analytics.UsageAnalyticsFormatter
import ai.lifemanager.escalator.net.dto.AppUsageAppBreakdown
import ai.lifemanager.escalator.net.dto.AppUsageCategoryBreakdown
import ai.lifemanager.escalator.net.dto.AppUsageSummaryResponse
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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

private enum class AppUsageChartMode(val labelRu: String) {
    TIMELINE("Динамика"),
    HOURLY_24("По часам 00–23")
}

private enum class AppUsageBreakdownTab(val labelRu: String) {
    APPS("Приложения"),
    CATEGORIES("Категории")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppUsageScreen(
    summary: AppUsageSummaryResponse?,
    consentEnabled: Boolean,
    osPermissionGranted: Boolean,
    selectedRange: AppUsageRangeOption,
    customStartIso: String?,
    customEndIso: String?,
    selectedPackage: String?,
    selectedCategory: String?,
    busy: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onToggleConsent: (Boolean) -> Unit,
    onOpenUsageSettings: () -> Unit,
    onEraseAllData: () -> Unit,
    onSelectRange: (AppUsageRangeOption) -> Unit,
    onSelectCustomRange: (startIso: String, endIso: String) -> Unit,
    onSelectPackage: (String?) -> Unit,
    onSelectCategory: (String?) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    var chartMode by remember { mutableStateOf(AppUsageChartMode.TIMELINE) }
    var breakdownTab by remember { mutableStateOf(AppUsageBreakdownTab.APPS) }
    var showEraseDialog by remember { mutableStateOf(false) }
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
                        item(key = "app-usage-header") {
                            AppUsageHeader(
                                style = style,
                                busy = busy,
                                onBack = onBack,
                                onRefresh = onRefresh
                            )
                        }

                        item(key = "app-usage-privacy") {
                            PrivacyConsentCard(
                                consentEnabled = consentEnabled,
                                osPermissionGranted = osPermissionGranted,
                                busy = busy,
                                privacyNotice = summary?.privacyNotice
                                    ?: "Собираются только названия приложений, время и длительность использования (без содержимого экрана). Доступ можно отозвать и полностью удалить данные в любой момент.",
                                onToggleConsent = onToggleConsent,
                                onOpenUsageSettings = onOpenUsageSettings,
                                onRequestErase = { showEraseDialog = true }
                            )
                        }

                        if (statusMessage != null) {
                            item(key = "app-usage-status") {
                                ObsidianCard(
                                    borderColor = tokens.accentPrimary.copy(alpha = 0.45f),
                                    containerColor = tokens.accentPrimary.copy(alpha = 0.08f)
                                ) {
                                    Text(
                                        text = statusMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textPrimary,
                                        modifier = Modifier.fillMaxWidth().padding(13.dp)
                                    )
                                }
                            }
                        }

                        if (errorMessage != null) {
                            item(key = "app-usage-error") {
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

                        item(key = "app-usage-ranges") {
                            AppUsageRangeRow(
                                selectedRange = selectedRange,
                                customStartIso = customStartIso,
                                customEndIso = customEndIso,
                                onSelectRange = { option ->
                                    if (option == AppUsageRangeOption.CUSTOM) {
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

                        if (!selectedPackage.isNullOrBlank() || !selectedCategory.isNullOrBlank()) {
                            item(key = "app-usage-filters") {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (!selectedPackage.isNullOrBlank()) {
                                        val label = summary?.byApp?.firstOrNull { it.packageName == selectedPackage }?.appLabel
                                            ?: selectedPackage
                                        AppUsageFilterPill(label = "Приложение: $label") { onSelectPackage(null) }
                                    }
                                    if (!selectedCategory.isNullOrBlank()) {
                                        val label = summary?.byCategory?.firstOrNull { it.category == selectedCategory }?.categoryLabel
                                            ?: selectedCategory
                                        AppUsageFilterPill(label = "Категория: $label") { onSelectCategory(null) }
                                    }
                                }
                            }
                        }

                        if (summary == null && busy) {
                            item(key = "app-usage-loading") {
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
                                            text = "Синхронизирую статистику приложений…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = tokens.textSecondary
                                        )
                                    }
                                }
                            }
                        } else if (summary != null) {
                            if (consentEnabled && osPermissionGranted && summary.summary.totalForegroundMs == 0L && !busy) {
                                item(key = "app-usage-empty-hint") {
                                    ObsidianCard(borderColor = tokens.borderSubtle) {
                                        Text(
                                            text = "Доступ и сбор включены. Данные за выбранный период появятся по мере использования приложений или после нажатия кнопки обновления справа вверху.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary,
                                            modifier = Modifier.fillMaxWidth().padding(13.dp)
                                        )
                                    }
                                }
                            }
                            item(key = "app-usage-quick-cards") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ObsidianCard(modifier = Modifier.weight(1f)) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("Сегодня", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                                            Text(
                                                text = AppUsageFormatter.formatDurationRu(summary.todayTotalMs),
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = tokens.textPrimary
                                            )
                                            Text(
                                                text = "${summary.todayLaunches} запусков",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = tokens.textMuted
                                            )
                                        }
                                    }
                                    ObsidianCard(modifier = Modifier.weight(1f)) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("За 7 дней", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                                            Text(
                                                text = AppUsageFormatter.formatDurationRu(summary.weekTotalMs),
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = tokens.accentPrimary
                                            )
                                            Text(
                                                text = "в ср. ${AppUsageFormatter.formatCompactDurationRu(summary.weekDailyAvgMs)} / д",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = tokens.textMuted
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "app-usage-kpis") {
                                AppUsageKpiGrid(summary = summary)
                            }

                            item(key = "app-usage-chart") {
                                AppUsageChartCard(
                                    summary = summary,
                                    chartMode = chartMode,
                                    onSelectMode = { chartMode = it }
                                )
                            }

                            item(key = "app-usage-breakdown") {
                                AppUsageBreakdownCard(
                                    selectedTab = breakdownTab,
                                    onSelectTab = { breakdownTab = it },
                                    byApp = summary.byApp,
                                    byCategory = summary.byCategory,
                                    selectedPackage = selectedPackage,
                                    selectedCategory = selectedCategory,
                                    onSelectPackage = onSelectPackage,
                                    onSelectCategory = onSelectCategory
                                )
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

        if (showEraseDialog) {
            AlertDialog(
                onDismissRequest = { showEraseDialog = false },
                containerColor = tokens.surfaceElevated,
                title = { Text("Стереть статистику приложений?", color = tokens.textPrimary) },
                text = {
                    Text(
                        "Все накопленные записи об использовании приложений будут полностью удалены из базы сервера, а сбор будет выключен. Системное разрешение ОС можно отозвать по кнопке настроек.",
                        color = tokens.textSecondary
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showEraseDialog = false
                            onEraseAllData()
                        }
                    ) {
                        Text("Удалить всё", color = tokens.danger)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showEraseDialog = false }) {
                        Text("Отмена")
                    }
                }
            )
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
                        text = if (pickingStartDate) "Шаг 1 из 2: выберите дату начала" else "Шаг 2 из 2: выберите дату окончания",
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
private fun AppUsageHeader(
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
        AppUsageIconButton(
            icon = AppIcons.Back,
            description = "Назад в Пульт",
            shape = iconShape,
            size = iconSize,
            enabled = true,
            onClick = onBack
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Экранное время",
                style = MaterialTheme.typography.headlineSmall,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Время и длительность в приложениях",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        AppUsageIconButton(
            icon = AppIcons.Refresh,
            description = "Синхронизировать и обновить",
            shape = iconShape,
            size = iconSize,
            enabled = !busy,
            onClick = onRefresh
        )
    }
}

@Composable
private fun AppUsageIconButton(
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
private fun PrivacyConsentCard(
    consentEnabled: Boolean,
    osPermissionGranted: Boolean,
    busy: Boolean,
    privacyNotice: String,
    onToggleConsent: (Boolean) -> Unit,
    onOpenUsageSettings: () -> Unit,
    onRequestErase: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard(
        borderColor = if (consentEnabled && !osPermissionGranted) tokens.warning.copy(alpha = 0.55f) else tokens.borderSubtle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Сбор активности приложений",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.textPrimary
                    )
                    Text(
                        text = when {
                            !consentEnabled -> "Выключено — данные не собираются"
                            osPermissionGranted -> "Включено • доступ ОС выдан"
                            else -> "Включено • нужен системный доступ ОС"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            !consentEnabled -> tokens.textSecondary
                            osPermissionGranted -> tokens.success
                            else -> tokens.warning
                        }
                    )
                }
                Switch(
                    checked = consentEnabled,
                    enabled = !busy,
                    onCheckedChange = onToggleConsent,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = tokens.onAccent,
                        checkedTrackColor = tokens.accentPrimary
                    )
                )
            }

            Text(
                text = privacyNotice,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (osPermissionGranted) {
                    OutlinedButton(
                        onClick = onOpenUsageSettings,
                        enabled = !busy,
                        shape = RoundedCornerShape(tokens.controlCorner),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Text(
                            text = "Доступ в ОС",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                } else {
                    Button(
                        onClick = onOpenUsageSettings,
                        enabled = !busy,
                        shape = RoundedCornerShape(tokens.controlCorner),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = tokens.onAccent
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Text(
                            text = "Выдать доступ",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Button(
                    onClick = onRequestErase,
                    enabled = !busy,
                    shape = RoundedCornerShape(tokens.controlCorner),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.danger.copy(alpha = 0.14f),
                        contentColor = tokens.danger
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                ) {
                    Text("Стереть всё", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun AppUsageRangeRow(
    selectedRange: AppUsageRangeOption,
    customStartIso: String?,
    customEndIso: String?,
    onSelectRange: (AppUsageRangeOption) -> Unit,
    onEditCustom: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppUsageRangeOption.entries.forEach { option ->
            val selected = option == selectedRange
            val label = if (option == AppUsageRangeOption.CUSTOM && selected && !customStartIso.isNullOrBlank() && !customEndIso.isNullOrBlank()) {
                "$customStartIso — $customEndIso"
            } else {
                option.labelRu
            }
            Surface(
                shape = RoundedCornerShape(tokens.chipCorner),
                color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surface,
                border = BorderStroke(1.dp, if (selected) tokens.accentPrimary else tokens.borderSubtle),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(tokens.chipCorner))
                    .clickable(role = Role.Button) {
                        if (option == AppUsageRangeOption.CUSTOM && selected) onEditCustom() else onSelectRange(option)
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

@Composable
private fun AppUsageFilterPill(label: String, onClear: () -> Unit) {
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
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = tokens.accentPrimary)
            Icon(imageVector = AppIcons.Close, contentDescription = "Сбросить", tint = tokens.accentPrimary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun AppUsageKpiGrid(summary: AppUsageSummaryResponse) {
    val tokens = LocalAssistantTokens.current
    val kpi = summary.summary
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppUsageKpiTile(
                label = "Всего за период",
                value = AppUsageFormatter.formatDurationRu(kpi.totalForegroundMs),
                subtitle = "${kpi.totalLaunches} запусков",
                valueColor = tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            AppUsageKpiTile(
                label = "В среднем в день",
                value = AppUsageFormatter.formatDurationRu(kpi.dailyAvgMs),
                subtitle = kpi.topAppLabel ?: "нет лидера",
                valueColor = tokens.accentPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppUsageKpiTile(
                label = "Ночью (00:00–06:00)",
                value = AppUsageFormatter.formatDurationRu(kpi.nightForegroundMs),
                subtitle = "пик: ${AppUsageFormatter.formatPeakHour(kpi.peakHourLocal)}",
                valueColor = if (kpi.nightForegroundMs >= 30 * 60_000L) tokens.warning else tokens.textPrimary,
                modifier = Modifier.weight(1f)
            )
            AppUsageKpiTile(
                label = "Активных приложений",
                value = kpi.activeAppsCount.toString(),
                subtitle = "окно ${summary.range}",
                valueColor = tokens.accentInfo,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun AppUsageKpiTile(
    label: String,
    value: String,
    subtitle: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard(modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = tokens.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AppUsageChartCard(
    summary: AppUsageSummaryResponse,
    chartMode: AppUsageChartMode,
    onSelectMode: (AppUsageChartMode) -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val items = remember(summary, chartMode) {
        when (chartMode) {
            AppUsageChartMode.TIMELINE -> summary.buckets.map { Triple(it.label, it.foregroundMs, it.launchCount) }
            AppUsageChartMode.HOURLY_24 -> summary.hourlyProfile.map { Triple(it.label, it.foregroundMs, it.launchCount) }
        }
    }
    var selectedIdx by remember(items) {
        val lastNonZero = items.indexOfLast { it.second > 0L }
        mutableIntStateOf(if (lastNonZero >= 0) lastNonZero else max(0, items.lastIndex))
    }
    val safeIdx = selectedIdx.coerceIn(0, max(0, items.lastIndex))
    val activePoint = items.getOrNull(safeIdx)

    ObsidianCard {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppUsageChartMode.entries.forEach { mode ->
                    val active = mode == chartMode
                    Surface(
                        shape = RoundedCornerShape(tokens.chipCorner),
                        color = if (active) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surfaceElevated,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else tokens.borderSubtle),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(tokens.chipCorner))
                            .clickable(role = Role.Button) { onSelectMode(mode) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = mode.labelRu,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) tokens.accentPrimary else tokens.textSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (activePoint != null) {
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
                        Column {
                            Text(text = activePoint.first, style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                            Text(text = "${activePoint.third} запусков", style = MaterialTheme.typography.labelSmall, color = tokens.textMuted)
                        }
                        Text(
                            text = AppUsageFormatter.formatDurationRu(activePoint.second),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                            color = tokens.accentPrimary
                        )
                    }
                }
            }

            val maxMs = items.maxOfOrNull { it.second } ?: 0L
            if (items.isEmpty() || maxMs == 0L) {
                Box(modifier = Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Нет данных об использовании за выбранный период",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textMuted
                    )
                }
            } else {
                val gridColor = tokens.borderSubtle
                val accent = tokens.accentPrimary
                val warning = tokens.warning
                val barMuted = tokens.accentPrimary.copy(alpha = 0.42f)
                val highlightBg = tokens.accentPrimary.copy(alpha = 0.12f)

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .pointerInput(items.size) {
                            detectTapGestures { offset ->
                                if (items.isNotEmpty() && size.width > 0) {
                                    selectedIdx = ((offset.x / size.width.toFloat()) * items.size)
                                        .toInt()
                                        .coerceIn(0, items.lastIndex)
                                }
                            }
                        }
                ) {
                    val h = size.height
                    val w = size.width
                    listOf(0.25f, 0.5f, 0.75f, 1.0f).forEach { frac ->
                        drawLine(gridColor, Offset(0f, h * frac), Offset(w, h * frac), strokeWidth = 1.dp.toPx())
                    }
                    val count = items.size.coerceAtLeast(1)
                    val slotW = w / count.toFloat()
                    val barW = (slotW * 0.62f).coerceIn(3.dp.toPx(), 24.dp.toPx())
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                    items.forEachIndexed { idx, (_, ms, _) ->
                        val slotLeft = idx * slotW
                        if (idx == safeIdx) {
                            drawRect(highlightBg, Offset(slotLeft, 0f), Size(slotW, h))
                        }
                        if (ms > 0L) {
                            val ratio = (ms.toFloat() / maxMs.toFloat()).coerceIn(0.05f, 1.0f)
                            val barH = (h - 8.dp.toPx()) * ratio
                            val isNightBar = chartMode == AppUsageChartMode.HOURLY_24 && idx in 0..5
                            val color = when {
                                idx == safeIdx && isNightBar -> warning
                                idx == safeIdx -> accent
                                isNightBar -> warning.copy(alpha = 0.55f)
                                else -> barMuted
                            }
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(slotLeft + (slotW - barW) / 2f, h - barH),
                                size = Size(barW, barH),
                                cornerRadius = corner
                            )
                        }
                    }
                }

                if (items.size >= 2) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(items.first().first, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = tokens.textMuted)
                        if (items.size >= 5) {
                            Text(items[items.size / 2].first, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = tokens.textMuted)
                        }
                        Text(items.last().first, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = tokens.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppUsageBreakdownCard(
    selectedTab: AppUsageBreakdownTab,
    onSelectTab: (AppUsageBreakdownTab) -> Unit,
    byApp: List<AppUsageAppBreakdown>,
    byCategory: List<AppUsageCategoryBreakdown>,
    selectedPackage: String?,
    selectedCategory: String?,
    onSelectPackage: (String?) -> Unit,
    onSelectCategory: (String?) -> Unit
) {
    val tokens = LocalAssistantTokens.current
    ObsidianCard {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppUsageBreakdownTab.entries.forEach { tab ->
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
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            when (selectedTab) {
                AppUsageBreakdownTab.APPS -> {
                    if (byApp.isEmpty()) {
                        Text("Приложения ещё не зафиксированы за этот период.", style = MaterialTheme.typography.bodySmall, color = tokens.textMuted)
                    } else {
                        byApp.forEachIndexed { idx, app ->
                            if (idx > 0) HorizontalDivider(color = tokens.borderSubtle)
                            val selected = selectedPackage == app.packageName
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(tokens.controlCorner))
                                    .clickable(role = Role.Button) {
                                        onSelectPackage(if (selected) null else app.packageName)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = app.appLabel,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (selected) tokens.accentPrimary else tokens.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${app.categoryLabel} • ${app.launchCount} зап. • ${UsageAnalyticsFormatter.formatShortTimestamp(app.lastActiveLocal)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textMuted
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = AppUsageFormatter.formatDurationRu(app.foregroundMs),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                                            color = if (selected) tokens.accentPrimary else tokens.textPrimary
                                        )
                                        Text(
                                            text = "${app.sharePct}%",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = tokens.textMuted
                                        )
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { (app.sharePct / 100.0).toFloat().coerceIn(0f, 1f) },
                                    color = if (selected) tokens.accentPrimary else tokens.accentInfo,
                                    trackColor = tokens.surfaceInteractive,
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }

                AppUsageBreakdownTab.CATEGORIES -> {
                    if (byCategory.isEmpty()) {
                        Text("Категории появятся после первых замеров.", style = MaterialTheme.typography.bodySmall, color = tokens.textMuted)
                    } else {
                        byCategory.forEachIndexed { idx, cat ->
                            if (idx > 0) HorizontalDivider(color = tokens.borderSubtle)
                            val selected = selectedCategory == cat.category
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(tokens.controlCorner))
                                    .clickable(role = Role.Button) {
                                        onSelectCategory(if (selected) null else cat.category)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = cat.categoryLabel,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (selected) tokens.accentPrimary else tokens.textPrimary
                                        )
                                        Text(
                                            text = "${cat.appsCount} прилож. • ${cat.launchCount} зап.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textMuted
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = AppUsageFormatter.formatDurationRu(cat.foregroundMs),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold),
                                            color = if (selected) tokens.accentPrimary else tokens.textPrimary
                                        )
                                        Text(
                                            text = "${cat.sharePct}%",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = tokens.textMuted
                                        )
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { (cat.sharePct / 100.0).toFloat().coerceIn(0f, 1f) },
                                    color = if (selected) tokens.accentPrimary else tokens.accentSecondary,
                                    trackColor = tokens.surfaceInteractive,
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

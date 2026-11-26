package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.tasks.TaskOverviewOrganizer.MainTab
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Modal sheet hiding completed and missed task archives behind the Tasks header history icon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksHistorySheet(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    organized: TaskOverviewOrganizer.Organized,
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    onDismiss: () -> Unit,
    taskRow: @Composable (TodayTaskItem, MainTab) -> Unit
) {
    val activeTab = if (selectedTab == MainTab.MISSED) MainTab.MISSED else MainTab.DONE
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val closeShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val trackShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 10.dp else 999.dp)
    val thumbShape = RoundedCornerShape(if (style == AppUiStyle.FOCUS) 7.dp else 999.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surface,
        contentColor = tokens.textPrimary,
        shape = RoundedCornerShape(topStart = tokens.sheetTopCorner, topEnd = tokens.sheetTopCorner),
        scrimColor = Color.Black.copy(alpha = tokens.scrimAlpha)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "История",
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = closeShape,
                    color = if (style == AppUiStyle.PAPER) tokens.surfaceElevated else tokens.surfaceInteractive,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(closeShape)
                        .semantics { contentDescription = "Закрыть" }
                        .clickable(role = Role.Button, onClick = onDismiss)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Surface(
                shape = trackShape,
                color = if (style == AppUiStyle.PAPER) tokens.surfaceElevated else tokens.canvas,
                border = BorderStroke(1.dp, tokens.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                val options = listOf(
                    Triple(MainTab.DONE, "Готово", organized.doneCount),
                    Triple(MainTab.MISSED, "Пропущено", organized.missedCount)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    options.forEach { (tab, title, count) ->
                        val isSelected = activeTab == tab
                        val activeAccent = if (tab == MainTab.DONE) tokens.success else tokens.warning
                        val label = if (count > 0) "$title · $count" else title
                        Surface(
                            shape = thumbShape,
                            color = when {
                                isSelected && style == AppUiStyle.PAPER -> tokens.surface
                                isSelected -> tokens.surfaceElevated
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
                                .heightIn(min = 38.dp)
                                .clip(thumbShape)
                                .clickable(role = Role.Tab) { onSelectTab(tab) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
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
                                    color = if (isSelected) activeAccent else tokens.textMuted,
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

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    MainTab.DONE -> {
                        if (organized.doneByDay.isEmpty()) {
                            item {
                                HistoryEmptyStateCard(
                                    tokens = tokens,
                                    title = "Выполненных задач за неделю нет",
                                    subtitle = "Отмечайте сделанные дела кнопкой ✓ в плане."
                                )
                            }
                        } else {
                            organized.doneByDay.forEach { group ->
                                item(key = "hist-done-hdr-${group.date}") {
                                    HistoryDayHeader(
                                        style = style,
                                        tokens = tokens,
                                        title = group.header,
                                        accent = tokens.success,
                                        count = group.tasks.size
                                    )
                                }
                                items(group.tasks, key = { "hist-done-${it.id}" }) { task ->
                                    taskRow(task, MainTab.DONE)
                                }
                            }
                        }
                    }

                    MainTab.MISSED -> {
                        item {
                            Text(
                                text = "Просроченные и неотмеченные дела попадают сюда автоматически.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textMuted,
                                modifier = Modifier.padding(horizontal = 2.dp)
                            )
                        }
                        if (organized.missedByDay.isEmpty()) {
                            item {
                                HistoryEmptyStateCard(
                                    tokens = tokens,
                                    title = "Пропущенных задач нет",
                                    subtitle = "Всё под контролем — хвостов за последние 7 дней нет."
                                )
                            }
                        } else {
                            organized.missedByDay.forEach { group ->
                                item(key = "hist-missed-hdr-${group.date}") {
                                    HistoryDayHeader(
                                        style = style,
                                        tokens = tokens,
                                        title = group.header,
                                        accent = tokens.warning,
                                        count = group.tasks.size
                                    )
                                }
                                items(group.tasks, key = { "hist-missed-${it.id}" }) { task ->
                                    taskRow(task, MainTab.MISSED)
                                }
                            }
                        }
                    }

                    MainTab.PLAN -> Unit
                }
            }
        }
    }
}

@Composable
private fun HistoryDayHeader(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    title: String,
    accent: Color,
    count: Int
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp)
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
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HistoryEmptyStateCard(
    tokens: AssistantThemeTokens,
    title: String,
    subtitle: String
) {
    ObsidianCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary
            )
        }
    }
}

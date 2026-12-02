package ai.lifemanager.escalator.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Thumb-zone bottom navigation rendered for Focus (docked tactical command bar) and
 * Paper (floating elevated capsule pill). Obsidian preserves its existing top-circle navigation.
 */
@Composable
fun StyleNavigationBar(
    current: AppNavDestination,
    activeTaskCount: Int,
    setupNeedsAttention: Boolean,
    onSelect: (AppNavDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalAppUiStyle.current
    if (style == AppUiStyle.OBSIDIAN) return
    val tokens = LocalAssistantTokens.current
    val haptic = LocalHapticFeedback.current

    when (style) {
        AppUiStyle.OBSIDIAN -> Unit
        AppUiStyle.FOCUS -> {
            Surface(
                color = Color(0xFF0A0D10),
                border = BorderStroke(1.dp, tokens.borderSubtle),
                modifier = modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FocusNavItem(
                        icon = AppIcons.Sparkle,
                        label = "Фокус",
                        selected = current == AppNavDestination.HOME,
                        badgeText = null,
                        showAttentionDot = false,
                        tokens = tokens,
                        onClick = {
                            if (current != AppNavDestination.HOME) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(AppNavDestination.HOME)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    FocusNavItem(
                        icon = AppIcons.Tasks,
                        label = "План",
                        selected = current == AppNavDestination.TASKS,
                        badgeText = if (activeTaskCount > 0) activeTaskCount.toString() else null,
                        showAttentionDot = false,
                        tokens = tokens,
                        onClick = {
                            if (current != AppNavDestination.TASKS) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(AppNavDestination.TASKS)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    FocusNavItem(
                        icon = AppIcons.Wallet,
                        label = "Бюджет",
                        selected = current == AppNavDestination.WALLET,
                        badgeText = null,
                        showAttentionDot = false,
                        tokens = tokens,
                        onClick = {
                            if (current != AppNavDestination.WALLET) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(AppNavDestination.WALLET)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    FocusNavItem(
                        icon = AppIcons.Lightbulb,
                        label = "Идеи",
                        selected = current == AppNavDestination.IDEAS,
                        badgeText = null,
                        showAttentionDot = false,
                        tokens = tokens,
                        onClick = {
                            if (current != AppNavDestination.IDEAS) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(AppNavDestination.IDEAS)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    FocusNavItem(
                        icon = AppIcons.Settings,
                        label = "Пульт",
                        selected = current == AppNavDestination.SETTINGS,
                        badgeText = null,
                        showAttentionDot = setupNeedsAttention,
                        tokens = tokens,
                        onClick = {
                            if (current != AppNavDestination.SETTINGS) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(AppNavDestination.SETTINGS)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        AppUiStyle.PAPER -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = tokens.surface,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PaperNavItem(
                            icon = AppIcons.Sparkle,
                            label = "Секретарь",
                            selected = current == AppNavDestination.HOME,
                            badgeText = null,
                            showDot = false,
                            dotColor = tokens.accentPrimary,
                            tokens = tokens,
                            onClick = {
                                if (current != AppNavDestination.HOME) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(AppNavDestination.HOME)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        PaperNavItem(
                            icon = AppIcons.Tasks,
                            label = "Задачи",
                            selected = current == AppNavDestination.TASKS,
                            badgeText = if (activeTaskCount > 0) activeTaskCount.toString() else null,
                            showDot = false,
                            dotColor = tokens.accentPrimary,
                            tokens = tokens,
                            onClick = {
                                if (current != AppNavDestination.TASKS) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(AppNavDestination.TASKS)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        PaperNavItem(
                            icon = AppIcons.Wallet,
                            label = "Бюджет",
                            selected = current == AppNavDestination.WALLET,
                            badgeText = null,
                            showDot = false,
                            dotColor = tokens.accentPrimary,
                            tokens = tokens,
                            onClick = {
                                if (current != AppNavDestination.WALLET) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(AppNavDestination.WALLET)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        PaperNavItem(
                            icon = AppIcons.Lightbulb,
                            label = "Идеи",
                            selected = current == AppNavDestination.IDEAS,
                            badgeText = null,
                            showDot = false,
                            dotColor = tokens.accentPrimary,
                            tokens = tokens,
                            onClick = {
                                if (current != AppNavDestination.IDEAS) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(AppNavDestination.IDEAS)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        PaperNavItem(
                            icon = AppIcons.Settings,
                            label = "Настройки",
                            selected = current == AppNavDestination.SETTINGS,
                            badgeText = null,
                            showDot = setupNeedsAttention,
                            dotColor = tokens.warning,
                            tokens = tokens,
                            onClick = {
                                if (current != AppNavDestination.SETTINGS) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(AppNavDestination.SETTINGS)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeText: String?,
    showAttentionDot: Boolean,
    tokens: AssistantThemeTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) tokens.accentPrimary else tokens.textMuted
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .heightIn(min = 56.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(bottom = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(2.dp)
                .background(if (selected) tokens.accentPrimary else Color.Transparent)
        )
        Box(contentAlignment = Alignment.TopEnd) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(start = 4.dp, top = 4.dp, end = 4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
                if (badgeText != null) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = tokens.accentPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            if (showAttentionDot) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(tokens.warning)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 11.sp,
                lineHeight = 13.sp,
                letterSpacing = 0.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            softWrap = false
        )
    }
}

@Composable
private fun PaperNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeText: String?,
    showDot: Boolean,
    dotColor: Color,
    tokens: AssistantThemeTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) tokens.accentPrimary.copy(alpha = 0.12f) else Color.Transparent
    val contentColor = if (selected) tokens.accentPrimary else tokens.textSecondary
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        modifier = modifier
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Tab, onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    if (badgeText != null) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = tokens.accentPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                if (showDot) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    letterSpacing = 0.sp
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false
            )
        }
    }
}

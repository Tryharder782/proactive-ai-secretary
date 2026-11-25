package ai.lifemanager.escalator.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Visual wireframe switcher rendered in Settings for comparing all three full UI styles live. */
@Composable
fun UiStylePickerSection(
    selected: AppUiStyle,
    onSelect: (AppUiStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTokens = LocalAssistantTokens.current
    val haptic = LocalHapticFeedback.current

    ObsidianCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Стиль интерфейса",
                    style = MaterialTheme.typography.titleMedium,
                    color = activeTokens.textPrimary
                )
                Text(
                    text = "Меняет структуру экранов, навигацию и палитру",
                    style = MaterialTheme.typography.bodySmall,
                    color = activeTokens.textMuted
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppUiStyle.entries.forEach { candidate ->
                    val isSelected = candidate == selected
                    val candidateTokens = AssistantThemeTokens.forStyle(candidate)
                    val borderColor = if (isSelected) activeTokens.accentPrimary else activeTokens.borderSubtle
                    val borderWidth = if (isSelected) 2.dp else 1.dp

                    Surface(
                        shape = RoundedCornerShape(activeTokens.controlCorner),
                        color = if (isSelected) {
                            activeTokens.accentPrimary.copy(alpha = 0.08f)
                        } else {
                            activeTokens.surfaceElevated
                        },
                        border = BorderStroke(borderWidth, borderColor),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 128.dp)
                            .clip(RoundedCornerShape(activeTokens.controlCorner))
                            .semantics { this.selected = isSelected }
                            .clickable(role = Role.RadioButton) {
                                if (candidate != selected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(candidate)
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            StyleMiniMockup(
                                style = candidate,
                                tokens = candidateTokens,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(66.dp)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = candidate.displayName,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) activeTokens.accentPrimary else activeTokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(activeTokens.accentPrimary)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Check,
                                            contentDescription = null,
                                            tint = activeTokens.onAccent,
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(activeTokens.controlCorner),
                color = activeTokens.surfaceElevated,
                border = BorderStroke(1.dp, activeTokens.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "${selected.displayName} · ${selected.shortSubtitle}",
                        style = MaterialTheme.typography.labelLarge,
                        color = activeTokens.textPrimary
                    )
                    Text(
                        text = selected.uxDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = activeTokens.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleMiniMockup(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tokens.canvas,
        border = BorderStroke(1.dp, tokens.borderStrong),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            when (style) {
                AppUiStyle.OBSIDIAN -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(24.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(tokens.textSecondary)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(tokens.surfaceElevated))
                            Box(Modifier.size(7.dp).clip(CircleShape).background(tokens.surfaceElevated))
                        }
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(tokens.accentPrimary)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(tokens.surface)
                            .border(1.dp, tokens.borderSubtle, RoundedCornerShape(6.dp))
                    )
                }

                AppUiStyle.FOCUS -> {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(4.dp)
                            .background(tokens.accentPrimary)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(tokens.surface)
                            .border(1.dp, tokens.borderSubtle, RoundedCornerShape(4.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(22.dp)
                                .background(tokens.accentPrimary)
                        )
                        Column(
                            modifier = Modifier.padding(horizontal = 5.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(Modifier.width(28.dp).height(3.dp).background(tokens.textPrimary))
                            Box(Modifier.width(18.dp).height(3.dp).background(tokens.success))
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(9.dp)
                            .background(tokens.surfaceElevated),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width(10.dp).height(2.dp).background(tokens.accentPrimary))
                        Box(Modifier.width(10.dp).height(2.dp).background(tokens.textMuted))
                        Box(Modifier.width(10.dp).height(2.dp).background(tokens.textMuted))
                    }
                }

                AppUiStyle.PAPER -> {
                    Box(
                        modifier = Modifier
                            .width(30.dp)
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(tokens.textPrimary)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(20.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(tokens.surface)
                            .border(1.dp, tokens.borderSubtle, RoundedCornerShape(7.dp))
                            .padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .border(1.2.dp, tokens.accentPrimary, CircleShape)
                        )
                        Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(tokens.textSecondary))
                        Spacer(Modifier.width(2.dp))
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(tokens.surface)
                            .border(1.dp, tokens.borderSubtle, CircleShape)
                    )
                }
            }
        }
    }
}

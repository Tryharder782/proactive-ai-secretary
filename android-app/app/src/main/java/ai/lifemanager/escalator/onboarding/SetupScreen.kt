package ai.lifemanager.escalator.onboarding

import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun SetupScreen(
    items: List<SetupItem>,
    busy: Boolean,
    message: String?,
    rationale: SetupCapability?,
    onAction: (SetupCapability) -> Unit,
    onRefresh: () -> Unit,
    onConfirmRationale: () -> Unit,
    onDismissRationale: () -> Unit,
    onOpenMaterials: (() -> Unit)? = null,
    onOpenTodayTasks: (() -> Unit)? = null,
    onOpenAssistantHome: (() -> Unit)? = null,
    buildDescription: String? = null,
    onCheckServer: (() -> Unit)? = null
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }
    val grantedCount = items.count { it.status == SetupItem.Status.GRANTED }
    val refreshLabel = stringResource(R.string.setup_refresh)

    AssistantTheme {
        Scaffold(
            containerColor = AssistantPalette.Canvas,
            snackbarHost = { SnackbarHost(snackbar) }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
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
                    verticalArrangement = Arrangement.spacedBy(metrics.sectionGap)
                ) {
                    item {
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
                                onOpenAssistantHome?.let { goHome ->
                                    Surface(
                                        shape = CircleShape,
                                        color = AssistantPalette.Surface,
                                        border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .semantics { contentDescription = "К ассистенту" }
                                            .clickable(role = Role.Button, onClick = goHome)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = AppIcons.Back,
                                                contentDescription = null,
                                                tint = AssistantPalette.TextPrimary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.setup_title),
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = AssistantPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(R.string.setup_progress, grantedCount, items.size),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = AssistantPalette.Surface,
                                border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .semantics { contentDescription = refreshLabel }
                                    .clickable(enabled = !busy, role = Role.Button, onClick = onRefresh)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.Refresh,
                                        contentDescription = null,
                                        tint = AssistantPalette.TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        FleetingThinkingBar(active = busy, flareKey = buildDescription)
                    }

                    if (onOpenAssistantHome != null || onOpenTodayTasks != null || onOpenMaterials != null) {
                        item {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                onOpenAssistantHome?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Sparkle,
                                        label = "К ассистенту",
                                        accent = AssistantPalette.AccentBlue,
                                        onClick = it
                                    )
                                }
                                onOpenTodayTasks?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Tasks,
                                        label = "Задачи",
                                        accent = AssistantPalette.TextSecondary,
                                        onClick = it
                                    )
                                }
                                onOpenMaterials?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Notes,
                                        label = "Конспекты",
                                        accent = AssistantPalette.TextSecondary,
                                        onClick = it
                                    )
                                }
                            }
                        }
                    }

                    items(items, key = { it.capability }) { item ->
                        val granted = item.status == SetupItem.Status.GRANTED
                        val unavailable = item.status == SetupItem.Status.UNAVAILABLE
                        ObsidianCard(
                            borderColor = when {
                                granted -> AssistantPalette.BorderSubtle
                                unavailable -> AssistantPalette.BorderSubtle
                                else -> AssistantPalette.Warning.copy(alpha = 0.35f)
                            }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 15.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (granted) AppIcons.Check else AppIcons.Settings,
                                        contentDescription = null,
                                        tint = when {
                                            granted -> AssistantPalette.Success
                                            unavailable -> AssistantPalette.TextMuted
                                            else -> AssistantPalette.Warning
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(item.capability.titleRes),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = AssistantPalette.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = when (item.status) {
                                            SetupItem.Status.GRANTED -> stringResource(R.string.setup_granted)
                                            SetupItem.Status.NEEDS_ACTION -> "Нужно"
                                            SetupItem.Status.UNAVAILABLE -> "Недоступно"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (item.status) {
                                            SetupItem.Status.GRANTED -> AssistantPalette.Success
                                            SetupItem.Status.NEEDS_ACTION -> AssistantPalette.Warning
                                            SetupItem.Status.UNAVAILABLE -> AssistantPalette.TextMuted
                                        },
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }

                                Text(
                                    text = stringResource(item.capability.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextSecondary
                                )

                                if (!unavailable) {
                                    val actionLabel = if (granted) {
                                        stringResource(
                                            R.string.setup_change,
                                            stringResource(item.capability.titleRes)
                                        )
                                    } else {
                                        stringResource(item.capability.actionRes)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (granted) {
                                            AssistantPalette.SurfaceElevated
                                        } else {
                                            AssistantPalette.AccentBlue.copy(alpha = 0.14f)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (granted) {
                                                AssistantPalette.BorderSubtle
                                            } else {
                                                AssistantPalette.AccentBlue.copy(alpha = 0.50f)
                                            }
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(enabled = !busy, role = Role.Button) {
                                                onAction(item.capability)
                                            }
                                    ) {
                                        Text(
                                            text = actionLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (granted) {
                                                AssistantPalette.TextSecondary
                                            } else {
                                                AssistantPalette.AccentBlue
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (buildDescription != null) {
                        item {
                            ObsidianCard {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(15.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Диагностика версии",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = AssistantPalette.TextPrimary
                                    )
                                    Text(
                                        text = buildDescription,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.TextSecondary
                                    )
                                    onCheckServer?.let { check ->
                                        Button(
                                            onClick = check,
                                            enabled = !busy,
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = AssistantPalette.SurfaceInteractive,
                                                contentColor = AssistantPalette.TextPrimary
                                            )
                                        ) {
                                            Text("Проверить сервер", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        rationale?.let { capability ->
            AlertDialog(
                onDismissRequest = onDismissRationale,
                containerColor = AssistantPalette.SurfaceElevated,
                title = { Text(stringResource(capability.titleRes), color = AssistantPalette.TextPrimary) },
                text = { Text(stringResource(capability.descriptionRes), color = AssistantPalette.TextSecondary) },
                confirmButton = { TextButton(onClick = onConfirmRationale) { Text(stringResource(R.string.setup_request_again)) } },
                dismissButton = { TextButton(onClick = onDismissRationale) { Text(stringResource(R.string.setup_later)) } }
            )
        }
    }
}

@Composable
private fun SetupNavChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = AssistantPalette.Surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = AssistantPalette.TextPrimary,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

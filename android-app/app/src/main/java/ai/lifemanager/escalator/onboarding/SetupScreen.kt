package ai.lifemanager.escalator.onboarding

import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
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
                            modifier = Modifier.weight(1f)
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
                            Column {
                                Text(
                                    text = stringResource(R.string.setup_title),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = AssistantPalette.TextPrimary
                                )
                                Text(
                                    text = "Готово: $grantedCount из ${items.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextMuted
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
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            onOpenAssistantHome?.let {
                                OutlinedButton(
                                    onClick = it,
                                    border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.5f)),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("К ассистенту")
                                }
                            }
                            onOpenTodayTasks?.let {
                                OutlinedButton(onClick = it, modifier = Modifier.weight(1f)) {
                                    Text("Задачи")
                                }
                            }
                            onOpenMaterials?.let {
                                OutlinedButton(onClick = it, modifier = Modifier.weight(1f)) {
                                    Text("Конспекты")
                                }
                            }
                        }
                    }
                }

                items(items, key = { it.capability }) { item ->
                    val granted = item.status == SetupItem.Status.GRANTED
                    ObsidianCard(
                        borderColor = if (granted) AssistantPalette.BorderSubtle else AssistantPalette.Warning.copy(alpha = 0.35f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = if (granted) AppIcons.Check else AppIcons.Settings,
                                        contentDescription = null,
                                        tint = if (granted) AssistantPalette.Success else AssistantPalette.Warning,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = stringResource(item.capability.titleRes),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = AssistantPalette.TextPrimary
                                    )
                                }
                                Text(
                                    text = stringResource(item.capability.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AssistantPalette.TextSecondary
                                )
                            }

                            if (!granted) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = AssistantPalette.AccentBlue.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, AssistantPalette.AccentBlue.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable(enabled = !busy, role = Role.Button) {
                                            onAction(item.capability)
                                        }
                                ) {
                                    Text(
                                        text = stringResource(item.capability.actionRes),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = AssistantPalette.AccentBlue,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.setup_granted),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AssistantPalette.Success
                                )
                            }
                        }
                    }
                }

                if (buildDescription != null) {
                    item {
                        ObsidianCard {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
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
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = AssistantPalette.SurfaceInteractive,
                                            contentColor = AssistantPalette.TextPrimary
                                        )
                                    ) {
                                        Text("Проверить сервер")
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

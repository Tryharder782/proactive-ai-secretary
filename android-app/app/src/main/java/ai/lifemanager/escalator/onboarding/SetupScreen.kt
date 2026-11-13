package ai.lifemanager.escalator.onboarding

import ai.lifemanager.escalator.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.setup_progress,
                            items.count { it.status == SetupItem.Status.GRANTED }, items.size))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (onOpenAssistantHome != null) {
                                Button(onClick = onOpenAssistantHome, enabled = !busy) {
                                    Text("Перейти к ассистенту")
                                }
                            }
                            OutlinedButton(onClick = onRefresh, enabled = !busy) {
                                Text(stringResource(R.string.setup_refresh))
                            }
                        }
                        if (onOpenTodayTasks != null || onOpenMaterials != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (onOpenTodayTasks != null) {
                                    OutlinedButton(onClick = onOpenTodayTasks, enabled = !busy) {
                                        Text("Задачи на сегодня")
                                    }
                                }
                                if (onOpenMaterials != null) {
                                    OutlinedButton(onClick = onOpenMaterials, enabled = !busy) {
                                        Text("Учебные конспекты")
                                    }
                                }
                            }
                        }
                    }
                }
                items(items, key = { it.capability }) { item ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(item.capability.titleRes), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(item.capability.descriptionRes))
                            val statusRes = when (item.status) {
                                SetupItem.Status.GRANTED -> R.string.setup_granted
                                SetupItem.Status.NEEDS_ACTION -> R.string.setup_needs_action
                                SetupItem.Status.UNAVAILABLE -> R.string.setup_unavailable
                            }
                            Text(stringResource(statusRes), color = if (item.status == SetupItem.Status.GRANTED) {
                                MaterialTheme.colorScheme.primary
                            } else MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(
                                onClick = { onAction(item.capability) },
                                enabled = !busy && item.status != SetupItem.Status.UNAVAILABLE,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (item.status == SetupItem.Status.GRANTED) {
                                    stringResource(R.string.setup_change, stringResource(item.capability.titleRes))
                                } else stringResource(item.capability.actionRes))
                            }
                        }
                    }
                }
                if (buildDescription != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Диагностика версии", style = MaterialTheme.typography.titleLarge)
                                Text(buildDescription, style = MaterialTheme.typography.bodySmall)
                                if (onCheckServer != null) {
                                    OutlinedButton(onClick = onCheckServer, enabled = !busy) {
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
                title = { Text(stringResource(capability.titleRes)) },
                text = { Text(stringResource(capability.descriptionRes)) },
                confirmButton = { TextButton(onClick = onConfirmRationale) { Text(stringResource(R.string.setup_request_again)) } },
                dismissButton = { TextButton(onClick = onDismissRationale) { Text(stringResource(R.string.setup_later)) } }
            )
        }
    }
}

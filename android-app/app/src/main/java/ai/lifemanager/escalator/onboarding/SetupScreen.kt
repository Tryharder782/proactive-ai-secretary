package ai.lifemanager.escalator.onboarding

import ai.lifemanager.escalator.R
import ai.lifemanager.escalator.net.BackendNode
import ai.lifemanager.escalator.net.BackendRouterSnapshot
import ai.lifemanager.escalator.net.RoutingMode
import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import ai.lifemanager.escalator.updates.AppUpdatePolicy
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppNavDestination
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
    onOpenWallet: (() -> Unit)? = null,
    onOpenIdeas: (() -> Unit)? = null,
    onOpenAnalytics: (() -> Unit)? = null,
    onOpenAppUsage: (() -> Unit)? = null,
    onOpenAssistantHome: (() -> Unit)? = null,
    buildDescription: String? = null,
    onCheckServer: (() -> Unit)? = null,
    activeTaskCount: Int = 0,
    appUpdateStatus: String? = null,
    appUpdateAvailable: AppUpdateInfoResponse? = null,
    appUpdateBusy: Boolean = false,
    appUpdateProgress: Float? = null,
    onCheckAppUpdate: (() -> Unit)? = null,
    onDownloadAndInstallUpdate: (() -> Unit)? = null,
    routerSnapshot: BackendRouterSnapshot? = null,
    pcProbeBusy: Boolean = false,
    onSelectRoutingMode: ((RoutingMode) -> Unit)? = null,
    onSavePcUrl: ((String) -> Unit)? = null,
    onProbePcServer: (() -> Unit)? = null
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }
    val grantedCount = items.count { it.status == SetupItem.Status.GRANTED }
    val refreshLabel = stringResource(R.string.setup_refresh)

    AssistantTheme {
        val context = LocalContext.current
        val style = LocalAppUiStyle.current
        val tokens = LocalAssistantTokens.current
        val showBottomNav = style != AppUiStyle.OBSIDIAN &&
            onOpenAssistantHome != null &&
            onOpenTodayTasks != null
        val setupNeedsAttention = items.any { it.status == SetupItem.Status.NEEDS_ACTION }
        val headerIconShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
        val headerIconSize = if (style == AppUiStyle.OBSIDIAN) 38.dp else 48.dp

        Scaffold(
            containerColor = tokens.canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (showBottomNav) {
                    StyleNavigationBar(
                        current = AppNavDestination.SETTINGS,
                        activeTaskCount = activeTaskCount,
                        setupNeedsAttention = setupNeedsAttention,
                        onSelect = { dest ->
                            when (dest) {
                                AppNavDestination.HOME -> onOpenAssistantHome?.invoke()
                                AppNavDestination.TASKS -> onOpenTodayTasks?.invoke()
                                AppNavDestination.WALLET -> onOpenWallet?.invoke()
                                AppNavDestination.IDEAS -> onOpenIdeas?.invoke()
                                AppNavDestination.SETTINGS -> Unit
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
                                if (!showBottomNav) {
                                    onOpenAssistantHome?.let { goHome ->
                                        Surface(
                                            shape = headerIconShape,
                                            color = tokens.surface,
                                            border = BorderStroke(1.dp, tokens.borderSubtle),
                                            modifier = Modifier
                                                .size(headerIconSize)
                                                .clip(headerIconShape)
                                                .semantics { contentDescription = "К ассистенту" }
                                                .clickable(role = Role.Button, onClick = goHome)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = AppIcons.Back,
                                                    contentDescription = null,
                                                    tint = tokens.textPrimary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.setup_title),
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = tokens.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(R.string.setup_progress, grantedCount, items.size),
                                        style = if (style == AppUiStyle.FOCUS) {
                                            MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                        } else {
                                            MaterialTheme.typography.bodySmall
                                        },
                                        color = tokens.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Surface(
                                shape = headerIconShape,
                                color = tokens.surface,
                                shadowElevation = if (style == AppUiStyle.PAPER) 2.dp else 0.dp,
                                border = BorderStroke(1.dp, tokens.borderSubtle),
                                modifier = Modifier
                                    .size(headerIconSize)
                                    .clip(headerIconShape)
                                    .semantics { contentDescription = refreshLabel }
                                    .clickable(enabled = !busy, role = Role.Button, onClick = onRefresh)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = AppIcons.Refresh,
                                        contentDescription = null,
                                        tint = tokens.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!showBottomNav && (onOpenAssistantHome != null || onOpenTodayTasks != null || onOpenIdeas != null || onOpenMaterials != null)) {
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
                                        accent = tokens.accentPrimary,
                                        onClick = it
                                    )
                                }
                                onOpenTodayTasks?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Tasks,
                                        label = "Задачи",
                                        accent = tokens.textSecondary,
                                        onClick = it
                                    )
                                }
                                onOpenIdeas?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Lightbulb,
                                        label = "Идеи",
                                        accent = tokens.textSecondary,
                                        onClick = it
                                    )
                                }
                                onOpenMaterials?.let {
                                    SetupNavChip(
                                        icon = AppIcons.Notes,
                                        label = "Конспекты",
                                        accent = tokens.textSecondary,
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
                                granted -> tokens.borderSubtle
                                unavailable -> tokens.borderSubtle
                                else -> tokens.warning.copy(alpha = 0.40f)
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
                                            granted -> tokens.success
                                            unavailable -> tokens.textMuted
                                            else -> tokens.warning
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(item.capability.titleRes),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = tokens.textPrimary,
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
                                            SetupItem.Status.GRANTED -> tokens.success
                                            SetupItem.Status.NEEDS_ACTION -> tokens.warning
                                            SetupItem.Status.UNAVAILABLE -> tokens.textMuted
                                        },
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }

                                Text(
                                    text = stringResource(item.capability.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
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
                                        shape = RoundedCornerShape(tokens.chipCorner),
                                        color = if (granted) {
                                            tokens.surfaceElevated
                                        } else {
                                            tokens.accentPrimary.copy(alpha = 0.14f)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (granted) {
                                                tokens.borderSubtle
                                            } else {
                                                tokens.accentPrimary.copy(alpha = 0.50f)
                                            }
                                        ),
                                        modifier = Modifier
                                            .then(if (style == AppUiStyle.OBSIDIAN) Modifier else Modifier.heightIn(min = 44.dp))
                                            .clip(RoundedCornerShape(tokens.chipCorner))
                                            .clickable(enabled = !busy, role = Role.Button) {
                                                onAction(item.capability)
                                            }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = actionLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (granted) {
                                                    tokens.textSecondary
                                                } else {
                                                    tokens.accentPrimary
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (onOpenAnalytics != null) {
                        item {
                            ObsidianCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy, role = Role.Button) { onOpenAnalytics() }
                                        .padding(15.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(tokens.controlCorner),
                                        color = tokens.accentPrimary.copy(alpha = 0.14f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = AppIcons.Analytics,
                                                contentDescription = null,
                                                tint = tokens.accentPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Расход ИИ / API",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = "Токены, латентность, ошибки и оценка расходов Gemini API",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(tokens.chipCorner),
                                        color = tokens.surfaceInteractive,
                                        border = BorderStroke(1.dp, tokens.borderSubtle),
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .clip(RoundedCornerShape(tokens.chipCorner))
                                            .clickable(enabled = !busy, role = Role.Button) { onOpenAnalytics() }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "Открыть",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = tokens.accentPrimary,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (onOpenAppUsage != null) {
                        item {
                            ObsidianCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy, role = Role.Button) { onOpenAppUsage() }
                                        .padding(15.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(tokens.controlCorner),
                                        color = tokens.accentSecondary.copy(alpha = 0.14f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = AppIcons.ScreenTime,
                                                contentDescription = null,
                                                tint = tokens.accentSecondary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Экранное время",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = tokens.textPrimary
                                        )
                                        Text(
                                            text = "Статистика по приложениям с вашим согласием и полным удалением",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(tokens.chipCorner),
                                        color = tokens.surfaceInteractive,
                                        border = BorderStroke(1.dp, tokens.borderSubtle),
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .clip(RoundedCornerShape(tokens.chipCorner))
                                            .clickable(enabled = !busy, role = Role.Button) { onOpenAppUsage() }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "Открыть",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = tokens.accentPrimary,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (routerSnapshot != null) {
                        item {
                            val currentPcUrl = routerSnapshot.pcBaseUrl.orEmpty()
                            var pcUrlDraft by remember(currentPcUrl) { mutableStateOf(currentPcUrl) }
                            val pcActive = routerSnapshot.lastActiveNode == BackendNode.PC
                            val badgeText = when {
                                pcActive && routerSnapshot.lastPcLatencyMs != null ->
                                    "ПК · ${routerSnapshot.lastPcLatencyMs} мс"
                                pcActive -> "ПК · активен"
                                routerSnapshot.mode == RoutingMode.GCP_ONLY -> "GCP · вручную"
                                routerSnapshot.pcReachable == true -> "ПК готов"
                                else -> "GCP (резерв)"
                            }
                            val badgeColor = if (pcActive || routerSnapshot.pcReachable == true) {
                                tokens.success
                            } else {
                                tokens.accentPrimary
                            }
                            val urlDirty = pcUrlDraft.trim() != currentPcUrl

                            ObsidianCard {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(15.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Сервер и маршрутизация",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = tokens.textPrimary,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = badgeColor.copy(alpha = 0.14f),
                                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.40f))
                                        ) {
                                            Text(
                                                text = badgeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = badgeColor,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "Приоритет — ПК через Tailscale Funnel (быстрый отклик). Когда ПК выключен, запросы автоматически идут на GCP.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        RoutingMode.entries.forEach { mode ->
                                            val selected = routerSnapshot.mode == mode
                                            Surface(
                                                shape = RoundedCornerShape(tokens.chipCorner),
                                                color = if (selected) {
                                                    tokens.accentPrimary.copy(alpha = 0.16f)
                                                } else {
                                                    tokens.surfaceElevated
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) tokens.accentPrimary else tokens.borderSubtle
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 44.dp)
                                                    .clip(RoundedCornerShape(tokens.chipCorner))
                                                    .clickable(
                                                        enabled = onSelectRoutingMode != null,
                                                        role = Role.RadioButton
                                                    ) {
                                                        onSelectRoutingMode?.invoke(mode)
                                                    }
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        text = mode.labelRu,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    OutlinedTextField(
                                        value = pcUrlDraft,
                                        onValueChange = { pcUrlDraft = it },
                                        label = { Text("HTTPS-адрес ПК (Tailscale Funnel)") },
                                        placeholder = { Text("https://your-pc.ts.net") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Uri,
                                            imeAction = ImeAction.Done
                                        ),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = tokens.textPrimary,
                                            unfocusedTextColor = tokens.textPrimary,
                                            focusedBorderColor = tokens.accentPrimary,
                                            unfocusedBorderColor = tokens.borderSubtle
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (onSavePcUrl != null) {
                                            Button(
                                                onClick = { onSavePcUrl(pcUrlDraft) },
                                                enabled = urlDirty && !busy && !pcProbeBusy,
                                                shape = RoundedCornerShape(tokens.controlCorner),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = tokens.surfaceInteractive,
                                                    contentColor = tokens.textPrimary
                                                ),
                                                modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                                            ) {
                                                Text("Сохранить", maxLines = 1, softWrap = false)
                                            }
                                        }
                                        if (onProbePcServer != null) {
                                            Button(
                                                onClick = onProbePcServer,
                                                enabled = !busy && !pcProbeBusy,
                                                shape = RoundedCornerShape(tokens.controlCorner),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = tokens.accentPrimary.copy(alpha = 0.16f),
                                                    contentColor = tokens.accentPrimary
                                                ),
                                                modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                                            ) {
                                                Text(
                                                    text = if (pcProbeBusy) "Проверяю…" else "Проверить ПК",
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }

                                    val pcErr = routerSnapshot.lastPcError
                                    if (routerSnapshot.pcReachable == false && !pcErr.isNullOrBlank()) {
                                        Text(
                                            text = "ПК: $pcErr",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = tokens.textMuted,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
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
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = buildDescription,
                                        style = if (style == AppUiStyle.FOCUS) {
                                            MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                                        } else {
                                            MaterialTheme.typography.bodySmall
                                        },
                                        color = tokens.textSecondary
                                    )
                                    onCheckServer?.let { check ->
                                        Button(
                                            onClick = check,
                                            enabled = !busy && !appUpdateBusy,
                                            shape = RoundedCornerShape(tokens.controlCorner),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = tokens.surfaceInteractive,
                                                contentColor = tokens.textPrimary
                                            ),
                                            modifier = if (style == AppUiStyle.OBSIDIAN) Modifier else Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Проверить сервер", maxLines = 1, softWrap = false)
                                        }
                                    }
                                    if (onCheckAppUpdate != null) {
                                        val remote = appUpdateAvailable
                                        Text(
                                            text = "Обновление приложения",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = tokens.textPrimary,
                                            modifier = Modifier.padding(top = 6.dp)
                                        )
                                        if (!appUpdateStatus.isNullOrBlank()) {
                                            Text(
                                                text = appUpdateStatus,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (remote != null) tokens.success else tokens.textSecondary
                                            )
                                        }
                                        val notes = remote?.releaseNotes?.trim().orEmpty()
                                        if (notes.isNotEmpty()) {
                                            Text(
                                                text = notes,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = tokens.textMuted
                                            )
                                        }
                                        if (appUpdateProgress != null) {
                                            LinearProgressIndicator(
                                                progress = { appUpdateProgress.coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth(),
                                                color = tokens.accentPrimary,
                                                trackColor = tokens.surfaceInteractive
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = onCheckAppUpdate,
                                                enabled = !busy && !appUpdateBusy,
                                                shape = RoundedCornerShape(tokens.controlCorner),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = tokens.surfaceInteractive,
                                                    contentColor = tokens.textPrimary
                                                ),
                                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                            ) {
                                                Text(
                                                    text = if (appUpdateBusy && appUpdateProgress == null) "Проверяю…" else "Проверить обновления",
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (remote != null && onDownloadAndInstallUpdate != null) {
                                                val sizeLabel = AppUpdatePolicy.formatSizeMb(remote.sizeBytes)
                                                val installLabel = if (sizeLabel.isNotEmpty()) {
                                                    "Скачать и установить ($sizeLabel)"
                                                } else {
                                                    "Скачать и установить"
                                                }
                                                Button(
                                                    onClick = onDownloadAndInstallUpdate,
                                                    enabled = !appUpdateBusy,
                                                    shape = RoundedCornerShape(tokens.controlCorner),
                                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = tokens.accentPrimary,
                                                        contentColor = tokens.onAccent
                                                    ),
                                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                                ) {
                                                    Text(
                                                        text = installLabel,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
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

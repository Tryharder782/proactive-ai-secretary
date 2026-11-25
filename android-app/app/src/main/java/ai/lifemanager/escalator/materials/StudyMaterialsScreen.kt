package ai.lifemanager.escalator.materials

import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun StudyMaterialsScreen(
    subjectTag: String,
    title: String,
    content: String,
    items: List<StudyMaterialResponse>,
    busy: Boolean,
    message: String?,
    onSubjectTagChange: (String) -> Unit,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it) } }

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
                    .imePadding()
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
                                Surface(
                                    shape = CircleShape,
                                    color = AssistantPalette.Surface,
                                    border = BorderStroke(1.dp, AssistantPalette.BorderSubtle),
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .semantics { contentDescription = "Назад" }
                                        .clickable(role = Role.Button, onClick = onBack)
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Учебные конспекты",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = AssistantPalette.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Контекст для быстрого спринта",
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
                                    .semantics { contentDescription = "Обновить" }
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
                    ObsidianCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FleetingThinkingBar(active = busy, flareKey = items.size)
                            val fieldColors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AssistantPalette.AccentBlue,
                                unfocusedBorderColor = AssistantPalette.BorderSubtle,
                                focusedTextColor = AssistantPalette.TextPrimary,
                                unfocusedTextColor = AssistantPalette.TextPrimary
                            )
                            OutlinedTextField(
                                value = subjectTag,
                                onValueChange = onSubjectTagChange,
                                label = { Text("Предмет (например: Сети)") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = title,
                                onValueChange = onTitleChange,
                                label = { Text("Тема конспекта") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = content,
                                onValueChange = onContentChange,
                                label = { Text("Текст конспекта или лекции") },
                                minLines = 5,
                                maxLines = 10,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = onSave,
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AssistantPalette.AccentBlue,
                                    contentColor = AssistantPalette.OnAccent
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Сохранить конспект")
                            }
                        }
                    }
                }

                if (items.isEmpty()) {
                    item {
                        Text(
                            text = "Сохранённых конспектов пока нет.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AssistantPalette.TextMuted
                        )
                    }
                } else {
                    items(items, key = { it.id }) { item ->
                        ObsidianCard {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = item.subjectTag,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = AssistantPalette.AccentBlue
                                )
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = AssistantPalette.TextPrimary
                                )
                                Text(
                                    text = "~${item.tokenEstimate} токенов · " +
                                        if (item.cacheEligible) "95% кеш активен" else "Прямая вставка",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (item.cacheEligible) AssistantPalette.Success else AssistantPalette.TextMuted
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

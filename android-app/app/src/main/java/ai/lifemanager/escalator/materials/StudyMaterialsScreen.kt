package ai.lifemanager.escalator.materials

import ai.lifemanager.escalator.net.dto.StudyMaterialResponse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
    val normalizedChars = content.trim().length
    val estimatedTokens = if (normalizedChars == 0) 0 else maxOf(1, (normalizedChars + 3) / 4)

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Учебные конспекты", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Загрузите конспект или билеты по предмету для 95% кеширования префикса в спринтах с ИИ-тьютором.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = onBack, enabled = !busy) {
                                Text("Назад к настройкам")
                            }
                            OutlinedButton(onClick = onRefresh, enabled = !busy) {
                                Text("Обновить конспекты")
                            }
                        }
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = subjectTag,
                                onValueChange = { onSubjectTagChange(it.take(100)) },
                                label = { Text("Предмет (тег)") },
                                singleLine = true,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = title,
                                onValueChange = { onTitleChange(it.take(255)) },
                                label = { Text("Название конспекта") },
                                singleLine = true,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = content,
                                onValueChange = { onContentChange(it.take(SharedStudyMaterialDraft.MAX_CHARS)) },
                                label = { Text("Текст материала") },
                                minLines = 5,
                                maxLines = 12,
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Объём: $normalizedChars / ${SharedStudyMaterialDraft.MAX_CHARS} симв. (~$estimatedTokens токенов)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onSave,
                                enabled = !busy && subjectTag.isNotBlank() && title.isNotBlank() && content.isNotBlank(),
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
                            "Сохранённых конспектов пока нет.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(items, key = { it.id }) { item ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(item.subjectTag, style = MaterialTheme.typography.titleMedium)
                                Text(item.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "~${item.tokenEstimate} токенов (${item.charCount} симв.) · " +
                                        if (item.cacheEligible) "95% кеш активен" else "Прямая вставка (<1024 токенов)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (item.cacheEligible) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

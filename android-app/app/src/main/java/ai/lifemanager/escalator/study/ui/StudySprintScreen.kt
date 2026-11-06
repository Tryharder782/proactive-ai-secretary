package ai.lifemanager.escalator.study.ui

import ai.lifemanager.escalator.study.StudySprintState
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun StudySprintScreen(
    state: StudySprintState,
    onEdit: (String) -> Unit,
    onSend: () -> Unit,
    onDictate: () -> Unit,
    onFinish: () -> Unit,
    onCloseConfirmed: () -> Unit,
    onRecover: () -> Unit = {}
) {
    val session = state.session ?: return
    val context = LocalContext.current
    var remainingMs by remember(state.deadlineElapsedMs) { mutableLongStateOf(0) }
    LaunchedEffect(state.deadlineElapsedMs, state.report) {
        while (true) {
            remainingMs = state.remainingMs(SystemClock.elapsedRealtime(), System.currentTimeMillis(),
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1))
            if (remainingMs == 0L || state.report != null) break
            delay(250)
        }
    }
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("ПОДГОТОВКА К ЭКЗАМЕНУ", style = MaterialTheme.typography.labelLarge)
                if (state.report == null) {
                    val seconds = (remainingMs + 999) / 1000
                    Text(if (remainingMs > 0) "Осталось: ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
                        else "Время спринта истекло. Получите итоговый отчёт для завершения.")
                    Text(session.openingQuestion, style = MaterialTheme.typography.titleLarge)
                    if (state.lastAnswer.isNotBlank()) Text("Ваш последний ответ: ${state.lastAnswer}")
                    OutlinedTextField(value = state.draft, onValueChange = onEdit, label = { Text("Ваш ответ") },
                        enabled = !state.busy, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Button(onClick = onSend, enabled = !state.busy && state.draft.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text("Отправить ответ")
                    }
                    OutlinedButton(onClick = onDictate, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Продиктовать") }
                    Text("Проверьте текст перед отправкой. Ответ получит преподаватель этого спринта.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onFinish, enabled = !state.busy && state.draft.isBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text("Завершить и получить отчёт")
                    }
                    if (state.draft.isNotBlank()) Text("Перед завершением отправьте ответ или очистите поле.")
                    if (state.error != null) {
                        OutlinedButton(onClick = onRecover, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text("Обновить состояние спринта")
                        }
                    }
                } else {
                    Text("Спринт завершён", style = MaterialTheme.typography.headlineSmall)
                    Text("Освоение: ${state.report.masteryScore}%")
                    Text(state.report.summary)
                    Text(if (state.report.weakSpots.isEmpty()) "Слабые места не отмечены."
                        else "Повторить: ${state.report.weakSpots.joinToString(", ")}")
                    Button(onClick = onCloseConfirmed, modifier = Modifier.fillMaxWidth()) { Text("Закрыть спринт") }
                }
                if (state.busy) {
                    CircularProgressIndicator()
                    Text(if (state.finishing) "Получаю итоговый отчёт…" else "Преподаватель готовит ответ…")
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.notice?.let { Text(it) }
            }
        }
    }
}

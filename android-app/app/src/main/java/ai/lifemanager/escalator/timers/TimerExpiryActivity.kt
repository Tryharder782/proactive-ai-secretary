package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.StoredAlarm
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A normal, dismissible timer task. It never starts a study session or captures the microphone. */
class TimerExpiryActivity : ComponentActivity() {
    private val alarm = mutableStateOf<StoredAlarm?>(null)
    private val message = mutableStateOf("Проверка таймера…")
    private val busy = mutableStateOf(false)
    private var epoch = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            val audioStatus by TimerPlayback.status.collectAsState()
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(28.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
                        Text("Таймер", style = MaterialTheme.typography.labelLarge)
                        Text(message.value, style = MaterialTheme.typography.headlineLarge)
                        alarm.value?.let { current ->
                            Text(TimerNotifications.label(current), style = MaterialTheme.typography.titleLarge)
                            Text("Длительность: ${current.directive.timerSeconds} с")
                            if (current.completedStage == 0) {
                                Button(onClick = ::stopSignal, enabled = !busy.value, modifier = Modifier.fillMaxWidth()) {
                                    Text("Остановить сигнал")
                                }
                                if (audioStatus == TimerSignalStatus.UNAVAILABLE) {
                                    Text("Звук недоступен. Проверьте громкость будильника.")
                                    OutlinedButton(onClick = { runCatching { startForegroundService(Intent(this@TimerExpiryActivity, TimerRingingService::class.java)) } }) {
                                        Text("Повторить звук")
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (alarm.value?.completedStage == 0) "Закрыть экран" else "Закрыть")
                        }
                    }
                    }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); refresh() }

    private fun refresh() {
        val requestEpoch = ++epoch
        busy.value = false
        val task = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_TASK_ID)
        val generation = intent.getStringExtra(EscalationAlarmScheduler.EXTRA_GENERATION)
        lifecycleScope.launch {
            try {
                val current = task?.let { EscalationAlarmScheduler.current(this@TimerExpiryActivity, it) }
                if (requestEpoch != epoch) return@launch
                alarm.value = current?.takeIf { it.generation == generation && it.directive.timerSeconds != null }
                message.value = when {
                    alarm.value == null -> "Таймер уже остановлен или обновлён"
                    alarm.value!!.completedStage == 0 -> "Время вышло"
                    else -> "Таймер ещё не завершён"
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { if (requestEpoch == epoch) message.value = "Не удалось прочитать таймер. Откройте экран ещё раз." }
        }
    }

    private fun stopSignal() {
        val current = alarm.value ?: return
        if (busy.value) return
        busy.value = true
        val requestEpoch = epoch
        lifecycleScope.launch {
            try {
                val stopped = EscalationAlarmScheduler.stopTimerSignal(this@TimerExpiryActivity, current.taskId, current.generation)
                if (requestEpoch != epoch) return@launch
                alarm.value = null
                message.value = if (stopped) "Сигнал этого таймера остановлен" else "Таймер уже остановлен или обновлён"
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { if (requestEpoch == epoch) message.value = "Не удалось подтвердить остановку. Попробуйте ещё раз." }
            finally { if (requestEpoch == epoch) busy.value = false }
        }
    }
}

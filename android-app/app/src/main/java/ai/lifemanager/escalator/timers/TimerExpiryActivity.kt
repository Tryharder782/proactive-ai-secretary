package ai.lifemanager.escalator.timers

import ai.lifemanager.escalator.config.AppConfig
import ai.lifemanager.escalator.escalation.EscalationAlarmScheduler
import ai.lifemanager.escalator.escalation.FullScreenLockActivity
import ai.lifemanager.escalator.escalation.StoredAlarm
import ai.lifemanager.escalator.net.BackendOrchestratorRestClient
import ai.lifemanager.escalator.net.BackendResult
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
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

/**
 * Alarm/timer expiry screen offering the same execution lifecycle as task alarms:
 * Start -> Check-in -> Done, quick +15m snooze, voice reschedule, or pure signal stop.
 */
class TimerExpiryActivity : ComponentActivity() {
    private val alarm = mutableStateOf<StoredAlarm?>(null)
    private val message = mutableStateOf("Проверка сигнала…")
    private val busy = mutableStateOf(false)
    private var epoch = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContent {
            val audioStatus by TimerPlayback.status.collectAsState()
            AssistantTheme {
                Surface(color = AssistantPalette.Canvas, modifier = Modifier.fillMaxSize()) {
                    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .heightIn(min = maxHeight)
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
                        ) {
                            Text(
                                text = "Будильник / Таймер",
                                style = MaterialTheme.typography.labelLarge,
                                color = AssistantPalette.AccentBlue
                            )
                            Text(
                                text = message.value,
                                style = MaterialTheme.typography.headlineMedium,
                                color = AssistantPalette.TextPrimary
                            )
                            alarm.value?.let { current ->
                                Text(
                                    text = TimerNotifications.label(current),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = AssistantPalette.TextPrimary
                                )
                                current.directive.timerSeconds?.let { sec ->
                                    Text(
                                        text = "Отсчёт: ${formatSeconds(sec)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AssistantPalette.TextSecondary
                                    )
                                }

                                if (current.completedStage == 0 && audioStatus == TimerSignalStatus.UNAVAILABLE) {
                                    Text(
                                        text = "Звук недоступен. Проверьте громкость будильника.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AssistantPalette.Warning
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                startForegroundService(Intent(this@TimerExpiryActivity, TimerRingingService::class.java))
                                            }
                                        }
                                    ) {
                                        Text("Повторить звук")
                                    }
                                }

                                Button(
                                    onClick = ::startFollowUpFromTimer,
                                    enabled = !busy.value,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AssistantPalette.AccentBlue,
                                        contentColor = AssistantPalette.OnAccent
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                                ) {
                                    Text("Начал")
                                }

                                OutlinedButton(
                                    onClick = ::snooze15MinFromTimer,
                                    enabled = !busy.value,
                                    border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text("Перенести на 15 минут")
                                }

                                OutlinedButton(
                                    onClick = ::rescheduleByVoiceFromTimer,
                                    enabled = !busy.value,
                                    border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text("Перенести голосом")
                                }

                                if (current.completedStage == 0) {
                                    TextButton(
                                        onClick = ::stopSignal,
                                        enabled = !busy.value,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Просто выключить сигнал", color = AssistantPalette.TextMuted)
                                    }
                                }
                            } ?: run {
                                OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Закрыть")
                                }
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
                    alarm.value == null -> "Сигнал уже остановлен или обновлён"
                    alarm.value!!.completedStage == 0 -> "Время вышло"
                    else -> "Будильник активен"
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requestEpoch == epoch) message.value = "Не удалось прочитать сигнал. Откройте экран ещё раз."
            }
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
                message.value = if (stopped) "Сигнал остановлен" else "Сигнал уже остановлен или обновлён"
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requestEpoch == epoch) message.value = "Не удалось подтвердить остановку. Попробуйте ещё раз."
            } finally {
                if (requestEpoch == epoch) busy.value = false
            }
        }
    }

    private fun startFollowUpFromTimer() {
        val current = alarm.value ?: return
        if (busy.value) return
        busy.value = true
        val requestEpoch = epoch
        lifecycleScope.launch {
            try {
                if (current.completedStage == 0) {
                    EscalationAlarmScheduler.stopTimerSignal(this@TimerExpiryActivity, current.taskId, current.generation)
                }
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.startTask(current.taskId)) {
                    is BackendResult.Success -> {
                        res.value.alarmDirective?.let { EscalationAlarmScheduler.scheduleFromDirective(applicationContext, it) }
                        finish()
                    }
                    is BackendResult.Failure -> {
                        if (requestEpoch == epoch) message.value = res.message
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requestEpoch == epoch) message.value = "Не удалось поставить проверку."
            } finally {
                if (requestEpoch == epoch) busy.value = false
            }
        }
    }

    private fun snooze15MinFromTimer() {
        val current = alarm.value ?: return
        if (busy.value) return
        busy.value = true
        val requestEpoch = epoch
        lifecycleScope.launch {
            try {
                if (current.completedStage == 0) {
                    EscalationAlarmScheduler.stopTimerSignal(this@TimerExpiryActivity, current.taskId, current.generation)
                }
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.snoozeTask(current.taskId, minutes = 15)) {
                    is BackendResult.Success -> {
                        res.value.alarmDirective?.let { EscalationAlarmScheduler.scheduleFromDirective(applicationContext, it) }
                        finish()
                    }
                    is BackendResult.Failure -> {
                        if (requestEpoch == epoch) message.value = res.message
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requestEpoch == epoch) message.value = "Не удалось перенести на 15 минут."
            } finally {
                if (requestEpoch == epoch) busy.value = false
            }
        }
    }

    private fun rescheduleByVoiceFromTimer() {
        val current = alarm.value ?: return
        if (busy.value) return
        busy.value = true
        val requestEpoch = epoch
        lifecycleScope.launch {
            try {
                if (current.completedStage == 0) {
                    EscalationAlarmScheduler.stopTimerSignal(this@TimerExpiryActivity, current.taskId, current.generation)
                }
                val client = BackendOrchestratorRestClient(
                    baseUrl = AppConfig.backendBaseUrl,
                    deviceToken = AppConfig.deviceApiToken
                )
                when (val res = client.snoozeTask(current.taskId, minutes = 15, reason = "Голосовой перенос будильника")) {
                    is BackendResult.Success -> {
                        val directive = res.value.alarmDirective
                        val stored = directive?.let {
                            EscalationAlarmScheduler.scheduleFromDirective(applicationContext, it)
                        }
                        if (directive != null && stored != null) {
                            startActivity(
                                Intent(this@TimerExpiryActivity, FullScreenLockActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_TASK_ID, directive.taskId)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_GENERATION, stored.generation)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_STAGE, 0)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_ESCALATION_LEVEL, directive.escalationLevel.name.lowercase())
                                    .putExtra(EscalationAlarmScheduler.EXTRA_TTS_KICK_SCRIPT, directive.ttsKickScript)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_AUTO_OPEN_MIC, true)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_TASK_CATEGORY, directive.category)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_DURATION_MIN, directive.durationMin)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_HAS_DEADLINE, directive.hasDeadline)
                                    .putExtra(EscalationAlarmScheduler.EXTRA_TASK_STATUS, directive.taskStatus)
                            )
                        }
                        finish()
                    }
                    is BackendResult.Failure -> {
                        if (requestEpoch == epoch) message.value = res.message
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requestEpoch == epoch) message.value = "Не удалось открыть голосовой перенос."
            } finally {
                if (requestEpoch == epoch) busy.value = false
            }
        }
    }

    private fun formatSeconds(sec: Int): String =
        if (sec >= 60 && sec % 60 == 0) "${sec / 60} мин" else "$sec с"
}

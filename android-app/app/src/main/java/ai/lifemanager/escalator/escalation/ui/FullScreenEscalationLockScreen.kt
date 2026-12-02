@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package ai.lifemanager.escalator.escalation.ui

import ai.lifemanager.escalator.escalation.LockScreenActionPolicy
import ai.lifemanager.escalator.live.VoiceTurnStage
import ai.lifemanager.escalator.ui.theme.AdaptiveMetrics
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantPalette
import ai.lifemanager.escalator.ui.theme.AssistantTheme
import ai.lifemanager.escalator.ui.theme.FleetingThinkingBar
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import ai.lifemanager.escalator.ui.theme.TurnStagePill
import ai.lifemanager.escalator.ui.theme.VoiceStatusOrb
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// =============================================================================
// 5. JETPACK COMPOSE UI FOR `FullScreenLockActivity` (Soft Nudge & Hard Lock)
// =============================================================================

@Composable
fun FullScreenEscalationLockScreen(
    escalationLevel: String,
    aiMessage: String,
    isLiveMicOpen: Boolean,
    subagentQuestion: String? = null,
    onStartFullSprint: () -> Unit = {},
    onStartFallbackBlitz: () -> Unit = {},
    onToggleLiveVoiceBargain: () -> Unit,
    connectionMessage: String = "",
    isVoiceRequested: Boolean = isLiveMicOpen,
    voiceError: Boolean = false,
    actionsEnabled: Boolean = true,
    taskCategory: String = "study_exam",
    voiceTurnStage: VoiceTurnStage = if (isLiveMicOpen) VoiceTurnStage.LISTENING else VoiceTurnStage.IDLE,
    isMicEnabled: Boolean = isVoiceRequested && voiceTurnStage != VoiceTurnStage.PAUSED,
    actionBusy: Boolean = false,
    durationMin: Int = 45,
    hasDeadline: Boolean = false,
    taskStatus: String = "pending",
    onStartTask: (() -> Unit)? = null,
    onDelayCheckIn: ((Int) -> Unit)? = null,
    onSnooze15Min: (() -> Unit)? = null,
    onSnoozeCustomMinutes: ((Int) -> Unit)? = null,
    onMarkCompleted: ((String?) -> Unit)? = null,
    onDismissSoftReminder: (() -> Unit)? = null
) {
    val isHardLock = escalationLevel.equals("fullscreen_lock", ignoreCase = true)
    val isStudyExam = taskCategory.equals("study_exam", ignoreCase = true)
    val isCheckIn = taskStatus.equals("in_progress", ignoreCase = true)
    val requiresStart = !isCheckIn
    val checkInIntervalMin = if (durationMin < 20) durationMin.coerceIn(5, 15) else (durationMin / 2).coerceIn(15, 30)
    var awaitingDeadlineVerify by rememberSaveable(taskStatus, aiMessage) { mutableStateOf(false) }
    var completionNote by rememberSaveable(taskStatus, aiMessage) { mutableStateOf("") }
    var customSnoozeExpanded by rememberSaveable(taskStatus, aiMessage) { mutableStateOf(false) }
    var customSnoozeInput by rememberSaveable(taskStatus, aiMessage) { mutableStateOf("") }
    var customSnoozeError by rememberSaveable(taskStatus, aiMessage) { mutableStateOf<String?>(null) }
    val headerIcon = if (isHardLock) AppIcons.Lock else AppIcons.Alarm
    val headerLabel = when {
        isCheckIn && isHardLock -> "Критично · Проверка выполнения"
        isCheckIn -> "Проверка выполнения"
        escalationLevel.equals("fullscreen_lock", ignoreCase = true) -> "Критично · Экран заблокирован"
        escalationLevel.equals("voice_nag", ignoreCase = true) -> "Настойчивое напоминание"
        else -> "Мягкое напоминание"
    }
    AssistantTheme {
        val accentBorder = if (isHardLock) {
            AssistantPalette.Danger.copy(alpha = 0.50f)
        } else {
            AssistantPalette.AccentBlue.copy(alpha = 0.35f)
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = AssistantPalette.Canvas
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                val metrics = AdaptiveMetrics.fromBox(maxWidth, maxHeight)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = metrics.maxContentWidth)
                        .padding(
                            horizontal = metrics.horizontalPadding,
                            vertical = metrics.verticalPadding
                        ),
                    verticalArrangement = Arrangement.spacedBy(metrics.sectionGap),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isHardLock) AssistantPalette.Danger.copy(alpha = 0.12f) else AssistantPalette.SurfaceElevated,
                        border = BorderStroke(1.dp, accentBorder)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = headerIcon,
                                contentDescription = null,
                                tint = if (isHardLock) AssistantPalette.Danger else AssistantPalette.AccentBlue,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = headerLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isHardLock) AssistantPalette.Danger else AssistantPalette.TextPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) {
                        ObsidianCard(
                            borderColor = if (voiceTurnStage.isModelProcessing || actionBusy) {
                                AssistantPalette.AccentIris.copy(alpha = 0.55f)
                            } else {
                                accentBorder
                            }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                FleetingThinkingBar(
                                    active = voiceTurnStage.isModelProcessing || actionBusy || !actionsEnabled,
                                    flareKey = aiMessage
                                )

                                VoiceStatusOrb(
                                    stage = voiceTurnStage,
                                    microphoneEnabled = isVoiceRequested && isMicEnabled,
                                    size = metrics.overlayOrbSize,
                                    enabled = actionsEnabled && !actionBusy,
                                    onClick = onToggleLiveVoiceBargain
                                )

                                TurnStagePill(
                                    stage = voiceTurnStage,
                                    fallbackLabel = if (isHardLock) "Объясните причину переноса" else "Нажмите на микрофон для диалога"
                                )

                                Text(
                                    text = subagentQuestion ?: aiMessage,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = AssistantPalette.TextPrimary,
                                    textAlign = TextAlign.Center
                                )

                                if (connectionMessage.isNotBlank()) {
                                    Text(
                                        text = connectionMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (voiceError) AssistantPalette.Danger else AssistantPalette.TextSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isCheckIn) {
                            if (awaitingDeadlineVerify) {
                                ObsidianCard(borderColor = AssistantPalette.Success.copy(alpha = 0.55f)) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = if (hasDeadline) {
                                                "Точно выполнено и сдано к дедлайну?"
                                            } else {
                                                "Точно выполнено полностью?"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = AssistantPalette.TextPrimary
                                        )
                                        OutlinedTextField(
                                            value = completionNote,
                                            onValueChange = { completionNote = it.take(160) },
                                            singleLine = true,
                                            placeholder = { Text("Коротко: что сделано / где сдано (необязательно)") },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = {
                                                    awaitingDeadlineVerify = false
                                                    onMarkCompleted?.invoke(completionNote.trim().takeIf { it.isNotEmpty() })
                                                },
                                                enabled = actionsEnabled && !actionBusy && onMarkCompleted != null,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AssistantPalette.Success,
                                                    contentColor = AssistantPalette.OnSuccess
                                                ),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Да, сдано", maxLines = 1)
                                            }
                                            OutlinedButton(
                                                onClick = { awaitingDeadlineVerify = false },
                                                enabled = !actionBusy,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Ещё делаю", maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            } else if (onMarkCompleted != null) {
                                Button(
                                    onClick = {
                                        if (hasDeadline) {
                                            awaitingDeadlineVerify = true
                                        } else {
                                            onMarkCompleted(null)
                                        }
                                    },
                                    enabled = actionsEnabled && !actionBusy,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AssistantPalette.Success,
                                        contentColor = AssistantPalette.OnSuccess
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                                ) {
                                    Text("Сделал", maxLines = 1, softWrap = false)
                                }
                            }

                            if (onDelayCheckIn != null) {
                                OutlinedButton(
                                    onClick = { onDelayCheckIn(checkInIntervalMin) },
                                    enabled = actionsEnabled && !actionBusy,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = "Ещё нет — спросить через $checkInIntervalMin мин",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        } else if (requiresStart && onStartTask != null) {
                            Button(
                                onClick = onStartTask,
                                enabled = actionsEnabled && !actionBusy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AssistantPalette.AccentBlue,
                                    contentColor = AssistantPalette.OnAccent
                                ),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                            ) {
                                Text("Начал", maxLines = 1, softWrap = false)
                            }

                            SnoozeActionsBlock(
                                actionsEnabled = actionsEnabled,
                                actionBusy = actionBusy,
                                onSnooze15Min = onSnooze15Min,
                                onSnoozeCustomMinutes = onSnoozeCustomMinutes,
                                customSnoozeExpanded = customSnoozeExpanded,
                                customSnoozeInput = customSnoozeInput,
                                customSnoozeError = customSnoozeError,
                                onExpandCustomSnooze = {
                                    customSnoozeExpanded = true
                                    customSnoozeError = null
                                },
                                onInputChange = { raw ->
                                    customSnoozeInput = raw.filter(Char::isDigit).take(3)
                                    customSnoozeError = null
                                },
                                onCancelCustomSnooze = {
                                    customSnoozeExpanded = false
                                    customSnoozeError = null
                                },
                                onSubmitCustomSnooze = {
                                    val minutes = LockScreenActionPolicy.parseCustomSnoozeMinutes(customSnoozeInput)
                                    if (minutes != null) {
                                        customSnoozeError = null
                                        customSnoozeExpanded = false
                                        onSnoozeCustomMinutes?.invoke(minutes)
                                    } else {
                                        customSnoozeError = "Введите число от 1 до 240 минут"
                                    }
                                }
                            )
                        } else {
                            if (onMarkCompleted != null) {
                                Button(
                                    onClick = { onMarkCompleted(null) },
                                    enabled = actionsEnabled && !actionBusy,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AssistantPalette.Success,
                                        contentColor = AssistantPalette.OnSuccess
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                                ) {
                                    Text("Выполнено", maxLines = 1, softWrap = false)
                                }
                            }
                            SnoozeActionsBlock(
                                actionsEnabled = actionsEnabled,
                                actionBusy = actionBusy,
                                onSnooze15Min = onSnooze15Min,
                                onSnoozeCustomMinutes = onSnoozeCustomMinutes,
                                customSnoozeExpanded = customSnoozeExpanded,
                                customSnoozeInput = customSnoozeInput,
                                customSnoozeError = customSnoozeError,
                                onExpandCustomSnooze = {
                                    customSnoozeExpanded = true
                                    customSnoozeError = null
                                },
                                onInputChange = { raw ->
                                    customSnoozeInput = raw.filter(Char::isDigit).take(3)
                                    customSnoozeError = null
                                },
                                onCancelCustomSnooze = {
                                    customSnoozeExpanded = false
                                    customSnoozeError = null
                                },
                                onSubmitCustomSnooze = {
                                    val minutes = LockScreenActionPolicy.parseCustomSnoozeMinutes(customSnoozeInput)
                                    if (minutes != null) {
                                        customSnoozeError = null
                                        customSnoozeExpanded = false
                                        onSnoozeCustomMinutes?.invoke(minutes)
                                    } else {
                                        customSnoozeError = "Введите число от 1 до 240 минут"
                                    }
                                }
                            )
                        }

                        OutlinedButton(
                            onClick = onToggleLiveVoiceBargain,
                            enabled = actionsEnabled && !actionBusy,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isHardLock) AssistantPalette.Danger.copy(alpha = 0.65f) else AssistantPalette.BorderStrong
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (isVoiceRequested) AssistantPalette.TextPrimary else AssistantPalette.TextSecondary
                            ),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = when {
                                    isVoiceRequested && isMicEnabled -> "Выключить микрофон"
                                    isVoiceRequested -> "Включить микрофон"
                                    isCheckIn -> "Ещё даже не начал — перенести голосом"
                                    else -> "Перенести голосом"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (!isHardLock && onDismissSoftReminder != null) {
                            TextButton(
                                onClick = onDismissSoftReminder,
                                enabled = !actionBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Скрыть и напомнить позже", color = AssistantPalette.TextMuted, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnoozeActionsBlock(
    actionsEnabled: Boolean,
    actionBusy: Boolean,
    onSnooze15Min: (() -> Unit)?,
    onSnoozeCustomMinutes: ((Int) -> Unit)?,
    customSnoozeExpanded: Boolean,
    customSnoozeInput: String,
    customSnoozeError: String?,
    onExpandCustomSnooze: () -> Unit,
    onInputChange: (String) -> Unit,
    onCancelCustomSnooze: () -> Unit,
    onSubmitCustomSnooze: () -> Unit
) {
    if (onSnooze15Min != null) {
        OutlinedButton(
            onClick = onSnooze15Min,
            enabled = actionsEnabled && !actionBusy,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text("Перенести на 15 минут", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (onSnoozeCustomMinutes != null) {
        if (!customSnoozeExpanded) {
            OutlinedButton(
                onClick = onExpandCustomSnooze,
                enabled = actionsEnabled && !actionBusy,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                border = BorderStroke(1.dp, AssistantPalette.BorderStrong),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Перенести на другое время", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            ObsidianCard(borderColor = AssistantPalette.AccentBlue.copy(alpha = 0.45f)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = customSnoozeInput,
                        onValueChange = onInputChange,
                        singleLine = true,
                        enabled = actionsEnabled && !actionBusy,
                        label = { Text("Через сколько минут") },
                        placeholder = { Text("Например: 5, 30, 60 (до 240)") },
                        isError = customSnoozeError != null,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { onSubmitCustomSnooze() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (customSnoozeError != null) {
                        Text(
                            text = customSnoozeError,
                            style = MaterialTheme.typography.bodySmall,
                            color = AssistantPalette.Danger
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onCancelCustomSnooze,
                            enabled = !actionBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Отмена", maxLines = 1)
                        }
                        Button(
                            onClick = onSubmitCustomSnooze,
                            enabled = actionsEnabled && !actionBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AssistantPalette.AccentBlue,
                                contentColor = AssistantPalette.OnAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Перенести", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

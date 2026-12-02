package ai.lifemanager.escalator.finance

import ai.lifemanager.escalator.net.dto.FinanceSettingsResponse
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FinanceSettingsSheet(
    settings: FinanceSettingsResponse?,
    busy: Boolean,
    onSave: (
        baseCurrency: String,
        monthlyLimit: Double?,
        clearLimit: Boolean,
        nightlyAdviceEnabled: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var baseCurrency by remember(settings) { mutableStateOf(settings?.baseCurrency ?: "JPY") }
    var limitText by remember(settings) {
        mutableStateOf(
            settings?.monthlySpendingLimit?.let { lim ->
                if (kotlin.math.abs(lim - lim.toLong()) < 0.005) lim.toLong().toString() else lim.toString()
            }.orEmpty()
        )
    }
    var nightlyAdvice by remember(settings) { mutableStateOf(settings?.nightlyAdviceEnabled ?: false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
        containerColor = tokens.surface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Настройки кошелька",
                style = MaterialTheme.typography.titleLarge,
                color = tokens.textPrimary
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Основная валюта",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textSecondary
                )
                Text(
                    text = "Траты и доходы в других валютах автоматически пересчитаются по дневному курсу, оригинал сохранится.",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textMuted
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FinanceFormatter.POPULAR_CURRENCIES.forEach { code ->
                        val selected = baseCurrency.equals(code, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = if (selected) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.surfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (selected) tokens.accentPrimary else tokens.borderSubtle
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(tokens.chipCorner))
                                .clickable(enabled = !busy, role = Role.RadioButton) { baseCurrency = code }
                        ) {
                            Text(
                                text = code,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { raw ->
                        val filtered = raw.replace(',', '.').filter { it.isDigit() || it == '.' }
                        if (filtered.count { it == '.' } <= 1 && filtered.length <= 12) {
                            limitText = filtered
                            errorMsg = null
                        }
                    },
                    label = { Text("Лимит расходов на месяц ($baseCurrency)") },
                    placeholder = { Text("Если пусто — показывается чистый баланс") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = tokens.textPrimary,
                        unfocusedTextColor = tokens.textPrimary,
                        focusedBorderColor = tokens.accentPrimary,
                        unfocusedBorderColor = tokens.borderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (limitText.isNotBlank()) {
                    TextButton(
                        onClick = {
                            limitText = ""
                            errorMsg = null
                        },
                        enabled = !busy
                    ) {
                        Text("Убрать лимит (показывать доходы − расходы)")
                    }
                }
            }

            ObsidianCard(borderColor = tokens.borderSubtle) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Ночной совет секретаря в 03:00",
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "Разбор трат за день в 03:00 и один короткий дружеский совет (появится в следующем обновлении).",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    Switch(
                        checked = nightlyAdvice,
                        onCheckedChange = { if (!busy) nightlyAdvice = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = tokens.onAccent,
                            checkedTrackColor = tokens.accentPrimary
                        )
                    )
                }
            }

            errorMsg?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.danger
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Text("Отмена")
                }
                Button(
                    onClick = {
                        val trimmedLimit = limitText.trim()
                        if (trimmedLimit.isEmpty()) {
                            onSave(baseCurrency, null, true, nightlyAdvice)
                        } else {
                            val parsed = trimmedLimit.toDoubleOrNull()
                            if (parsed == null || parsed <= 0.0) {
                                errorMsg = "Лимит должен быть больше 0 или пустым"
                            } else {
                                onSave(baseCurrency, parsed, false, nightlyAdvice)
                            }
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = tokens.onAccent
                    ),
                    modifier = Modifier.weight(1.3f).heightIn(min = 48.dp)
                ) {
                    Text("Сохранить")
                }
            }
        }
    }
}

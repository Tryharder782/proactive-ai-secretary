package ai.lifemanager.escalator.finance

import ai.lifemanager.escalator.net.dto.FinanceTransactionItem
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.LocalAssistantTokens
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FinanceTransactionSheet(
    editing: FinanceTransactionItem?,
    defaultCurrency: String,
    busy: Boolean,
    onSave: (
        kind: String,
        category: String,
        title: String,
        amount: Double,
        currency: String,
        note: String
    ) -> Unit,
    onDelete: ((FinanceTransactionItem) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val tokens = LocalAssistantTokens.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var kind by remember(editing) { mutableStateOf(editing?.kind ?: "debit") }
    var category by remember(editing) {
        mutableStateOf(
            editing?.category ?: if ((editing?.kind ?: "debit") == "credit") "work_freelance" else "food"
        )
    }
    var amountText by remember(editing) {
        mutableStateOf(
            editing?.amount?.let { amt ->
                if (kotlin.math.abs(amt - amt.toLong()) < 0.005) amt.toLong().toString() else amt.toString()
            }.orEmpty()
        )
    }
    var currency by remember(editing, defaultCurrency) {
        mutableStateOf(editing?.currency ?: defaultCurrency.ifBlank { "JPY" })
    }
    var title by remember(editing) { mutableStateOf(editing?.title.orEmpty()) }
    var note by remember(editing) { mutableStateOf(editing?.note.orEmpty()) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val categories = if (kind == "credit") FinanceFormatter.CREDIT_CATEGORIES else FinanceFormatter.DEBIT_CATEGORIES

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (editing == null) "Новая операция" else "Изменить операцию",
                style = MaterialTheme.typography.titleLarge,
                color = tokens.textPrimary
            )

            Surface(
                shape = RoundedCornerShape(tokens.chipCorner),
                color = tokens.surfaceElevated,
                border = BorderStroke(1.dp, tokens.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("debit" to "Расход", "credit" to "Доход").forEach { (code, label) ->
                        val selected = kind == code
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = if (selected) {
                                if (code == "credit") tokens.success.copy(alpha = 0.22f) else tokens.surfaceInteractive
                            } else {
                                androidx.compose.ui.graphics.Color.Transparent
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp)
                                .clip(RoundedCornerShape(tokens.chipCorner))
                                .clickable(enabled = !busy, role = Role.Tab) {
                                    kind = code
                                    val nextCategories = if (code == "credit") {
                                        FinanceFormatter.CREDIT_CATEGORIES
                                    } else {
                                        FinanceFormatter.DEBIT_CATEGORIES
                                    }
                                    if (nextCategories.none { it.code == category }) {
                                        category = nextCategories.first().code
                                    }
                                    validationError = null
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = when {
                                        selected && code == "credit" -> tokens.success
                                        selected -> tokens.accentPrimary
                                        else -> tokens.textSecondary
                                    }
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = amountText,
                onValueChange = { raw ->
                    val filtered = raw.replace(',', '.').filter { it.isDigit() || it == '.' }
                    if (filtered.count { it == '.' } <= 1 && filtered.length <= 12) {
                        amountText = filtered
                        validationError = null
                    }
                },
                label = { Text("Сумма") },
                placeholder = { Text("Например: 480") },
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FinanceFormatter.POPULAR_CURRENCIES.forEach { code ->
                    val selected = currency.equals(code, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(tokens.chipCorner),
                        color = if (selected) tokens.accentPrimary.copy(alpha = 0.18f) else tokens.surfaceElevated,
                        border = BorderStroke(
                            1.dp,
                            if (selected) tokens.accentPrimary.copy(alpha = 0.7f) else tokens.borderSubtle
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(tokens.chipCorner))
                            .clickable(enabled = !busy, role = Role.RadioButton) { currency = code }
                    ) {
                        Text(
                            text = code,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it.take(160)
                    validationError = null
                },
                label = { Text("На что / от кого") },
                placeholder = { Text(if (kind == "credit") "Фриланс, зарплата..." else "Кофе, метро, обед...") },
                singleLine = true,
                enabled = !busy,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary,
                    focusedBorderColor = tokens.accentPrimary,
                    unfocusedBorderColor = tokens.borderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Категория",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textSecondary
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { spec ->
                        val selected = category == spec.code
                        Surface(
                            shape = RoundedCornerShape(tokens.chipCorner),
                            color = if (selected) spec.color.copy(alpha = 0.22f) else tokens.surfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (selected) spec.color.copy(alpha = 0.85f) else tokens.borderSubtle
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(tokens.chipCorner))
                                .clickable(enabled = !busy, role = Role.RadioButton) { category = spec.code }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(spec.color)
                                )
                                Text(
                                    text = spec.labelRu,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) tokens.textPrimary else tokens.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(400) },
                label = { Text("Заметка (необязательно)") },
                singleLine = true,
                enabled = !busy,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = tokens.textPrimary,
                    unfocusedTextColor = tokens.textPrimary,
                    focusedBorderColor = tokens.accentPrimary,
                    unfocusedBorderColor = tokens.borderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            )

            validationError?.let { err ->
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
                    Text("Отмена", maxLines = 1)
                }
                Button(
                    onClick = {
                        val parsedAmount = amountText.trim().toDoubleOrNull()
                        val cleanTitle = title.trim()
                        when {
                            parsedAmount == null || parsedAmount <= 0.0 ->
                                validationError = "Введите сумму больше 0"
                            cleanTitle.isEmpty() ->
                                validationError = "Добавьте короткое описание"
                            else -> {
                                onSave(kind, category, cleanTitle, parsedAmount, currency, note.trim())
                            }
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (kind == "credit") tokens.success else tokens.accentPrimary,
                        contentColor = if (kind == "credit") tokens.onSuccess else tokens.onAccent
                    ),
                    modifier = Modifier.weight(1.4f).heightIn(min = 48.dp)
                ) {
                    Text(if (editing == null) "Сохранить" else "Обновить", maxLines = 1)
                }
            }

            if (editing != null && onDelete != null) {
                if (!confirmDelete) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = AppIcons.Trash,
                            contentDescription = null,
                            tint = tokens.danger,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "  Удалить операцию",
                            color = tokens.danger,
                            maxLines = 1
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { confirmDelete = false },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Оставить")
                        }
                        Button(
                            onClick = { onDelete(editing) },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.danger,
                                contentColor = tokens.onDanger
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Точно удалить")
                        }
                    }
                }
            }
        }
    }
}

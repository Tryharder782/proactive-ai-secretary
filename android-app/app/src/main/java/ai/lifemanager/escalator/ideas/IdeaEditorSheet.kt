package ai.lifemanager.escalator.ideas

import ai.lifemanager.escalator.net.dto.IdeaItem
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AppUiStyle
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Bottom sheet composer/editor for creating, editing, pinning, archiving, and deleting ideas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeaEditorSheet(
    style: AppUiStyle,
    tokens: AssistantThemeTokens,
    editingIdea: IdeaItem?,
    availableTags: List<String>,
    busy: Boolean,
    onSave: (title: String, body: String, tag: String?, pinned: Boolean) -> Unit,
    onToggleArchive: ((IdeaItem) -> Unit)? = null,
    onDelete: ((IdeaItem) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val closeShape = if (style == AppUiStyle.FOCUS) RoundedCornerShape(tokens.controlCorner) else CircleShape
    val chipShape = RoundedCornerShape(tokens.chipCorner)

    var title by remember(editingIdea?.id) { mutableStateOf(editingIdea?.title.orEmpty()) }
    var body by remember(editingIdea?.id) { mutableStateOf(editingIdea?.body.orEmpty()) }
    var tag by remember(editingIdea?.id) { mutableStateOf(editingIdea?.tag.orEmpty()) }
    var pinned by remember(editingIdea?.id) { mutableStateOf(editingIdea?.pinned ?: false) }
    var confirmDelete by remember(editingIdea?.id) { mutableStateOf(false) }

    val quickTags = remember(availableTags) { IdeasOrganizer.mergeQuickTags(availableTags) }
    val normalizedTitle = title.trim().replace(Regex("\\s+"), " ")
    val canSave = normalizedTitle.isNotEmpty() && !busy

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = if (style == AppUiStyle.PAPER) tokens.surfaceElevated else tokens.surfaceInteractive,
        unfocusedContainerColor = if (style == AppUiStyle.PAPER) tokens.canvas else tokens.surfaceElevated,
        focusedTextColor = tokens.textPrimary,
        unfocusedTextColor = tokens.textPrimary,
        focusedBorderColor = tokens.accentPrimary,
        unfocusedBorderColor = tokens.borderSubtle,
        focusedLabelColor = tokens.accentPrimary,
        unfocusedLabelColor = tokens.textMuted,
        cursorColor = tokens.accentPrimary
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surface,
        contentColor = tokens.textPrimary,
        shape = RoundedCornerShape(topStart = tokens.sheetTopCorner, topEnd = tokens.sheetTopCorner),
        scrimColor = Color.Black.copy(alpha = tokens.scrimAlpha)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (editingIdea == null) "Новая идея" else "Идея",
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = closeShape,
                    color = if (style == AppUiStyle.PAPER) tokens.surfaceElevated else tokens.surfaceInteractive,
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    modifier = Modifier
                        .size(44.dp)
                        .clip(closeShape)
                        .semantics { contentDescription = "Закрыть" }
                        .clickable(enabled = !busy, role = Role.Button, onClick = onDismiss)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 200) title = it },
                    label = { Text("Суть идеи") },
                    placeholder = { Text("Например: трекер привычек в боте") },
                    maxLines = 3,
                    enabled = !busy,
                    colors = fieldColors,
                    shape = RoundedCornerShape(tokens.controlCorner),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = body,
                    onValueChange = { if (it.length <= 8000) body = it },
                    label = { Text("Заметки и детали (необязательно)") },
                    placeholder = { Text("Контекст, ссылки, мысли на потом…") },
                    minLines = 3,
                    maxLines = 8,
                    enabled = !busy,
                    colors = fieldColors,
                    shape = RoundedCornerShape(tokens.controlCorner),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tag,
                    onValueChange = { if (it.length <= 64) tag = it },
                    label = { Text("Тег / категория (необязательно)") },
                    placeholder = { Text("Проект, Учёба, Контент…") },
                    singleLine = true,
                    enabled = !busy,
                    colors = fieldColors,
                    shape = RoundedCornerShape(tokens.controlCorner),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    quickTags.forEach { preset ->
                        val selected = tag.trim().equals(preset, ignoreCase = true)
                        Surface(
                            shape = chipShape,
                            color = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (selected) tokens.accentPrimary.copy(alpha = 0.7f) else tokens.borderSubtle
                            ),
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clip(chipShape)
                                .clickable(enabled = !busy, role = Role.Button) {
                                    tag = if (selected) "" else preset
                                }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = preset,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) tokens.accentPrimary else tokens.textSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(tokens.controlCorner),
                    color = if (pinned) tokens.accentPrimary.copy(alpha = 0.12f) else tokens.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (pinned) tokens.accentPrimary.copy(alpha = 0.65f) else tokens.borderSubtle
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(tokens.controlCorner))
                        .clickable(enabled = !busy, role = Role.Button) { pinned = !pinned }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Pin,
                                contentDescription = null,
                                tint = if (pinned) tokens.accentPrimary else tokens.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Закрепить сверху",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (pinned) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (pinned) tokens.accentPrimary else tokens.textPrimary
                            )
                        }
                        Text(
                            text = if (pinned) "Да" else "Нет",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (pinned) tokens.accentPrimary else tokens.textMuted
                        )
                    }
                }
            }

            if (editingIdea != null && (onToggleArchive != null || onDelete != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    onToggleArchive?.let { toggleArchive ->
                        OutlinedButton(
                            onClick = { toggleArchive(editingIdea) },
                            enabled = !busy,
                            shape = RoundedCornerShape(tokens.controlCorner),
                            border = BorderStroke(1.dp, tokens.borderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textSecondary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (editingIdea.archived) "Вернуть" else "В архив",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    onDelete?.let { deleteIdea ->
                        OutlinedButton(
                            onClick = {
                                if (!confirmDelete) {
                                    confirmDelete = true
                                } else {
                                    deleteIdea(editingIdea)
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(tokens.controlCorner),
                            border = BorderStroke(
                                1.dp,
                                if (confirmDelete) tokens.danger else tokens.danger.copy(alpha = 0.4f)
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (confirmDelete) tokens.danger.copy(alpha = 0.14f) else Color.Transparent,
                                contentColor = tokens.danger
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Trash,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (confirmDelete) "Точно удалить?" else "Удалить",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val cleanTag = tag.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() }
                    onSave(normalizedTitle, body.trim(), cleanTag, pinned)
                },
                enabled = canSave,
                shape = RoundedCornerShape(tokens.controlCorner),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = tokens.onAccent,
                    disabledContainerColor = tokens.accentPrimary.copy(alpha = 0.35f),
                    disabledContentColor = tokens.onAccent.copy(alpha = 0.7f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
            ) {
                Text(
                    text = if (editingIdea == null) "Сохранить идею" else "Сохранить изменения",
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

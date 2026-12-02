package ai.lifemanager.escalator.tasks

import ai.lifemanager.escalator.net.dto.EscalationLevel
import ai.lifemanager.escalator.net.dto.TaskUpdateRequest
import ai.lifemanager.escalator.net.dto.TodayTaskItem
import ai.lifemanager.escalator.ui.theme.AppIcons
import ai.lifemanager.escalator.ui.theme.AssistantThemeTokens
import ai.lifemanager.escalator.ui.theme.ObsidianCard
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.OffsetDateTime

private enum class PickerTarget {
    NONE,
    SCHEDULE_DATE,
    SCHEDULE_TIME,
    DEADLINE_DATE,
    DEADLINE_TIME
}

/**
 * Focus-styled details, manual reschedule, and field editor bottom sheet for tasks and routines.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskDetailSheet(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    busy: Boolean,
    onStartTask: (TodayTaskItem) -> Unit,
    onCompleteTask: (TodayTaskItem) -> Unit,
    onUpdateTask: (TodayTaskItem, TaskUpdateRequest) -> Unit,
    onCancelTask: (TodayTaskItem, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val attachmentStore = remember(context) { TaskAttachmentStore.forContext(context) }

    val isRoutine = TaskOverviewOrganizer.isRoutine(task)
    val isCompleted = task.status == "completed"
    val isCancelled = task.status == "cancelled"
    val isEditable = !isCompleted && !isCancelled

    var editMode by remember(task.id) { mutableStateOf(false) }
    var confirmCancelRoutine by remember(task.id) { mutableStateOf(false) }
    var pickerTarget by remember(task.id, editMode) { mutableStateOf(PickerTarget.NONE) }
    var attachments by remember(task.id) { mutableStateOf<List<TaskAttachmentItem>>(emptyList()) }
    var attachmentBusy by remember(task.id) { mutableStateOf(false) }
    var attachmentError by remember(task.id) { mutableStateOf<String?>(null) }
    var previewImageAttachment by remember(task.id) { mutableStateOf<TaskAttachmentItem?>(null) }

    LaunchedEffect(task.id, attachmentStore) {
        attachments = withContext(Dispatchers.IO) { attachmentStore.listForTask(task.id) }
    }

    fun importPickedUris(uris: List<Uri>) {
        if (uris.isEmpty() || attachmentBusy) return
        attachmentBusy = true
        attachmentError = null
        scope.launch {
            try {
                var firstErr: String? = null
                for (uri in uris) {
                    val res = attachmentStore.importFromUri(context, task.id, uri)
                    if (res.isFailure && firstErr == null) {
                        firstErr = res.exceptionOrNull()?.message ?: "Не удалось добавить вложение."
                    }
                }
                attachments = withContext(Dispatchers.IO) { attachmentStore.listForTask(task.id) }
                attachmentError = firstErr
            } finally {
                attachmentBusy = false
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(TaskAttachmentStore.MAX_ATTACHMENTS_PER_TASK)
    ) { uris -> importPickedUris(uris) }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> importPickedUris(uris) }

    val launchMediaPicker = {
        attachmentError = null
        runCatching {
            mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }.onFailure {
            attachmentError = "Не удалось открыть галерею на устройстве."
        }
        Unit
    }

    val launchFilePicker = {
        attachmentError = null
        runCatching {
            filePicker.launch(arrayOf("*/*"))
        }.onFailure {
            attachmentError = "Не удалось открыть выбор файлов."
        }
        Unit
    }

    val openAttachment: (TaskAttachmentItem) -> Unit = { item ->
        attachmentError = null
        val file = attachmentStore.resolveFile(item)
        if (file == null) {
            attachmentError = "Локальный файл вложения не найден."
            scope.launch {
                attachments = withContext(Dispatchers.IO) { attachmentStore.listForTask(task.id) }
            }
        } else if (item.kind == TaskAttachmentKind.IMAGE) {
            previewImageAttachment = item
        } else if (!TaskAttachmentMedia.openExternally(context, file, item.mimeType)) {
            attachmentError = "На устройстве не найдено приложение для открытия «${item.displayName}»."
        }
    }

    val deleteAttachment: (TaskAttachmentItem) -> Unit = { item ->
        if (!attachmentBusy) {
            attachmentError = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    attachmentStore.deleteAttachment(task.id, item.id)
                }
                if (previewImageAttachment?.id == item.id) {
                    previewImageAttachment = null
                }
                attachments = withContext(Dispatchers.IO) { attachmentStore.listForTask(task.id) }
            }
        }
    }

    var draftTitle by remember(task.id, editMode, task.title) { mutableStateOf(task.title) }
    var draftCategory by remember(task.id, editMode, task.category) { mutableStateOf(task.category) }
    var draftScheduledIso by remember(task.id, editMode, task.scheduledAtLocalIso) {
        mutableStateOf(task.scheduledAtLocalIso)
    }
    var draftDeadlineIso by remember(task.id, editMode, task.deadlineLocalIso) {
        mutableStateOf(task.deadlineLocalIso)
    }
    var draftDurationMin by remember(task.id, editMode, task.durationMin) {
        mutableIntStateOf(task.durationMin.coerceIn(5, 240))
    }
    var draftEscalation by remember(task.id, editMode, task.escalationLevel) {
        mutableStateOf(task.escalationLevel)
    }
    var draftNotes by remember(task.id, editMode, task.notes) { mutableStateOf(task.notes.orEmpty()) }
    var draftFallback by remember(task.id, editMode, task.fallbackAction) {
        mutableStateOf(task.fallbackAction.orEmpty())
    }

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
            DetailSheetHeader(
                tokens = tokens,
                task = task,
                isRoutine = isRoutine,
                editMode = editMode,
                onDismiss = onDismiss
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!editMode) {
                    TaskDetailsOverviewContent(
                        tokens = tokens,
                        task = task,
                        isRoutine = isRoutine,
                        isEditable = isEditable,
                        busy = busy,
                        attachments = attachments,
                        attachmentStore = attachmentStore,
                        attachmentBusy = attachmentBusy,
                        attachmentError = attachmentError,
                        onPickMedia = launchMediaPicker,
                        onPickFiles = launchFilePicker,
                        onOpenAttachment = openAttachment,
                        onDeleteAttachment = deleteAttachment,
                        onOpenEdit = {
                            confirmCancelRoutine = false
                            editMode = true
                        },
                        onQuickReschedule = { targetIso ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUpdateTask(task, TaskUpdateRequest(scheduledAtIso = targetIso))
                        }
                    )
                } else {
                    TaskDetailsEditContent(
                        tokens = tokens,
                        task = task,
                        isRoutine = isRoutine,
                        busy = busy,
                        title = draftTitle,
                        onTitleChange = { if (it.length <= 255) draftTitle = it },
                        category = draftCategory,
                        onCategoryChange = { draftCategory = it },
                        scheduledIso = draftScheduledIso,
                        onScheduledChange = { draftScheduledIso = it },
                        deadlineIso = draftDeadlineIso,
                        onDeadlineChange = { draftDeadlineIso = it },
                        durationMin = draftDurationMin,
                        onDurationChange = { draftDurationMin = it.coerceIn(5, 240) },
                        escalationLevel = draftEscalation,
                        onEscalationChange = { draftEscalation = it },
                        notes = draftNotes,
                        onNotesChange = { if (it.length <= 4000) draftNotes = it },
                        fallbackAction = draftFallback,
                        onFallbackChange = { if (it.length <= 300) draftFallback = it },
                        attachments = attachments,
                        attachmentStore = attachmentStore,
                        attachmentBusy = attachmentBusy,
                        attachmentError = attachmentError,
                        onPickMedia = launchMediaPicker,
                        onPickFiles = launchFilePicker,
                        onOpenAttachment = openAttachment,
                        onDeleteAttachment = deleteAttachment,
                        onOpenPicker = { pickerTarget = it }
                    )
                }
            }

            if (!editMode) {
                if (isEditable) {
                    if (confirmCancelRoutine && isRoutine) {
                        ObsidianCard(
                            borderColor = tokens.danger.copy(alpha = 0.55f),
                            containerColor = tokens.surfaceElevated
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Отменить только этот раз или всю регулярную серию?",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textPrimary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            confirmCancelRoutine = false
                                            onCancelTask(task, false)
                                            onDismiss()
                                        },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(tokens.controlCorner),
                                        border = BorderStroke(1.dp, tokens.borderStrong),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textPrimary),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) {
                                        Text("Только раз", maxLines = 1, softWrap = false)
                                    }
                                    Button(
                                        onClick = {
                                            confirmCancelRoutine = false
                                            onCancelTask(task, true)
                                            onDismiss()
                                        },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(tokens.controlCorner),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = tokens.danger,
                                            contentColor = tokens.onDanger
                                        ),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    ) {
                                        Text("Всю серию", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (task.status == "pending" || task.status == "snoozed" || task.status == "delegated") {
                                Button(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onStartTask(task)
                                    },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(tokens.controlCorner),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.accentPrimary,
                                        contentColor = tokens.onAccent
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                ) {
                                    Text("Начать", maxLines = 1, softWrap = false)
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCompleteTask(task)
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(tokens.controlCorner),
                                border = BorderStroke(1.dp, tokens.success.copy(alpha = 0.6f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.success),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("Готово", maxLines = 1, softWrap = false)
                            }

                            OutlinedButton(
                                onClick = {
                                    confirmCancelRoutine = false
                                    editMode = true
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(tokens.controlCorner),
                                border = BorderStroke(1.dp, tokens.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textPrimary),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("Изменить", maxLines = 1, softWrap = false)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (isRoutine) {
                                    confirmCancelRoutine = true
                                } else {
                                    onCancelTask(task, false)
                                    onDismiss()
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(tokens.controlCorner),
                            border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.danger),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text(if (isRoutine) "Отменить занятие / серию" else "Отменить задачу")
                        }
                    }
                }
            } else {
                val cleanTitle = draftTitle.trim().replace(Regex("\\s+"), " ")
                val patch = remember(
                    task,
                    cleanTitle,
                    draftCategory,
                    draftScheduledIso,
                    draftDeadlineIso,
                    draftDurationMin,
                    draftEscalation,
                    draftNotes,
                    draftFallback
                ) {
                    TaskDetailEditor.buildUpdateRequest(
                        original = task,
                        title = cleanTitle,
                        category = draftCategory,
                        scheduledAtIso = draftScheduledIso,
                        deadlineIso = draftDeadlineIso,
                        durationMin = draftDurationMin,
                        escalationLevel = draftEscalation,
                        notes = draftNotes,
                        fallbackAction = draftFallback
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { editMode = false },
                        enabled = !busy,
                        shape = RoundedCornerShape(tokens.controlCorner),
                        border = BorderStroke(1.dp, tokens.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textSecondary),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("Назад")
                    }
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (patch != null) {
                                onUpdateTask(task, patch)
                            }
                            editMode = false
                        },
                        enabled = cleanTitle.isNotEmpty() && !busy,
                        shape = RoundedCornerShape(tokens.controlCorner),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accentPrimary,
                            contentColor = tokens.onAccent
                        ),
                        modifier = Modifier.weight(1.4f).heightIn(min = 48.dp)
                    ) {
                        Text(if (patch == null) "Готово" else "Сохранить")
                    }
                }
            }
        }
    }

    when (pickerTarget) {
        PickerTarget.NONE -> Unit

        PickerTarget.SCHEDULE_DATE -> {
            val baseDt = TaskDetailEditor.parseOffsetDateTime(draftScheduledIso) ?: OffsetDateTime.now()
            FocusDatePickerDialog(
                tokens = tokens,
                initialDate = baseDt.toLocalDate(),
                onConfirm = { pickedDate ->
                    draftScheduledIso = TaskDetailEditor.combineLocalDateAndTime(
                        date = pickedDate,
                        hour = baseDt.hour,
                        minute = baseDt.minute,
                        referenceIso = draftScheduledIso
                    )
                    pickerTarget = PickerTarget.NONE
                },
                onDismiss = { pickerTarget = PickerTarget.NONE }
            )
        }

        PickerTarget.SCHEDULE_TIME -> {
            val baseDt = TaskDetailEditor.parseOffsetDateTime(draftScheduledIso) ?: OffsetDateTime.now()
            FocusTimePickerDialog(
                tokens = tokens,
                initialHour = baseDt.hour,
                initialMinute = baseDt.minute,
                onConfirm = { hour, minute ->
                    draftScheduledIso = TaskDetailEditor.combineLocalDateAndTime(
                        date = baseDt.toLocalDate(),
                        hour = hour,
                        minute = minute,
                        referenceIso = draftScheduledIso
                    )
                    pickerTarget = PickerTarget.NONE
                },
                onDismiss = { pickerTarget = PickerTarget.NONE }
            )
        }

        PickerTarget.DEADLINE_DATE -> {
            val baseDt = TaskDetailEditor.parseOffsetDateTime(draftDeadlineIso)
                ?: TaskDetailEditor.parseOffsetDateTime(draftScheduledIso)
                ?: OffsetDateTime.now()
            FocusDatePickerDialog(
                tokens = tokens,
                initialDate = baseDt.toLocalDate(),
                onConfirm = { pickedDate ->
                    val existing = TaskDetailEditor.parseOffsetDateTime(draftDeadlineIso)
                    val hour = existing?.hour ?: 23
                    val minute = existing?.minute ?: 59
                    draftDeadlineIso = TaskDetailEditor.combineLocalDateAndTime(
                        date = pickedDate,
                        hour = hour,
                        minute = minute,
                        referenceIso = draftDeadlineIso ?: draftScheduledIso
                    )
                    pickerTarget = PickerTarget.NONE
                },
                onDismiss = { pickerTarget = PickerTarget.NONE }
            )
        }

        PickerTarget.DEADLINE_TIME -> {
            val baseDt = TaskDetailEditor.parseOffsetDateTime(draftDeadlineIso)
                ?: TaskDetailEditor.parseOffsetDateTime(draftScheduledIso)
                ?: OffsetDateTime.now()
            val h = if (draftDeadlineIso != null) baseDt.hour else 23
            val m = if (draftDeadlineIso != null) baseDt.minute else 59
            FocusTimePickerDialog(
                tokens = tokens,
                initialHour = h,
                initialMinute = m,
                onConfirm = { hour, minute ->
                    draftDeadlineIso = TaskDetailEditor.combineLocalDateAndTime(
                        date = baseDt.toLocalDate(),
                        hour = hour,
                        minute = minute,
                        referenceIso = draftDeadlineIso ?: draftScheduledIso
                    )
                    pickerTarget = PickerTarget.NONE
                },
                onDismiss = { pickerTarget = PickerTarget.NONE }
            )
        }
    }

    previewImageAttachment?.let { targetItem ->
        AttachmentImageViewerDialog(
            tokens = tokens,
            item = targetItem,
            attachmentStore = attachmentStore,
            canDelete = isEditable,
            onOpenExternal = {
                val file = attachmentStore.resolveFile(targetItem)
                if (file == null || !TaskAttachmentMedia.openExternally(context, file, targetItem.mimeType)) {
                    attachmentError = "Не удалось открыть изображение во внешнем приложении."
                }
            },
            onDelete = { deleteAttachment(targetItem) },
            onDismiss = { previewImageAttachment = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailSheetHeader(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    isRoutine: Boolean,
    editMode: Boolean,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DetailBadgeChip(
                    label = if (isRoutine) "Рутина" else TaskDetailEditor.categoryLabel(task.category),
                    color = if (isRoutine) tokens.accentSecondary else tokens.accentPrimary
                )
                DetailBadgeChip(
                    label = TaskDetailEditor.statusLabel(task.status),
                    color = when (task.status) {
                        "completed" -> tokens.success
                        "failed_abandoned" -> tokens.warning
                        "in_progress" -> tokens.accentPrimary
                        "snoozed" -> tokens.warning
                        else -> tokens.textSecondary
                    }
                )
                TaskDetailEditor.recurrenceLabel(task.recurrenceRule)?.let { recLabel ->
                    DetailBadgeChip(label = recLabel, color = tokens.accentSecondary)
                }
            }
            Text(
                text = if (editMode) "Редактирование" else task.title,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.textPrimary
            )
        }

        Surface(
            shape = RoundedCornerShape(tokens.controlCorner),
            color = tokens.surfaceInteractive,
            border = BorderStroke(1.dp, tokens.borderSubtle),
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(tokens.controlCorner))
                .semantics { contentDescription = "Закрыть" }
                .clickable(role = Role.Button, onClick = onDismiss)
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
}

@Composable
private fun TaskDetailsOverviewContent(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    isRoutine: Boolean,
    isEditable: Boolean,
    busy: Boolean,
    attachments: List<TaskAttachmentItem>,
    attachmentStore: TaskAttachmentStore,
    attachmentBusy: Boolean,
    attachmentError: String?,
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenAttachment: (TaskAttachmentItem) -> Unit,
    onDeleteAttachment: (TaskAttachmentItem) -> Unit,
    onOpenEdit: () -> Unit,
    onQuickReschedule: (String) -> Unit
) {
    ObsidianCard(
        borderColor = tokens.borderSubtle,
        containerColor = tokens.surfaceElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val dateLabel = TaskDetailEditor.formatShortDate(task.scheduledAtLocalIso)
            val rangeLabel = TaskDetailEditor.formatTimeRange(task.scheduledAtLocalIso, task.durationMin)
            val durationLabel = TaskOverviewOrganizer.formatDuration(task.durationMin)
            DetailMetaRow(
                tokens = tokens,
                label = "Время",
                value = "$dateLabel · $rangeLabel ($durationLabel)",
                monospaceValue = true
            )

            if (task.status == "in_progress" && !task.checkInAtLocalIso.isNullOrBlank()) {
                DetailMetaRow(
                    tokens = tokens,
                    label = "Проверка",
                    value = "в ${TaskDetailEditor.formatTimeOnly(task.checkInAtLocalIso)}",
                    valueColor = tokens.accentPrimary,
                    monospaceValue = true
                )
            }

            task.deadlineLocalIso?.takeIf { it.isNotBlank() }?.let { dl ->
                DetailMetaRow(
                    tokens = tokens,
                    label = "Дедлайн",
                    value = TaskDetailEditor.formatFullDateTime(dl),
                    valueColor = tokens.warning,
                    monospaceValue = true
                )
            }

            task.location?.takeIf { it.isNotBlank() }?.let { loc ->
                DetailMetaRow(tokens = tokens, label = "Место", value = loc)
            }

            DetailMetaRow(
                tokens = tokens,
                label = "Сигнал",
                value = TaskDetailEditor.escalationLabel(task.escalationLevel),
                valueColor = if (task.escalationLevel == EscalationLevel.FULLSCREEN_LOCK) {
                    tokens.danger
                } else {
                    tokens.textPrimary
                }
            )

            // Creation timestamp is relevant for one-off tasks, omitted for recurring routines.
            if (!isRoutine) {
                task.createdAtLocalIso?.takeIf { it.isNotBlank() }?.let { createdIso ->
                    DetailMetaRow(
                        tokens = tokens,
                        label = "Создано",
                        value = TaskDetailEditor.formatFullDateTime(createdIso),
                        monospaceValue = true
                    )
                }
            }

            if (task.status == "completed") {
                task.completedAtLocalIso?.takeIf { it.isNotBlank() }?.let { doneIso ->
                    val actualSuffix = task.actualDurationMin?.let { " · факт $it мин" }.orEmpty()
                    DetailMetaRow(
                        tokens = tokens,
                        label = "Выполнено",
                        value = "${TaskDetailEditor.formatFullDateTime(doneIso)}$actualSuffix",
                        valueColor = tokens.success,
                        monospaceValue = true
                    )
                }
                task.completionNote?.takeIf { it.isNotBlank() }?.let { note ->
                    DetailMetaRow(tokens = tokens, label = "Итог", value = note)
                }
            }
        }
    }

    task.agentNotes?.takeIf { it.isNotBlank() }?.let { agentNote ->
        ObsidianCard(
            borderColor = tokens.accentPrimary.copy(alpha = 0.42f),
            containerColor = tokens.accentPrimary.copy(alpha = 0.08f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Sparkle,
                        contentDescription = null,
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Заметка ассистента",
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.accentPrimary
                    )
                }
                Text(
                    text = agentNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary
                )
            }
        }
    }

    task.fallbackAction?.takeIf { it.isNotBlank() }?.let { fallback ->
        ObsidianCard(borderColor = tokens.warning.copy(alpha = 0.35f)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "План-минимум при переносе",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.warning
                )
                Text(
                    text = fallback,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary
                )
            }
        }
    }

    val userNote = task.notes?.takeIf { it.isNotBlank() }
    if (userNote != null || attachments.isNotEmpty() || isEditable) {
        ObsidianCard(borderColor = tokens.borderSubtle) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isEditable) {
                                Modifier.clickable(enabled = !busy, role = Role.Button, onClick = onOpenEdit)
                            } else {
                                Modifier
                            }
                        ),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Мои примечания",
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.textSecondary
                        )
                        if (isEditable) {
                            Text(
                                text = if (userNote == null) "Добавить" else "Изм.",
                                style = MaterialTheme.typography.labelMedium,
                                color = tokens.accentPrimary
                            )
                        }
                    }
                    Text(
                        text = userNote ?: "Нажмите, чтобы добавить свои заметки по этой задаче…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (userNote != null) tokens.textPrimary else tokens.textMuted
                    )
                }

                if (attachments.isNotEmpty() || isEditable) {
                    TaskAttachmentsSection(
                        tokens = tokens,
                        attachments = attachments,
                        attachmentStore = attachmentStore,
                        canEdit = isEditable,
                        busy = busy || attachmentBusy,
                        errorMessage = attachmentError,
                        onPickMedia = onPickMedia,
                        onPickFiles = onPickFiles,
                        onOpenAttachment = onOpenAttachment,
                        onDeleteAttachment = onDeleteAttachment
                    )
                }
            }
        }
    }

    if (task.snoozeCount > 0 || task.excuseHistory.isNotEmpty()) {
        ObsidianCard(borderColor = tokens.borderSubtle) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Переносы (${task.snoozeCount})",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textSecondary
                )
                task.excuseHistory.takeLast(3).forEach { entry ->
                    val reason = entry.excuse.ifBlank { "Перенос" }
                    val movedTo = TaskDetailEditor.formatFullDateTime(entry.newScheduledAt)
                    Text(
                        text = if (movedTo.isNotEmpty()) "• $reason -> $movedTo" else "• $reason",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textMuted
                    )
                }
            }
        }
    }

    if (isEditable) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Быстрый перенос",
                style = MaterialTheme.typography.labelLarge,
                color = tokens.textSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuickChipButton(
                    tokens = tokens,
                    label = "+15м",
                    selected = false,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onQuickReschedule(TaskDetailEditor.shiftIsoByMinutes(task.scheduledAtLocalIso, 15))
                    }
                )
                QuickChipButton(
                    tokens = tokens,
                    label = "+1ч",
                    selected = false,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onQuickReschedule(TaskDetailEditor.shiftIsoByMinutes(task.scheduledAtLocalIso, 60))
                    }
                )
                QuickChipButton(
                    tokens = tokens,
                    label = "Завтра",
                    selected = false,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onQuickReschedule(TaskDetailEditor.shiftIsoToTomorrowSameTime(task.scheduledAtLocalIso))
                    }
                )
                QuickChipButton(
                    tokens = tokens,
                    label = "Дата…",
                    selected = true,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenEdit
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskDetailsEditContent(
    tokens: AssistantThemeTokens,
    task: TodayTaskItem,
    isRoutine: Boolean,
    busy: Boolean,
    title: String,
    onTitleChange: (String) -> Unit,
    category: String,
    onCategoryChange: (String) -> Unit,
    scheduledIso: String,
    onScheduledChange: (String) -> Unit,
    deadlineIso: String?,
    onDeadlineChange: (String?) -> Unit,
    durationMin: Int,
    onDurationChange: (Int) -> Unit,
    escalationLevel: EscalationLevel,
    onEscalationChange: (EscalationLevel) -> Unit,
    notes: String,
    onNotesChange: (String) -> Unit,
    fallbackAction: String,
    onFallbackChange: (String) -> Unit,
    attachments: List<TaskAttachmentItem>,
    attachmentStore: TaskAttachmentStore,
    attachmentBusy: Boolean,
    attachmentError: String?,
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenAttachment: (TaskAttachmentItem) -> Unit,
    onDeleteAttachment: (TaskAttachmentItem) -> Unit,
    onOpenPicker: (PickerTarget) -> Unit
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = tokens.surfaceInteractive,
        unfocusedContainerColor = tokens.surfaceElevated,
        focusedTextColor = tokens.textPrimary,
        unfocusedTextColor = tokens.textPrimary,
        focusedBorderColor = tokens.accentPrimary,
        unfocusedBorderColor = tokens.borderSubtle,
        focusedLabelColor = tokens.accentPrimary,
        unfocusedLabelColor = tokens.textMuted,
        cursorColor = tokens.accentPrimary
    )

    OutlinedTextField(
        value = title,
        onValueChange = onTitleChange,
        label = { Text("Название") },
        maxLines = 2,
        enabled = !busy,
        colors = fieldColors,
        shape = RoundedCornerShape(tokens.controlCorner),
        modifier = Modifier.fillMaxWidth()
    )

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Когда напомнить",
            style = MaterialTheme.typography.labelLarge,
            color = tokens.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PickerButtonCard(
                tokens = tokens,
                label = "Дата",
                value = TaskDetailEditor.formatShortDate(scheduledIso),
                enabled = !busy,
                modifier = Modifier.weight(1.2f),
                onClick = { onOpenPicker(PickerTarget.SCHEDULE_DATE) }
            )
            PickerButtonCard(
                tokens = tokens,
                label = "Время",
                value = TaskDetailEditor.formatTimeOnly(scheduledIso),
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onOpenPicker(PickerTarget.SCHEDULE_TIME) }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickChipButton(
                tokens = tokens,
                label = "Сегодня",
                selected = false,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = {
                    val base = TaskDetailEditor.parseOffsetDateTime(scheduledIso) ?: OffsetDateTime.now()
                    val today = OffsetDateTime.now().withOffsetSameInstant(base.offset).toLocalDate()
                    onScheduledChange(
                        TaskDetailEditor.combineLocalDateAndTime(today, base.hour, base.minute, scheduledIso)
                    )
                }
            )
            QuickChipButton(
                tokens = tokens,
                label = "Завтра",
                selected = false,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onScheduledChange(TaskDetailEditor.shiftIsoToTomorrowSameTime(scheduledIso)) }
            )
            QuickChipButton(
                tokens = tokens,
                label = "+1ч",
                selected = false,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onScheduledChange(TaskDetailEditor.shiftIsoByMinutes(scheduledIso, 60)) }
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Длительность",
                style = MaterialTheme.typography.labelLarge,
                color = tokens.textSecondary
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StepperButton(
                    tokens = tokens,
                    label = "-5м",
                    enabled = !busy && durationMin > 5,
                    onClick = { onDurationChange(durationMin - 5) }
                )
                Text(
                    text = TaskOverviewOrganizer.formatDuration(durationMin),
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tokens.accentPrimary
                )
                StepperButton(
                    tokens = tokens,
                    label = "+5м",
                    enabled = !busy && durationMin < 240,
                    onClick = { onDurationChange(durationMin + 5) }
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(15, 30, 45, 60, 90, 120).forEach { preset ->
                QuickChipButton(
                    tokens = tokens,
                    label = TaskOverviewOrganizer.formatDuration(preset),
                    selected = durationMin == preset,
                    enabled = !busy,
                    onClick = { onDurationChange(preset) }
                )
            }
        }
    }

    if (!isRoutine) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Дедлайн",
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.textSecondary
                )
                if (deadlineIso != null) {
                    Text(
                        text = "Убрать",
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.danger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !busy, role = Role.Button) { onDeadlineChange(null) }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PickerButtonCard(
                    tokens = tokens,
                    label = "Дата",
                    value = if (deadlineIso != null) TaskDetailEditor.formatShortDate(deadlineIso) else "Не задан",
                    enabled = !busy,
                    modifier = Modifier.weight(1.2f),
                    onClick = { onOpenPicker(PickerTarget.DEADLINE_DATE) }
                )
                PickerButtonCard(
                    tokens = tokens,
                    label = "Время",
                    value = if (deadlineIso != null) TaskDetailEditor.formatTimeOnly(deadlineIso) else "23:59",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenPicker(PickerTarget.DEADLINE_TIME) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Категория",
            style = MaterialTheme.typography.labelLarge,
            color = tokens.textSecondary
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("study_exam", "study_routine", "project", "life").forEach { key ->
                QuickChipButton(
                    tokens = tokens,
                    label = TaskDetailEditor.categoryLabel(key),
                    selected = category == key,
                    enabled = !busy,
                    onClick = { onCategoryChange(key) }
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Настойчивость напоминания",
            style = MaterialTheme.typography.labelLarge,
            color = tokens.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                EscalationLevel.SOFT_PUSH,
                EscalationLevel.VOICE_NAG,
                EscalationLevel.FULLSCREEN_LOCK
            ).forEach { level ->
                QuickChipButton(
                    tokens = tokens,
                    label = TaskDetailEditor.escalationLabel(level),
                    selected = escalationLevel == level,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = { onEscalationChange(level) }
                )
            }
        }
    }

    OutlinedTextField(
        value = notes,
        onValueChange = onNotesChange,
        label = { Text("Мои примечания") },
        placeholder = { Text("Заметки, детали, чек-лист для себя…") },
        minLines = 3,
        maxLines = 6,
        enabled = !busy,
        colors = fieldColors,
        shape = RoundedCornerShape(tokens.controlCorner),
        modifier = Modifier.fillMaxWidth()
    )

    ObsidianCard(borderColor = tokens.borderSubtle) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Вложения к заметке",
                style = MaterialTheme.typography.labelLarge,
                color = tokens.textSecondary
            )
            TaskAttachmentsSection(
                tokens = tokens,
                attachments = attachments,
                attachmentStore = attachmentStore,
                canEdit = true,
                busy = busy || attachmentBusy,
                errorMessage = attachmentError,
                onPickMedia = onPickMedia,
                onPickFiles = onPickFiles,
                onOpenAttachment = onOpenAttachment,
                onDeleteAttachment = onDeleteAttachment
            )
        }
    }

    if (!isRoutine || !task.fallbackAction.isNullOrBlank()) {
        OutlinedTextField(
            value = fallbackAction,
            onValueChange = onFallbackChange,
            label = { Text("План-минимум (необязательно)") },
            placeholder = { Text("Например: 15 минут только главные билеты") },
            maxLines = 2,
            enabled = !busy,
            colors = fieldColors,
            shape = RoundedCornerShape(tokens.controlCorner),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun DetailBadgeChip(
    label: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.36f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun DetailMetaRow(
    tokens: AssistantThemeTokens,
    label: String,
    value: String,
    valueColor: Color = tokens.textPrimary,
    monospaceValue: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = tokens.textMuted,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            style = if (monospaceValue) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = valueColor,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun QuickChipButton(
    tokens: AssistantThemeTokens,
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) tokens.accentPrimary.copy(alpha = 0.16f) else tokens.surfaceElevated
    val border = if (selected) tokens.accentPrimary.copy(alpha = 0.72f) else tokens.borderSubtle
    val fg = if (selected) tokens.accentPrimary else tokens.textSecondary
    val shape = RoundedCornerShape(tokens.controlCorner)
    Surface(
        shape = shape,
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StepperButton(
    tokens: AssistantThemeTokens,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        shape = shape,
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                color = if (enabled) tokens.textPrimary else tokens.textMuted
            )
        }
    }
}

@Composable
private fun PickerButtonCard(
    tokens: AssistantThemeTokens,
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(tokens.controlCorner)
    Surface(
        shape = shape,
        color = tokens.surfaceElevated,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = tokens.textMuted
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusDatePickerDialog(
    tokens: AssistantThemeTokens,
    initialDate: LocalDate,
    onConfirm: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = TaskDetailEditor.localDateToUtcMillis(initialDate)
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = DatePickerDefaults.colors(containerColor = tokens.surfaceElevated),
        confirmButton = {
            TextButton(onClick = {
                val millis = state.selectedDateMillis
                val picked = if (millis != null) TaskDetailEditor.utcDateMillisToLocalDate(millis) else initialDate
                onConfirm(picked)
            }) {
                Text("Выбрать", color = tokens.accentPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = tokens.textSecondary)
            }
        }
    ) {
        DatePicker(
            state = state,
            colors = DatePickerDefaults.colors(
                containerColor = tokens.surfaceElevated,
                titleContentColor = tokens.textPrimary,
                headlineContentColor = tokens.textPrimary,
                weekdayContentColor = tokens.textMuted,
                subheadContentColor = tokens.textSecondary,
                dayContentColor = tokens.textPrimary,
                selectedDayContainerColor = tokens.accentPrimary,
                selectedDayContentColor = tokens.onAccent,
                todayDateBorderColor = tokens.accentPrimary,
                todayContentColor = tokens.accentPrimary
            )
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FocusTimePickerDialog(
    tokens: AssistantThemeTokens,
    initialHour: Int,
    initialMinute: Int,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surfaceElevated,
        titleContentColor = tokens.textPrimary,
        title = { Text("Выберите время", style = MaterialTheme.typography.titleMedium) },
        text = {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                TimePicker(
                    state = state,
                    colors = TimePickerDefaults.colors(
                        clockDialColor = tokens.surface,
                        selectorColor = tokens.accentPrimary,
                        containerColor = tokens.surfaceElevated,
                        clockDialSelectedContentColor = tokens.onAccent,
                        clockDialUnselectedContentColor = tokens.textPrimary,
                        timeSelectorSelectedContainerColor = tokens.accentPrimary.copy(alpha = 0.22f),
                        timeSelectorUnselectedContainerColor = tokens.surface,
                        timeSelectorSelectedContentColor = tokens.accentPrimary,
                        timeSelectorUnselectedContentColor = tokens.textPrimary
                    )
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) {
                Text("Применить", color = tokens.accentPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
private fun TaskAttachmentsSection(
    tokens: AssistantThemeTokens,
    attachments: List<TaskAttachmentItem>,
    attachmentStore: TaskAttachmentStore,
    canEdit: Boolean,
    busy: Boolean,
    errorMessage: String?,
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenAttachment: (TaskAttachmentItem) -> Unit,
    onDeleteAttachment: (TaskAttachmentItem) -> Unit
) {
    val visualItems = remember(attachments) { attachments.filter { it.isVisualMedia } }
    val otherItems = remember(attachments) { attachments.filterNot { it.isVisualMedia } }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (visualItems.isNotEmpty()) {
            if (visualItems.size == 1) {
                MediaAttachmentThumbnailCard(
                    tokens = tokens,
                    item = visualItems.first(),
                    attachmentStore = attachmentStore,
                    canDelete = canEdit && !busy,
                    fullWidth = true,
                    onClick = { onOpenAttachment(visualItems.first()) },
                    onDelete = { onDeleteAttachment(visualItems.first()) }
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    visualItems.forEach { item ->
                        MediaAttachmentThumbnailCard(
                            tokens = tokens,
                            item = item,
                            attachmentStore = attachmentStore,
                            canDelete = canEdit && !busy,
                            fullWidth = false,
                            onClick = { onOpenAttachment(item) },
                            onDelete = { onDeleteAttachment(item) }
                        )
                    }
                }
            }
        }

        otherItems.forEach { item ->
            DocumentAttachmentRow(
                tokens = tokens,
                item = item,
                canDelete = canEdit && !busy,
                onClick = { onOpenAttachment(item) },
                onDelete = { onDeleteAttachment(item) }
            )
        }

        if (canEdit) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AttachmentActionButton(
                    tokens = tokens,
                    icon = AppIcons.ImageAttach,
                    label = "Медиа",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = onPickMedia
                )
                AttachmentActionButton(
                    tokens = tokens,
                    icon = AppIcons.Paperclip,
                    label = "Файл",
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = onPickFiles
                )
            }
        }

        if (busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = tokens.accentPrimary
                )
                Text(
                    text = "Сохраняем вложение…",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )
            }
        } else if (attachments.isNotEmpty()) {
            Text(
                text = "Вложения (${attachments.size}) хранятся локально на устройстве",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textMuted
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.danger
            )
        }
    }
}

@Composable
private fun MediaAttachmentThumbnailCard(
    tokens: AssistantThemeTokens,
    item: TaskAttachmentItem,
    attachmentStore: TaskAttachmentStore,
    canDelete: Boolean,
    fullWidth: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val preview by produceState<TaskAttachmentMedia.MediaPreview?>(initialValue = null, item.id, item.relativePath) {
        val file = withContext(Dispatchers.IO) { attachmentStore.resolveFile(item) }
        value = if (file != null) {
            TaskAttachmentMedia.loadPreview(file, item.kind, maxDimensionPx = if (fullWidth) 900 else 480)
        } else {
            null
        }
    }

    val shape = RoundedCornerShape(tokens.controlCorner)
    val cardModifier = if (fullWidth) {
        Modifier
            .fillMaxWidth()
            .height(172.dp)
    } else {
        Modifier
            .width(148.dp)
            .height(114.dp)
    }

    Surface(
        shape = shape,
        color = tokens.surfaceInteractive,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = cardModifier
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = preview?.bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.kind == TaskAttachmentKind.VIDEO) AppIcons.Play else AppIcons.ImageAttach,
                        contentDescription = null,
                        tint = tokens.textMuted,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                        )
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.kind == TaskAttachmentKind.VIDEO) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.Black.copy(alpha = 0.58f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Play,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(10.dp)
                                )
                                Text(
                                    text = preview?.durationLabel ?: "Видео",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            if (canDelete) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = "Удалить вложение ${item.displayName}" }
                        .clickable(role = Role.Button, onClick = onDelete)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentAttachmentRow(
    tokens: AssistantThemeTokens,
    item: TaskAttachmentItem,
    canDelete: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val icon = when (item.kind) {
        TaskAttachmentKind.AUDIO -> AppIcons.Volume
        TaskAttachmentKind.DOCUMENT -> AppIcons.FileDoc
        else -> AppIcons.Paperclip
    }
    val meta = "${TaskAttachmentStore.extensionLabel(item.displayName, item.mimeType)} · ${TaskAttachmentStore.formatFileSizeRu(item.sizeBytes)}"

    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.surfaceInteractive,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(tokens.controlCorner))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.accentPrimary,
                modifier = Modifier.size(18.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = tokens.textMuted
                )
            }
            if (canDelete) {
                Surface(
                    shape = CircleShape,
                    color = tokens.surface,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = "Удалить вложение ${item.displayName}" }
                        .clickable(role = Role.Button, onClick = onDelete)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentActionButton(
    tokens: AssistantThemeTokens,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(tokens.controlCorner),
        color = tokens.surfaceInteractive,
        border = BorderStroke(1.dp, tokens.borderSubtle),
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(tokens.controlCorner))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) tokens.accentPrimary else tokens.textMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) tokens.textPrimary else tokens.textMuted,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun AttachmentImageViewerDialog(
    tokens: AssistantThemeTokens,
    item: TaskAttachmentItem,
    attachmentStore: TaskAttachmentStore,
    canDelete: Boolean,
    onOpenExternal: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val preview by produceState<TaskAttachmentMedia.MediaPreview?>(initialValue = null, item.id, item.relativePath) {
        val file = withContext(Dispatchers.IO) { attachmentStore.resolveFile(item) }
        value = if (file != null) {
            TaskAttachmentMedia.loadPreview(file, TaskAttachmentKind.IMAGE, maxDimensionPx = 1800)
        } else {
            null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            shape = RoundedCornerShape(tokens.cardCorner),
            color = tokens.surface,
            border = BorderStroke(1.dp, tokens.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = TaskAttachmentStore.formatFileSizeRu(item.sizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = tokens.textMuted
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(tokens.controlCorner),
                        color = tokens.surfaceInteractive,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(tokens.controlCorner))
                            .semantics { contentDescription = "Закрыть просмотр" }
                            .clickable(role = Role.Button, onClick = onDismiss)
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

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(tokens.controlCorner))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = preview?.bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = item.displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        CircularProgressIndicator(color = tokens.accentPrimary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenExternal,
                        shape = RoundedCornerShape(tokens.controlCorner),
                        border = BorderStroke(1.dp, tokens.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.textPrimary),
                        modifier = Modifier.weight(1f).heightIn(min = 46.dp)
                    ) {
                        Text("Открыть")
                    }
                    if (canDelete) {
                        OutlinedButton(
                            onClick = onDelete,
                            shape = RoundedCornerShape(tokens.controlCorner),
                            border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.danger),
                            modifier = Modifier.weight(1f).heightIn(min = 46.dp)
                        ) {
                            Text("Удалить")
                        }
                    }
                }
            }
        }
    }
}

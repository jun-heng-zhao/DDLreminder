// 待办笔记与共享日期时间选择器。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.formatDateTime
import com.balance.deadlinereminder.data.parseClockMinute
import com.balance.deadlinereminder.data.parseDateTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Composable
internal fun TaskEditDialog(
    task: Task?,
    onDismiss: () -> Unit,
    onSave: (Task) -> Unit,
    onDelete: ((Task) -> Unit)?,
) {
    var title by rememberSaveable(task?.id) { mutableStateOf(task?.title.orEmpty()) }
    var notes by rememberSaveable(task?.id) { mutableStateOf(task?.notes.orEmpty()) }
    var deadline by rememberSaveable(task?.id) { mutableStateOf(task?.deadline.orEmpty()) }
    var reminder by rememberSaveable(task?.id) { mutableStateOf(task?.reminderAt.orEmpty()) }
    var daily by rememberSaveable(task?.id) { mutableStateOf(task?.daily ?: false) }
    var picker by rememberSaveable(task?.id) { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by rememberSaveable(task?.id) { mutableStateOf("") }
    val dirty = title != task?.title.orEmpty() || notes != task?.notes.orEmpty() ||
        deadline != task?.deadline.orEmpty() || reminder != task?.reminderAt.orEmpty() ||
        daily != (task?.daily ?: false)
    val close = { if (dirty) confirmDiscard = true else onDismiss() }
    val now = LocalDateTime.now()
    val defaultReminder = if (daily) null else parseDateTime(deadline)?.minusDays(1)
    val reminderLabel = when {
        daily -> {
            val minute = parseClockMinute(reminder) ?: 19 * 60
            val time = "%02d:%02d".format(minute / 60, minute % 60)
            if (reminder.isBlank()) "每天 $time 提醒（默认）" else "每天 $time 提醒"
        }
        else -> parseDateTime(reminder)?.let {
            if (it.isAfter(now)) dateTimeLabel(it) else "${dateTimeLabel(it)} · 已过"
        } ?: defaultReminder?.takeIf { it.isAfter(now) }?.let(::dateTimeLabel) ?: "待选时间"
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = close) { Text("返回") }
                    Text(if (task == null) "新建待办" else "编辑待办", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = {
                        error = if (title.isBlank()) "请填写事件名" else ""
                        if (error.isEmpty()) {
                            val previous = task ?: Task(id = UUID.randomUUID().toString(), title = "")
                            onSave(previous.copy(
                                title = title.trim(), notes = notes.trim(), deadline = if (daily) "" else deadline,
                                reminderAt = reminder, daily = daily,
                                createdAt = previous.createdAt.ifBlank { formatDateTime(now) },
                            ))
                        }
                    }) { Text("保存") }
                }
                HorizontalDivider()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(title, { title = it; error = "" }, Modifier.fillMaxWidth(), label = { Text("事件名") }, singleLine = true)
                        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("正文") }, minLines = 4)
                        if (!daily) DateTimeRow("截止时间", parseDateTime(deadline)?.let(::dateTimeLabel) ?: "选择日期和时间", { picker = "deadline" }, if (deadline.isNotBlank()) ({ deadline = "" }) else null)
                        DateTimeRow("提醒时间", reminderLabel, { picker = "reminder" }, if (reminder.isNotBlank()) ({ reminder = "" }) else null)
                        EditorToggle("每日待办", daily) { daily = it; if (it) reminder = ""; error = "" }
                        if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodyMedium)
                        if (task != null && onDelete != null) TextButton(onClick = { confirmDelete = true }) { Text("删除待办") }
                    }
                }
            }
        }
    }
    picker?.let { field ->
        if (field == "reminder" && daily) {
            ClockTimeDialog("提醒时间", parseClockMinute(reminder) ?: 19 * 60, 0..1439, onDismiss = { picker = null }) { minute ->
                reminder = "%02d:%02d".format(minute / 60, minute % 60)
                picker = null
            }
        } else {
            val initial = when (field) {
                "deadline" -> parseDateTime(deadline) ?: now.toLocalDate().atTime(23, 59)
                else -> parseDateTime(reminder) ?: defaultReminder?.takeIf { it.isAfter(now) } ?: now.plusMinutes(5)
            }
            DateTimeDialog(field, initial, onDismiss = { picker = null }) { selected ->
                if (field == "deadline") deadline = formatDateTime(selected) else reminder = formatDateTime(selected)
                picker = null
            }
        }
    }
    if (confirmDiscard || confirmDelete) AlertDialog(
        onDismissRequest = { confirmDiscard = false; confirmDelete = false },
        title = { Text(if (confirmDelete) "删除待办？" else "放弃修改？") },
        confirmButton = { TextButton(onClick = { if (confirmDelete && task != null) onDelete?.invoke(task) else onDismiss() }) { Text(if (confirmDelete) "删除" else "放弃") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false; confirmDelete = false }) { Text("继续编辑") } },
    )
}

private fun dateTimeLabel(value: LocalDateTime): String = formatDateTime(value).replace('T', ' ')

@Composable
private fun DateTimeRow(label: String, value: String, onClick: () -> Unit, onClear: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onClick, modifier = Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelMedium)
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (onClear != null) TextButton(onClick = onClear) { Text("清除") }
    }
}

@Composable
private fun EditorToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimeDialog(field: String, initial: LocalDateTime, onDismiss: () -> Unit, onSelect: (LocalDateTime) -> Unit) {
    var selectedDay by rememberSaveable(field) { mutableStateOf<String?>(null) }
    if (selectedDay == null) {
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(enabled = state.selectedDateMillis != null, onClick = {
                selectedDay = state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toString() }
            }) { Text("选择时间") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        ) { DatePicker(state = state) }
    } else {
        WheelTimeDialog(initial = dateTimeLabel(initial).takeLast(5), onDismiss = onDismiss) { time ->
            parseDateTime("${LocalDate.parse(selectedDay)}T$time")?.let(onSelect)
        }
    }
}

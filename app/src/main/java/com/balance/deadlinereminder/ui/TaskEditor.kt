// 待办笔记编辑器：标题/正文、课程关联、快捷截止与提醒时间、循环时刻选择器。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.formatDateTime
import com.balance.deadlinereminder.data.parseClockMinute
import com.balance.deadlinereminder.data.parseDateTime
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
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

    val dirty = title != task?.title.orEmpty() ||
        notes != task?.notes.orEmpty() ||
        deadline != task?.deadline.orEmpty() ||
        reminder != task?.reminderAt.orEmpty() ||
        daily != (task?.daily ?: false)
    val close = { if (dirty) confirmDiscard = true else onDismiss() }
    val now = LocalDateTime.now()
    val today = now.toLocalDate()
    val defaultReminder = if (daily) null else parseDateTime(deadline)?.minusDays(1)
    val reminderLabel = when {
        daily -> {
            val minute = parseClockMinute(reminder) ?: 19 * 60
            val time = "%02d:%02d".format(minute / 60, minute % 60)
            if (reminder.isBlank()) "每天 $time 提醒（默认）" else "每天 $time 提醒"
        }
        else -> parseDateTime(reminder)?.let {
            if (it.isAfter(now)) dateTimeLabel(it) else "${dateTimeLabel(it)} · 已过"
        } ?: defaultReminder?.takeIf { it.isAfter(now) }?.let { "${dateTimeLabel(it)}（截止前一天）" } ?: "待选时间"
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = close) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                    Text(
                        if (task == null) "新建待办" else "编辑待办",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = {
                        error = if (title.isBlank()) "请填写事件名" else ""
                        if (error.isEmpty()) {
                            val previous = task ?: Task(id = UUID.randomUUID().toString(), title = "")
                            onSave(
                                previous.copy(
                                    title = title.trim(),
                                    notes = notes.trim(),
                                    deadline = if (daily) "" else deadline,
                                    reminderAt = reminder,
                                    daily = daily,
                                    createdAt = previous.createdAt.ifBlank { formatDateTime(now) },
                                )
                            )
                        }
                    }) { Text("保存") }
                }
                HorizontalDivider()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier
                            .width(680.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it; error = "" },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("事件名") },
                            isError = error.isNotBlank(),
                            supportingText = if (error.isNotBlank()) ({ Text(error) }) else null,
                            singleLine = true,
                        )

                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("正文 / 备注") },
                            minLines = 3,
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                EditorToggle("每日待办（每天 04:00 复位）", daily) {
                                    daily = it
                                    if (it) reminder = ""
                                    error = ""
                                }

                                if (!daily) {
                                    HorizontalDivider()
                                    DateTimeRow(
                                        label = "截止时间",
                                        value = parseDateTime(deadline)?.let(::dateTimeLabel) ?: "选择日期和时间",
                                        onClick = { picker = "deadline" },
                                        onClear = if (deadline.isNotBlank()) ({ deadline = "" }) else null,
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val presets = listOf(
                                            "今晚" to today.atTime(23, 59),
                                            "明晚" to today.plusDays(1).atTime(23, 59),
                                            "3天后" to today.plusDays(3).atTime(23, 59),
                                            "本周日" to today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).atTime(23, 59),
                                        )
                                        presets.forEach { (label, target) ->
                                            val formatted = formatDateTime(target)
                                            FilterChip(
                                                selected = deadline == formatted,
                                                onClick = { deadline = formatted },
                                                label = { Text(label) },
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider()
                                DateTimeRow(
                                    label = "提醒时间",
                                    value = reminderLabel,
                                    onClick = { picker = "reminder" },
                                    onClear = if (reminder.isNotBlank()) ({ reminder = "" }) else null,
                                )
                                if (daily) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("08:00", "12:00", "19:00", "21:00").forEach { clock ->
                                            FilterChip(
                                                selected = reminder == clock || (reminder.isBlank() && clock == "19:00"),
                                                onClick = { reminder = clock },
                                                label = { Text(clock) },
                                            )
                                        }
                                    }
                                } else {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val presets = listOfNotNull(
                                            today.atTime(19, 0).takeIf { it.isAfter(now) }?.let { "今晚 19:00" to it },
                                            ("明早 09:00" to today.plusDays(1).atTime(9, 0)),
                                            ("明晚 19:00" to today.plusDays(1).atTime(19, 0)),
                                        )
                                        presets.forEach { (label, target) ->
                                            val formatted = formatDateTime(target)
                                            FilterChip(
                                                selected = reminder == formatted,
                                                onClick = { reminder = formatted },
                                                label = { Text(label) },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (task != null && onDelete != null) {
                            OutlinedButton(
                                onClick = { confirmDelete = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("删除待办", color = MaterialTheme.colorScheme.error)
                            }
                        }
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
                "deadline" -> parseDateTime(deadline) ?: today.atTime(23, 59)
                else -> parseDateTime(reminder) ?: defaultReminder?.takeIf { it.isAfter(now) } ?: now.plusMinutes(5)
            }
            DateTimeDialog(field, initial, onDismiss = { picker = null }) { selected ->
                if (field == "deadline") deadline = formatDateTime(selected) else reminder = formatDateTime(selected)
                picker = null
            }
        }
    }

    if (confirmDiscard || confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false; confirmDelete = false },
            title = { Text(if (confirmDelete) "删除待办？" else "放弃修改？") },
            confirmButton = {
                TextButton(onClick = { if (confirmDelete && task != null) onDelete?.invoke(task) else onDismiss() }) {
                    Text(if (confirmDelete) "删除" else "放弃")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false; confirmDelete = false }) { Text("继续编辑") }
            },
        )
    }
}

private fun dateTimeLabel(value: LocalDateTime): String = formatDateTime(value).replace('T', ' ')

@Composable
private fun DateTimeRow(label: String, value: String, onClick: () -> Unit, onClear: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                .padding(vertical = 6.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
        if (onClear != null) {
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onClear) { Text("清除") }
        }
    }
}

@Composable
private fun EditorToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateTimeDialog(field: String, initial: LocalDateTime, onDismiss: () -> Unit, onSelect: (LocalDateTime) -> Unit) {
    var selectedDay by rememberSaveable(field) { mutableStateOf<String?>(null) }
    if (selectedDay == null) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = initial.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        selectedDay = state.selectedDateMillis?.let {
                            Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toString()
                        }
                    },
                ) { Text("选择时间") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        ) { DatePicker(state = state) }
    } else {
        WheelTimeDialog(
            initial = dateTimeLabel(initial).takeLast(5),
            onDismiss = { selectedDay = null },
            dismissLabel = "重选日期",
        ) { time ->
            parseDateTime("${LocalDate.parse(selectedDay)}T$time")?.let(onSelect)
        }
    }
}

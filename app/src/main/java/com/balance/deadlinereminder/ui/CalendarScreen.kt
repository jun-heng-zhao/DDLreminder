package com.balance.deadlinereminder.ui

import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.saveable.rememberSaveable
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.parseDateTime
import com.balance.deadlinereminder.weather.CalendarWeather
import java.time.format.DateTimeFormatter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DAY_NAMES
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.DayOverride
import com.balance.deadlinereminder.data.dayName
import com.balance.deadlinereminder.domain.WeekCalc
import java.time.LocalDate
import java.time.YearMonth


private val CALENDAR_CLOCK_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 教学日历：看整月的上课情况，调整放假/调休/假期。
 *
 * 节假日一键导入在「设置 → 课表」里，用内置的 2026 年国务院安排铺放假与调休；
 * 学期区间（第一周周一到最后一周末）之外的日期按学生假期显示（寒暑假）。
 */
@Composable
fun CalendarScreen(
    settings: AppSettings,
    courses: List<Course>,
    today: LocalDate,
    tasks: List<Task>,
    onTaskEdit: (Task) -> Unit,
    onTaskDone: (String, Boolean) -> Unit,
    active: Boolean = true,
    onChange: (AppSettings) -> Unit,
) {
    var selectedDay by rememberSaveable { mutableStateOf(today.toString()) }
    val selectedDate = LocalDate.parse(selectedDay)
    val month = YearMonth.from(selectedDate)
    fun moveMonth(delta: Long) { selectedDay = selectedDate.plusMonths(delta).toString() }
    val datedTasks = remember(tasks) {
        tasks.filterNot { it.done }.mapNotNull { task ->
            val time = task.deadlineTime ?: parseDateTime(task.reminderAt) ?: return@mapNotNull null
            time to task
        }.groupBy { it.first.toLocalDate() }
    }
    var editingDate by remember { mutableStateOf<LocalDate?>(null) }
    val termStartDate = WeekCalc.termMonday(settings)
    val termEndDate = termStartDate?.plusDays(settings.totalWeeks * 7L - 1)
    // 提醒偏好、导入弹窗及加载状态变化都不影响整月课程，避免重复解析课程周次。
    val monthCourses = remember(month, courses, termStartDate, settings.periods, settings.overrides) {
        (1..month.lengthOfMonth()).associate { day ->
            val date = month.atDay(day)
            date to WeekCalc.coursesOn(settings, courses, date)
        }
    }

    fun putOverride(date: LocalDate, kind: DayKind, swapTo: Int, note: String, swapWeek: Int) {
        val next = settings.overrides.filterNot { it.date == date.toString() }.toMutableList()
        if (kind != DayKind.NORMAL) {
            next += DayOverride(date.toString(), kind, swapTo, note, swapWeek)
        }
        onChange(settings.copy(overrides = next.sortedBy { it.date }))
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { moveMonth(-1) }) {
                Text("◀", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "${month.year} 年 ${month.monthValue} 月",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
            if (selectedDate != today) {
                TextButton(onClick = { selectedDay = today.toString() }) { Text("今天") }
            }
            TextButton(onClick = { moveMonth(1) }) {
                Text("▶", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Row(Modifier.fillMaxWidth()) {
            DAY_NAMES.forEach { name ->
                Text(
                    name.removePrefix("周"),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        val leading = month.atDay(1).dayOfWeek.value - 1
        val daysInMonth = month.lengthOfMonth()
        val rows = (leading + daysInMonth + 6) / 7

        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val dayNumber = row * 7 + col - leading + 1
                    if (dayNumber < 1 || dayNumber > daysInMonth) {
                        Box(Modifier.weight(1f).heightIn(min = 44.dp))
                        continue
                    }
                    val date = month.atDay(dayNumber)
                    val shape = RoundedCornerShape(8.dp)
                    val selected = date == selectedDate
                    val dayOverride = WeekCalc.overrideOf(settings, date)
                    val hasClasses = monthCourses[date].orEmpty().isNotEmpty()
                    val hasTasks = datedTasks[date].orEmpty().isNotEmpty()
                    Column(
                        Modifier.weight(1f).padding(1.dp).heightIn(min = 48.dp)
                            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface, shape)
                            .then(if (date == today) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape) else Modifier)
                            .clickable { selectedDay = date.toString() }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "$dayNumber",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected || date == today) FontWeight.Bold else FontWeight.Normal,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when (dayOverride?.kind) {
                                DayKind.HOLIDAY -> Text(
                                    "休",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                DayKind.SWAP -> Text(
                                    "调",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                else -> if (hasClasses) {
                                    Box(
                                        Modifier
                                            .size(4.dp)
                                            .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)
                                    )
                                }
                            }
                            if (hasTasks) {
                                Box(
                                    Modifier
                                        .size(5.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                )
                            }
                        }
                    }
                }
            }
        }

        val override = WeekCalc.overrideOf(settings, selectedDate)
        val selectedWeek = WeekCalc.teachingWeek(settings, selectedDate)
        val selectedSub = buildList {
            if (selectedWeek in 1..settings.totalWeeks) add("第 $selectedWeek 周")
            when (override?.kind) {
                DayKind.HOLIDAY -> add(override.note.ifBlank { "放假" })
                DayKind.SWAP -> add(if (override.swapToDayOfWeek in 1..7) "调课（按${dayName(override.swapToDayOfWeek)}）" else "调休待安排")
                else -> if (termStartDate != null && termEndDate != null &&
                    (selectedDate.isBefore(termStartDate) || selectedDate.isAfter(termEndDate))) add(vacationLabel(selectedDate))
            }
        }.joinToString(" · ")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${selectedDate.monthValue} 月 ${selectedDate.dayOfMonth} 日 ${dayName(selectedDate.dayOfWeek.value)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (selectedSub.isNotBlank()) {
                    Text(
                        selectedSub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = { editingDate = selectedDate }) { Text("休假与调课") }
        }
        if (active) CalendarWeather(selectedDate)
        val classRows = monthCourses[selectedDate].orEmpty().map { occurrence ->
            Triple(occurrence.start, "课程 · ${classTime(occurrence)}", occurrence.course.name)
        }
        val taskRows = datedTasks[selectedDate].orEmpty()
        val timeline = (classRows.map { it.first to it } + taskRows.map { it.first to it }).sortedBy { it.first }
        if (timeline.isEmpty()) Text("这天的日程还是空白。", Modifier.padding(vertical = 8.dp))
        timeline.forEach { (_, row) ->
            HorizontalDivider()
            when (row) {
                is Triple<*, *, *> -> Column(Modifier.padding(vertical = 8.dp)) {
                    Text(row.second.toString(), style = MaterialTheme.typography.labelMedium)
                    Text(row.third.toString(), style = MaterialTheme.typography.bodyLarge)
                }
                is Pair<*, *> -> {
                    val task = row.second as Task
                    val whenLabel = (row.first as java.time.LocalDateTime).format(CALENDAR_CLOCK_FORMAT)
                    val kind = if (task.deadlineTime != null) "截止" else "提醒"
                    Text("待办 · $whenLabel $kind", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                    TodoRow(task, onTaskEdit, onTaskDone)
                }
            }
        }

        Spacer(Modifier.heightIn(min = 8.dp))
    }

    editingDate?.takeIf { active }?.let { date ->
        val existing = WeekCalc.overrideOf(settings, date)
        val week = WeekCalc.teachingWeek(settings, date)
        DayEditDialog(
            date = date,
            currentWeek = week,
            totalWeeks = settings.totalWeeks,
            existing = existing,
            onDismiss = { editingDate = null },
            onSave = { kind, swapTo, swapWeek, note ->
                putOverride(date, kind, swapTo, note, swapWeek)
                editingDate = null
            },
        )
    }
}

/** 学期之外的日期是学生假期，按月份给个说法。 */
private fun vacationLabel(date: LocalDate): String = when (date.monthValue) {
    1, 2 -> "寒假"
    7, 8 -> "暑假"
    else -> "假期"
}

@Composable
private fun DayEditDialog(
    date: LocalDate,
    currentWeek: Int,
    totalWeeks: Int,
    existing: DayOverride?,
    onDismiss: () -> Unit,
    onSave: (DayKind, Int, Int, String) -> Unit,
) {
    var kind by remember(date) { mutableStateOf(existing?.kind ?: DayKind.NORMAL) }
    var swapTo by remember(date) { mutableIntStateOf(existing?.swapToDayOfWeek ?: 0) }
    var swapWeek by remember(date) { mutableIntStateOf(existing?.swapToWeek ?: currentWeek) }
    var note by remember(date) { mutableStateOf(existing?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$date（${dayName(date.dayOfWeek.value)}，第 $currentWeek 周）") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(
                        selected = kind == DayKind.NORMAL,
                        onClick = { kind = DayKind.NORMAL },
                        label = { Text("正常上课") },
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    FilterChip(
                        selected = kind == DayKind.HOLIDAY,
                        onClick = { kind = DayKind.HOLIDAY },
                        label = { Text("放假") },
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    FilterChip(
                        selected = kind == DayKind.SWAP,
                        onClick = { kind = DayKind.SWAP },
                        label = { Text("调休（按别的星期上）") },
                    )
                }

                if (kind == DayKind.SWAP) {
                    Text(
                        "按星期几的课表上（不确定就先「待安排」，之后再来定）",
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        FilterChip(
                            selected = swapTo !in 1..7,
                            onClick = { swapTo = 0 },
                            label = { Text("待安排") },
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        (1..7).forEach { d ->
                            FilterChip(
                                selected = swapTo == d,
                                onClick = { swapTo = d },
                                label = { Text(dayName(d)) },
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        }
                    }
                    if (swapTo in 1..7) {
                        Text("按第几周的课表上", fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            FilterChip(
                                selected = swapWeek <= 0,
                                onClick = { swapWeek = -1 },
                                label = { Text("这天所在的周（第 $currentWeek 周）") },
                                modifier = Modifier.padding(end = 4.dp),
                            )
                            (1..6).forEach { w ->
                                val value = currentWeek - 1 + w
                                if (value in 1..totalWeeks.coerceIn(1, 60)) {
                                    FilterChip(
                                        selected = swapWeek == value,
                                        onClick = { swapWeek = value },
                                        label = { Text("第 $value 周") },
                                        modifier = Modifier.padding(end = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可不填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(kind, swapTo, swapWeek, note) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

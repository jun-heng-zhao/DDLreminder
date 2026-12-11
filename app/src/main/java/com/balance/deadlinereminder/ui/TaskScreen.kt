// 今日课程和待办双栏：日期周次概览、课程时间感知与待办倒计时。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.countdownLabel
import com.balance.deadlinereminder.data.dayName
import com.balance.deadlinereminder.data.deadlineLabel
import com.balance.deadlinereminder.domain.Occurrence
import com.balance.deadlinereminder.domain.WeekCalc
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun TaskScreen(
    today: LocalDate,
    now: LocalDateTime,
    tasks: List<Task>,
    courses: List<Course>,
    settings: AppSettings,
    onCreate: () -> Unit,
    onEdit: (Task) -> Unit,
    onDone: (String, Boolean) -> Unit,
) {
    val occurrences = remember(settings, courses, today) { WeekCalc.coursesOn(settings, courses, today) }
    val pending = remember(tasks) {
        tasks.filterNot { it.done }.sortedWith(
            compareBy<Task>({ it.deadlineTime ?: LocalDateTime.MAX }, { !it.daily }, { it.createdAt })
        )
    }
    val teachingWeek = remember(settings, today) { WeekCalc.teachingWeek(settings, today) }
    val todayOverride = remember(settings, today) { WeekCalc.overrideOf(settings, today) }
    val summaryParts = remember(today, teachingWeek, occurrences.size, pending.size, settings.totalWeeks) {
        buildList {
            add("${today.monthValue}月${today.dayOfMonth}日 ${dayName(today.dayOfWeek.value)}")
            if (teachingWeek in 1..settings.totalWeeks) add("第 $teachingWeek 周")
            add("${occurrences.size} 节课")
            add("${pending.size} 件待办")
        }.joinToString(" · ")
    }
    val dayStatus = when (todayOverride?.kind) {
        DayKind.HOLIDAY -> "放假"
        DayKind.SWAP -> if (todayOverride.swapToDayOfWeek in 1..7) "调休" else "调休待安排"
        else -> null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "今日",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (dayStatus != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                dayStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                Text(
                    summaryParts,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    TodayCourses(occurrences, now, Modifier.weight(1f))
                    TodayTasks(pending, now, onCreate, onEdit, onDone, Modifier.weight(1f))
                }
            } else {
                TodayCourses(occurrences, now)
                TodayTasks(pending, now, onCreate, onEdit, onDone)
            }
        }
    }
}

@Composable
private fun TodayCourses(
    occurrences: List<Occurrence>,
    now: LocalDateTime,
    modifier: Modifier = Modifier,
) {
    val activeOrNextIndex = remember(occurrences, now) {
        occurrences.indexOfFirst { it.end.isAfter(now) }
    }
    Column(modifier) {
        Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
            Text("课程", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        }
        HorizontalDivider()
        if (occurrences.isEmpty()) {
            Text(
                "今天没课喵",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        occurrences.forEachIndexed { index, occurrence ->
            val finished = !occurrence.end.isAfter(now)
            val ongoing = !finished && !now.isBefore(occurrence.start)
            val highlighted = index == activeOrNextIndex
            val tag = when {
                ongoing -> "进行中"
                highlighted -> "下一节"
                finished -> "已结束"
                else -> null
            }
            val content: @Composable () -> Unit = {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (highlighted) 10.dp else 0.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            occurrence.course.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
                            color = if (finished) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            listOf(classTime(occurrence), occurrence.course.location).filter(String::isNotBlank).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (tag != null) {
                        Text(
                            tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ongoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (highlighted) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    content = content,
                )
            } else {
                content()
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TodayTasks(
    tasks: List<Task>,
    now: LocalDateTime,
    onCreate: () -> Unit,
    onEdit: (Task) -> Unit,
    onDone: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("待办", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            TextButton(onClick = onCreate) { Text("＋ 新建待办") }
        }
        HorizontalDivider()
        if (tasks.isEmpty()) {
            Text(
                "恭喜喵，没有事情了喵",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        tasks.forEach { task ->
            val (subtitle, overdue) = taskRowMeta(task, now)
            TodoRow(task, onEdit, onDone, subtitle = subtitle, overdue = overdue)
            HorizontalDivider()
        }
    }
}

internal fun taskRowMeta(task: Task, now: LocalDateTime): Pair<String, Boolean> {
    val prefix = task.courseName.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
    if (task.daily) {
        val m = task.dailyRemindMinute
        return "${prefix}每日 · %02d:%02d 提醒".format(m / 60, m % 60) to false
    }
    val deadline = task.deadlineTime
    if (deadline != null) {
        val text = "${prefix}${countdownLabel(deadline, now)} · ${deadlineLabel(deadline)}"
        return text to task.isOverdue(now)
    }
    val remind = task.effectiveReminderAt
    if (remind != null) {
        return "${prefix}提醒 · ${deadlineLabel(remind)}" to false
    }
    return task.courseName to false
}

internal fun classTime(occurrence: Occurrence): String =
    "${occurrence.start.format(clockFormat)}–${occurrence.end.format(clockFormat)}"

@Composable
internal fun TodoRow(
    task: Task,
    onEdit: (Task) -> Unit,
    onDone: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    overdue: Boolean = false,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = task.done,
            onCheckedChange = { onDone(task.id, it) },
            modifier = Modifier.semantics { contentDescription = "完成 ${task.title}" },
            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.onSurface),
        )
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable { onEdit(task) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(task.title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

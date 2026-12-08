// 今日课程和待办双栏。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.domain.Occurrence
import com.balance.deadlinereminder.domain.WeekCalc
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun TaskScreen(
    today: LocalDate,
    tasks: List<Task>,
    courses: List<Course>,
    settings: AppSettings,
    onCreate: () -> Unit,
    onEdit: (Task) -> Unit,
    onDone: (String, Boolean) -> Unit,
) {
    val occurrences = remember(settings, courses, today) { WeekCalc.coursesOn(settings, courses, today) }
    val pending = remember(tasks) {
        tasks.filterNot { it.done }.sortedWith(compareBy({ it.deadlineTime ?: LocalDateTime.MAX }, { -it.priority }))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("今日", style = MaterialTheme.typography.headlineSmall)
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    TodayCourses(occurrences, Modifier.weight(1f))
                    TodayTasks(pending, onCreate, onEdit, onDone, Modifier.weight(1f))
                }
            } else {
                TodayCourses(occurrences)
                TodayTasks(pending, onCreate, onEdit, onDone)
            }
        }
    }
}

@Composable
private fun TodayCourses(occurrences: List<Occurrence>, modifier: Modifier = Modifier) {
    Column(modifier) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text("课程", style = MaterialTheme.typography.titleMedium)
        }
        HorizontalDivider()
        if (occurrences.isEmpty()) Text("今天没课，铃声放假啦。", Modifier.padding(top = 14.dp))
        occurrences.forEach { occurrence ->
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(occurrence.course.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    listOf(classTime(occurrence), occurrence.course.location).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TodayTasks(
    tasks: List<Task>,
    onCreate: () -> Unit,
    onEdit: (Task) -> Unit,
    onDone: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("待办", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onCreate) { Text("＋ 新建待办") }
        }
        HorizontalDivider()
        if (tasks.isEmpty()) Text("待办清空，可以歇一会儿。", Modifier.padding(top = 14.dp))
        tasks.forEach { task ->
            TodoRow(task, onEdit, onDone)
            HorizontalDivider()
        }
    }
}

internal fun classTime(occurrence: Occurrence): String =
    "${occurrence.start.format(clockFormat)}–${occurrence.end.format(clockFormat)}"

@Composable
internal fun TodoRow(task: Task, onEdit: (Task) -> Unit, onDone: (String, Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = task.done,
            onCheckedChange = { onDone(task.id, it) },
            modifier = Modifier.semantics { contentDescription = "完成 ${task.title}" },
            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.onSurface),
        )
        Text(
            task.title,
            Modifier.weight(1f).heightIn(min = 48.dp).clickable { onEdit(task) }.wrapContentHeight().padding(end = 6.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

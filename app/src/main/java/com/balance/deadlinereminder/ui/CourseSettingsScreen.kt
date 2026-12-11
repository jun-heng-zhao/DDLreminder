// 设置中的周课表管理页：支持二维周表点格加/改课，以及按天列表视图。
package com.balance.deadlinereminder.ui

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.dayName
import com.balance.deadlinereminder.domain.WeekCalc

@Composable
fun CourseSettingsScreen(
    courses: List<Course>,
    settings: AppSettings,
    week: Int,
    currentWeek: Int,
    onWeekOffset: (Int) -> Unit,
    onBackToNow: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Course) -> Unit,
    onAddAt: (Int, Int) -> Unit = { _, _ -> onAdd() },
) {
    val weekCourses = remember(courses, week) { courses.filter { WeekCalc.weekMatches(it, week) } }
    var gridMode by rememberSaveable { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onWeekOffset(-1) }) { Text("◀ 上一周") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("第 $week 周", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (week != currentWeek && currentWeek > 0) {
                    Text(
                        "回到第 $currentWeek 周",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onBackToNow).padding(vertical = 2.dp),
                    )
                }
            }
            TextButton(onClick = { onWeekOffset(1) }) { Text("下一周 ▶") }
        }

        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = gridMode,
                onClick = { gridMode = true },
                label = { Text("周表") },
            )
            FilterChip(
                selected = !gridMode,
                onClick = { gridMode = false },
                label = { Text("列表") },
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onAdd) { Text("＋ 新增课程") }
        }

        if (gridMode) {
            CourseGrid(
                courses = weekCourses,
                settings = settings,
                onAddAt = onAddAt,
                onEdit = onEdit,
            )
        } else {
            var anyCourse = false
            (1..7).forEach { day ->
                val dayCourses = weekCourses.filter { it.dayOfWeek == day }.sortedBy { it.startPeriod }
                if (dayCourses.isNotEmpty()) {
                    anyCourse = true
                    Text(dayName(day), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                    dayCourses.forEach { course ->
                        CourseSettingsCard(course, settings, onEdit)
                    }
                }
            }
            if (!anyCourse) {
                Text(
                    "第 $week 周没有课程。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun CourseGrid(
    courses: List<Course>,
    settings: AppSettings,
    onAddAt: (Int, Int) -> Unit,
    onEdit: (Course) -> Unit,
) {
    val periodCount = settings.periods.size.coerceAtLeast(1)
    val cellWidth = 62.dp
    val periodColWidth = 36.dp
    val cellHeight = 56.dp
    val cellShape = RoundedCornerShape(6.dp)
    val gridScroll = rememberScrollState()

    Column(Modifier.fillMaxWidth().horizontalScroll(gridScroll).padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Box(Modifier.width(periodColWidth), contentAlignment = Alignment.Center) {
                Text("节次", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            (1..7).forEach { day ->
                Box(Modifier.width(cellWidth), contentAlignment = Alignment.Center) {
                    Text(
                        dayName(day),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        (1..periodCount).forEach { period ->
            val time = settings.periods.getOrNull(period - 1)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                Column(Modifier.width(periodColWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$period", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    if (time != null) {
                        Text(time.startLabel, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                (1..7).forEach { day ->
                    val hit = courses.firstOrNull { it.dayOfWeek == day && period in it.startPeriod..it.endPeriod }
                    Box(
                        modifier = Modifier
                            .width(cellWidth)
                            .height(cellHeight)
                            .padding(1.dp)
                            .clip(cellShape)
                            .then(
                                if (hit == null) {
                                    Modifier
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), cellShape)
                                        .clickable { onAddAt(day, period) }
                                } else {
                                    Modifier.clickable { onEdit(hit) }
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hit != null) {
                            Surface(
                                shape = cellShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Column(
                                    Modifier.padding(4.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        hit.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                    if (hit.location.isNotBlank() && period == hit.startPeriod) {
                                        Text(
                                            hit.location,
                                            fontSize = 9.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CourseSettingsCard(course: Course, settings: AppSettings, onEdit: (Course) -> Unit) {
    val startClock = settings.periods.getOrNull(course.startPeriod - 1)?.startLabel
    val endClock = settings.periods.getOrNull(course.endPeriod - 1)?.endLabel
    val clockSpan = if (startClock != null && endClock != null) "$startClock–$endClock · " else ""
    Card(Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable { onEdit(course) }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(course.name, fontWeight = FontWeight.Bold)
                Text(
                    "$clockSpan${courseSubtitle(course)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("修改", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

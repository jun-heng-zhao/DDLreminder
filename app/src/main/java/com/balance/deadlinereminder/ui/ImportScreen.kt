package com.balance.deadlinereminder.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.PeriodTime
import com.balance.deadlinereminder.ocr.CalendarParser
import com.balance.deadlinereminder.ocr.GridParser
import com.balance.deadlinereminder.ocr.ParseResult
import com.balance.deadlinereminder.ocr.PeriodParser
import com.balance.deadlinereminder.ocr.TimetableOcr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** 三种图都能导入：课表、作息时间表、教学校历。全程本机识别，不联网。 */
private enum class ImportKind(val label: String, val hint: String) {
    TIMETABLE("课表图片", "教务系统的课表截图，或者手写课表的照片"),
    PERIODS("作息时间图片", "学校作息时间表，用来填每节课几点上下课"),
    CALENDAR("校历图片", "教学校历，用来定「第一周」是哪天、一学期多少教学周"),
}

/** 一次识别的落点：识别到什么、提示什么。过期请求的落点直接丢弃。 */
private sealed interface RecognizeOutcome {
    data class Timetable(val result: ParseResult) : RecognizeOutcome
    data class Periods(val periods: List<PeriodTime?>) : RecognizeOutcome
    data class Calendar(val result: CalendarParser.Result) : RecognizeOutcome
}

@Composable
fun ImportScreen(
    settings: AppSettings,
    onImportCourses: (List<Course>) -> Unit,
    onChangeSettings: (AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var kind by remember { mutableStateOf(ImportKind.TIMETABLE) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }
    var rawDump by remember { mutableStateOf("") }

    var drafts by remember { mutableStateOf<List<Course>>(emptyList()) }
    var raws by remember { mutableStateOf<List<String>>(emptyList()) }
    var warnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    var parsedPeriods by remember { mutableStateOf<List<PeriodTime?>>(emptyList()) }
    var calendarResult by remember { mutableStateOf<CalendarParser.Result?>(null) }
    var coursesImported by remember { mutableStateOf(false) }
    var periodsApplied by remember { mutableStateOf(false) }
    var calendarApplied by remember { mutableStateOf(false) }

    // 请求序号 + 任务引用：切类型、取消、重新选图都作废在途请求，晚到的结果一律丢弃
    var requestSeq by remember { mutableIntStateOf(0) }
    var recognizeJob by remember { mutableStateOf<Job?>(null) }

    fun resetResults() {
        drafts = emptyList()
        raws = emptyList()
        warnings = emptyList()
        editingIndex = null
        parsedPeriods = emptyList()
        calendarResult = null
        coursesImported = false
        periodsApplied = false
        calendarApplied = false
        rawDump = ""
    }

    fun abortInFlight() {
        requestSeq++
        recognizeJob?.cancel()
        recognizeJob = null
        busy = false
    }

    val recognize: (Uri) -> Unit = { uri ->
        abortInFlight()
        val seq = requestSeq
        val capturedKind = kind
        busy = true
        status = "识别中，请稍等…"
        statusIsError = false
        resetResults()
        recognizeJob = scope.launch {
            val outcome = runCatching {
                val boxes = TimetableOcr.recognize(context, uri)
                if (seq != requestSeq) return@launch
                rawDump = boxes.sortedWith(compareBy({ it.top }, { it.left }))
                    .joinToString("\n") { "x=${it.centerX} y=${it.centerY} | ${it.text}" }
                runCatching { File(context.cacheDir, "ocr_dump.txt").writeText(rawDump) }
                withContext(Dispatchers.Default) {
                    when (capturedKind) {
                        ImportKind.TIMETABLE -> RecognizeOutcome.Timetable(GridParser.parse(boxes, settings.totalWeeks))
                        ImportKind.PERIODS -> RecognizeOutcome.Periods(PeriodParser.parse(boxes))
                        ImportKind.CALENDAR -> RecognizeOutcome.Calendar(
                            CalendarParser.parse(boxes, LocalDate.now().year)
                        )
                    }
                }
            }
            // 到这里 seq 已过期，说明期间切了类型、取消或重选了图，结果静默丢弃
            if (seq != requestSeq) return@launch
            busy = false
            outcome
                .onSuccess { landed ->
                    when (landed) {
                        is RecognizeOutcome.Timetable -> {
                            drafts = landed.result.courses.map { ImportApply.toCourse(it) }
                            raws = landed.result.courses.map { it.rawText }
                            warnings = landed.result.warnings
                            status = if (drafts.isEmpty()) {
                                statusIsError = true
                                "没识别出课程，换张更清晰的图重试，或在课表页手动添加"
                            } else {
                                "识别出 ${drafts.size} 门课，核对后再导入"
                            }
                        }
                        is RecognizeOutcome.Periods -> {
                            parsedPeriods = landed.periods
                            val filled = landed.periods.count { it != null }
                            status = when {
                                landed.periods.isEmpty() -> {
                                    statusIsError = true
                                    "没读到作息时间，换张更清晰的图重试，或在设置页手动填"
                                }
                                else -> "读到 $filled 节时间，缺的节次保留原值，核对后应用"
                            }
                        }
                        is RecognizeOutcome.Calendar -> {
                            calendarResult = landed.result
                            if (landed.result.firstWeekMonday != null || landed.result.totalWeeks != null) {
                                status = "读到校历信息，核对预览后应用"
                            } else {
                                statusIsError = true
                                status = "没读到开学日期或教学周数，换张更清晰的图重试，或去设置页手动填"
                            }
                        }
                    }
                }
                .onFailure { e ->
                    statusIsError = true
                    status = "识别失败：${e.message ?: e::class.simpleName}，可重试或换一张图"
                }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) recognize(uri)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) recognize(uri)
    }
    fun pickImage() {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        Text("导入", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("图片只在本机识别，不联网。识别完先核对，点应用才写入。", fontSize = 12.sp)

        // 第 1 步：选类型。识别中禁止切换，防止结果落错类型。
        Text(
            "1 · 选择图片类型",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        FlowRow(Modifier.padding(vertical = 6.dp)) {
            ImportKind.entries.forEach { k ->
                FilterChip(
                    selected = kind == k,
                    enabled = !busy,
                    onClick = {
                        if (k != kind) {
                            abortInFlight()
                            kind = k
                            resetResults()
                            status = ""
                            statusIsError = false
                        }
                    },
                    label = { Text(k.label) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Text(kind.hint, fontSize = 11.sp)

        // 第 2 步：选图并识别。取消立即作废在途请求。
        Text(
            "2 · 选图识别",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Button(onClick = { pickImage() }, enabled = !busy) { Text("相册选图") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { filePicker.launch(arrayOf("image/*")) },
                enabled = !busy,
            ) { Text("从文件选择") }
            if (busy) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.width(22.dp).height(22.dp))
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    abortInFlight()
                    status = "已取消，可以重新选图"
                    statusIsError = false
                }) { Text("取消") }
            }
        }

        Text(
            status,
            fontSize = 13.sp,
            color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        if (statusIsError && !busy) {
            OutlinedButton(onClick = { pickImage() }) { Text("重新选图") }
        }

        // 第 3 步：核对与应用。每种类型的应用按钮只能生效一次。
        Text(
            "3 · 核对与应用",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )

        if (warnings.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Text("识别提示", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    warnings.forEach { Text("· $it", fontSize = 12.sp) }
                }
            }
        }

        if (parsedPeriods.isNotEmpty()) {
            parsedPeriods.forEachIndexed { index, period ->
                val current = settings.periods.getOrNull(index)
                val line = when {
                    period != null && current != null && period == current ->
                        "${period.startLabel}-${period.endLabel}（与现有一致）"
                    period != null && current != null ->
                        "${period.startLabel}-${period.endLabel}（原 ${current.startLabel}-${current.endLabel}）"
                    period != null -> "${period.startLabel}-${period.endLabel}"
                    current != null -> "没读到，保留 ${current.startLabel}-${current.endLabel}"
                    else -> "没读到，当前没有这一节"
                }
                Text("第 ${index + 1} 节  $line", fontSize = 13.sp, modifier = Modifier.padding(vertical = 1.dp))
            }
            Text("缺的节次保留现有时间，不会整体挪动。", fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            Button(
                onClick = {
                    onChangeSettings(settings.copy(periods = ImportApply.mergePeriods(settings.periods, parsedPeriods)))
                    periodsApplied = true
                    status = "作息时间已应用，去设置页可以再改"
                    statusIsError = false
                },
                enabled = !periodsApplied,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            ) { Text(if (periodsApplied) "已应用" else "应用这份作息时间") }
        }

        calendarResult?.let { result ->
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Text("校历预览", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    ImportApply.calendarPreview(settings, result.firstWeekMonday, result.totalWeeks)
                        .forEach { Text(it, fontSize = 13.sp, modifier = Modifier.padding(vertical = 1.dp)) }
                    Text("应用后手动周次校准将被清除，周次按开学日计算。", fontSize = 12.sp)
                    result.hints.forEach { Text("· $it", fontSize = 11.sp) }
                }
            }
            Button(
                onClick = {
                    onChangeSettings(ImportApply.applyCalendar(settings, result.firstWeekMonday, result.totalWeeks))
                    calendarApplied = true
                    status = "校历已应用，手动校准已清除，周次按开学日计算"
                    statusIsError = false
                },
                enabled = (result.firstWeekMonday != null || result.totalWeeks != null) && !calendarApplied,
                modifier = Modifier.padding(bottom = 4.dp),
            ) { Text(if (calendarApplied) "已应用" else "应用到设置") }
        }

        drafts.forEachIndexed { index, course ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Text(course.name, fontWeight = FontWeight.Bold)
                    Text(courseSubtitle(course), fontSize = 13.sp)
                    if (raws.getOrNull(index)?.isNotBlank() == true) {
                        Text("原图识别：" + raws[index].replace("\n", " / "), fontSize = 10.sp)
                    }
                    Row {
                        TextButton(onClick = { editingIndex = index }) { Text("修改") }
                        TextButton(onClick = {
                            drafts = drafts.filterIndexed { i, _ -> i != index }
                            raws = raws.filterIndexed { i, _ -> i != index }
                        }) { Text("不要这条") }
                    }
                }
            }
        }

        if (drafts.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp)) {
                Button(
                    onClick = {
                        coursesImported = true
                        onImportCourses(drafts)
                    },
                    enabled = !coursesImported,
                ) { Text(if (coursesImported) "已导入" else "导入这 ${drafts.size} 门课") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        resetResults()
                        status = "已清空识别结果"
                        statusIsError = false
                    },
                    enabled = !coursesImported,
                ) { Text("清空") }
            }
        }

        if (rawDump.isNotBlank()) {
            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("识别原文", rawDump))
                    Toast.makeText(context, "识别原文已复制", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("复制识别原文（想让我帮你调识别时用）") }
        }

        Text(
            "课表识别不准很正常：表格越规整越准。识别完在这里改，导入后也能在课表页点格子改。",
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 12.dp, bottom = 16.dp),
        )
    }

    editingIndex?.let { index ->
        val course = drafts.getOrNull(index)
        if (course != null) {
            EditCourseDialog(
                course = course,
                title = "修改识别结果",
                totalWeeks = settings.totalWeeks,
                onDismiss = { editingIndex = null },
                onSave = { updated ->
                    drafts = drafts.toMutableList().also { it[index] = updated }
                    editingIndex = null
                },
                onDelete = {
                    drafts = drafts.filterIndexed { i, _ -> i != index }
                    raws = raws.filterIndexed { i, _ -> i != index }
                    editingIndex = null
                },
            )
        }
    }
}

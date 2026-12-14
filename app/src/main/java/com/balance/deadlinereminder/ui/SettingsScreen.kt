// 设置草稿、教学周校准与本地备份管理。
package com.balance.deadlinereminder.ui

import com.balance.deadlinereminder.weather.WeatherSettings

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import com.balance.deadlinereminder.data.Store
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.balance.deadlinereminder.AppContainer
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.BuiltInHolidays
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.DayOverride
import com.balance.deadlinereminder.data.PeriodTime
import com.balance.deadlinereminder.data.ThemeMode
import com.balance.deadlinereminder.data.humanDuration
import com.balance.deadlinereminder.domain.WeekCalc
import com.balance.deadlinereminder.mcp.McpPermissionMode
import androidx.compose.runtime.collectAsState
import java.time.LocalDate

@Composable
fun SettingsScreen(
    settings: AppSettings,
    courses: List<Course>,
    onChange: (AppSettings) -> Unit,
    onTestNotification: () -> Unit,
    onRestore: (() -> Unit)? = null,
    active: Boolean = true,
    onImportCourses: (List<Course>) -> Unit = {},
    timetable: @Composable () -> Unit = {},
    onSecondaryPageChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var secondaryPage by rememberSaveable { mutableStateOf("") } // 设置次页，不改变主导航页码
    val initialCalibrationText = remember(settings) {
        if (settings.manualWeek > 0) WeekCalc.teachingWeek(settings, LocalDate.now()).toString() else ""
    } // 显示当前周，不能把历史锚点周当作今天的周数
    var termStartText by remember(settings) { mutableStateOf(settings.termStartDate) } // 日期原文
    var totalWeeksText by remember(settings) { mutableStateOf(settings.totalWeeks.toString()) } // 总周数原文
    var reminderText by remember(settings) { mutableStateOf(settings.defaultReminderMinutes.toString()) } // 提前量原文
    var calibrationText by remember(settings) { mutableStateOf(initialCalibrationText) } // 当前周原文
    var calibrationEnabled by remember(settings) { mutableStateOf(settings.manualWeek > 0) } // 显式恢复才能停用校准
    var strongReminderDraft by remember(settings) { mutableStateOf(settings.strongReminder) } // 开关也只修改草稿
    var periodsDraft by remember(settings) {
        mutableStateOf(settings.periods.map { it.startLabel to it.endLabel })
    }
    var scheduleDraft by remember(settings) { mutableStateOf(settings) } // DDL 排程草稿，保存按钮统一提交
    var dataMessage by remember { mutableStateOf("") }
    var wheelSetting by remember { mutableStateOf<WheelSetting?>(null) } // 当前打开的数字滚轮
    var clockSetting by remember { mutableStateOf<ClockSetting?>(null) } // 当前打开的时钟双滚轮
    var editingPeriod by remember { mutableStateOf<Pair<Int, Boolean>?>(null) } // 节次索引与是否编辑开始时间
    var holidayRows by remember { mutableStateOf<List<HolidayRow>?>(null) } // 节假日导入核对列表
    var holidayMessage by remember { mutableStateOf("") } // 节假日导入结果提示
    var confirmRestore by remember { mutableStateOf(false) }
    var dataIsError by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    fun readNotificationsOn() = NotificationManagerCompat.from(context).areNotificationsEnabled()
    fun readExactAlarmOn() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: false
    } else true
    fun readIgnoringBattery() = context.getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    var notificationsOn by remember { mutableStateOf(readNotificationsOn()) }
    var exactAlarmOn by remember { mutableStateOf(readExactAlarmOn()) }
    var ignoringBattery by remember { mutableStateOf(readIgnoringBattery()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsOn = readNotificationsOn()
                exactAlarmOn = readExactAlarmOn()
                ignoringBattery = readIgnoringBattery()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = active && secondaryPage.isNotBlank()) { secondaryPage = if (secondaryPage == "图片导入") "课表" else "" }
    fun closeSecondaryPage() { secondaryPage = if (secondaryPage == "图片导入") "课表" else "" }

    androidx.compose.runtime.LaunchedEffect(secondaryPage) {
        onSecondaryPageChange(secondaryPage.isNotBlank())
    }

    if (secondaryPage == "图片导入") {
        Column(Modifier.fillMaxSize().swipeRightToBack(onBack = ::closeSecondaryPage).padding(12.dp)) {
            SettingsHeader(title = "图片导入", showBack = true, onBack = ::closeSecondaryPage)
            HorizontalDivider(Modifier.padding(bottom = 8.dp))
            ImportScreen(
                settings = settings,
                onImportCourses = { imported ->
                    secondaryPage = ""
                    onImportCourses(imported)
                },
                onChangeSettings = { updated ->
                    secondaryPage = ""
                    onChange(updated)
                },
            )
        }
        return
    }
    if (secondaryPage == "课表") {
        Column(Modifier.fillMaxSize().swipeRightToBack(onBack = ::closeSecondaryPage).padding(12.dp)) {
            SettingsHeader(
                title = "课表",
                showBack = true,
                onBack = ::closeSecondaryPage,
                actions = {
                    TextButton(onClick = { secondaryPage = "图片导入" }) { Text("图片导入") }
                    TextButton(onClick = {
                        // 按学期区间取内置 2026 年国务院安排，核对后一次性写入 overrides
                        val rows = BuiltInHolidays.entriesForTerm(WeekCalc.termMonday(settings), settings.totalWeeks)
                            .map { entry ->
                                val date = LocalDate.parse(entry.date)
                                HolidayRow(
                                    date = date,
                                    title = entry.note,
                                    selected = true,
                                    kind = entry.kind,
                                    swapToDayOfWeek = entry.swapToDayOfWeek,
                                    swapToWeek = if (entry.kind == DayKind.SWAP) -1 else WeekCalc.teachingWeek(settings, date),
                                )
                            }
                        if (rows.isEmpty()) {
                            holidayMessage = "该学期区间没有内置节假日"
                            holidayRows = null
                        } else {
                            holidayMessage = ""
                            holidayRows = rows
                        }
                    }) { Text("节假日") }
                },
            )
            HorizontalDivider(Modifier.padding(bottom = 6.dp))
            if (holidayMessage.isNotBlank()) Text(holidayMessage, fontSize = 11.sp)
            timetable()
        }
        holidayRows?.takeIf { active }?.let { rows ->
            HolidayImportDialog(
                rows = rows,
                onChangeRows = { holidayRows = it },
                onDismiss = { holidayRows = null },
                onApply = { chosen ->
                    val next = settings.overrides
                        .filterNot { o -> chosen.any { it.date.toString() == o.date } }
                        .toMutableList()
                    chosen.forEach { row ->
                        next += DayOverride(
                            date = row.date.toString(),
                            kind = row.kind,
                            swapToDayOfWeek = row.swapToDayOfWeek,
                            note = row.title,
                            swapToWeek = row.swapToWeek,
                        )
                    }
                    onChange(settings.copy(overrides = next.sortedBy { it.date }))
                    holidayMessage = "已导入 ${chosen.size} 天"
                    holidayRows = null
                },
            )
        }
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .swipeRightToBack(enabled = secondaryPage.isNotBlank(), onBack = ::closeSecondaryPage)
            .verticalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        if (secondaryPage.isBlank()) {
            SettingsHeader(title = "设置", showBack = false, onBack = ::closeSecondaryPage)
            val themeLabel = when (settings.themeMode) {
                ThemeMode.SYSTEM -> "跟随系统"
                ThemeMode.LIGHT -> "浅色"
                ThemeMode.DARK -> "深色"
            }
            val mcpContainer = remember { AppContainer.get(context) }
            val mcpConfig by mcpContainer.mcpConfigStore.configFlow.collectAsState()
            val mcpStatus by mcpContainer.mcpServer.statusFlow.collectAsState()
            val mcpSummary = if (mcpStatus.running) {
                val modeText = if (mcpConfig.permissionMode == McpPermissionMode.READ_WRITE) "可写" else "只读"
                "运行中 · 127.0.0.1:${mcpStatus.port}（$modeText）"
            } else {
                "已关闭 · 受控开放课表空档与 DDL 闹钟"
            }
            val menuItems = listOf(
                "课表" to "已录入 ${courses.size} 门课 · 网格查看与图片导入",
                "学期与作息" to "开学日、教学周校准与 ${settings.periods.size} 节时间",
                "任务" to if (settings.digestEnabled) "每日 ${clockText(settings.digestMinute)} 早上播报" else "每日播报已关闭",
                "AI 与 MCP 接口" to mcpSummary,
                "外观" to themeLabel,
                "天气" to "可选逐日预报（Open-Meteo）",
                "数据备份" to "导出或恢复本地 planner.txt",
                "提醒权限" to "通知：" + (if (notificationsOn) "已开" else "未开") +
                    " · 精确闹钟：" + (if (exactAlarmOn) "已允许" else "未允许") +
                    " · 省电：" + (if (ignoringBattery) "无限制" else "受限"),
            )
            menuItems.forEach { (title, summary) ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { dataMessage = ""; secondaryPage = title },
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            return@Column
        }

        SettingsHeader(
            title = secondaryPage,
            showBack = true,
            onBack = ::closeSecondaryPage,
            actions = {
                if (secondaryPage == "学期与作息" || secondaryPage == "任务") {
                    TextButton(onClick = {
                        termStartText = settings.termStartDate
                        totalWeeksText = settings.totalWeeks.toString()
                        reminderText = settings.defaultReminderMinutes.toString()
                        calibrationText = initialCalibrationText
                        calibrationEnabled = settings.manualWeek > 0
                        strongReminderDraft = settings.strongReminder
                        periodsDraft = settings.periods.map { it.startLabel to it.endLabel }
                        scheduleDraft = settings
                        dataMessage = "已撤销所有未保存修改"
                    }) { Text("全部撤销") }
                }
            },
        )
        HorizontalDivider(Modifier.padding(bottom = 8.dp))

        if (secondaryPage == "天气") WeatherSettings()

        if (secondaryPage == "AI 与 MCP 接口") McpSettingsPanel()

        if (secondaryPage == "外观") {
            val modes = listOf(
                Triple(ThemeMode.SYSTEM, "跟随系统", "自动匹配系统浅色或深色模式"),
                Triple(ThemeMode.LIGHT, "浅色", "始终使用浅色界面"),
                Triple(ThemeMode.DARK, "深色", "始终使用深色界面"),
            )
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    modes.forEachIndexed { idx, (mode, label, desc) ->
                        if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onChange(settings.copy(themeMode = mode)) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.themeMode == mode,
                                onClick = { onChange(settings.copy(themeMode = mode)) },
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.bodyLarge)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        if (secondaryPage == "学期与作息") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = termStartText,
                        onValueChange = { termStartText = it; dataMessage = ""; dataIsError = false },
                        label = { Text("第一周的周一（YYYY-MM-DD）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            termStartText = WeekCalc.mondayOf(LocalDate.now()).toString()
                        }) { Text("设为本周一") }
                        TextButton(onClick = {
                            termStartText = WeekCalc.mondayOf(LocalDate.now()).plusWeeks(1).toString()
                        }) { Text("设为下周一") }
                    }
                    HorizontalDivider()
                    SettingTapRow(
                        label = "当前教学周",
                        value = calibrationText.toIntOrNull()?.let { "第 $it 周" } ?: "按开学日计算",
                        onClick = {
                            val total = totalWeeksText.toIntOrNull()?.coerceIn(1, 60) ?: 20
                            wheelSetting = WheelSetting("当前教学周", (1..total).toList(), calibrationText.toIntOrNull() ?: 1, "周") {
                                calibrationText = it.toString()
                                calibrationEnabled = true
                            }
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            calibrationText = WeekCalc.teachingWeek(settings, LocalDate.now()).coerceAtLeast(1).toString()
                            calibrationEnabled = true
                        }) { Text("校准为本周") }
                        TextButton(onClick = {
                            calibrationText = ""
                            calibrationEnabled = false
                        }) { Text("恢复按开学日") }
                    }
                    HorizontalDivider()
                    SettingTapRow("总周数", "${totalWeeksText.toIntOrNull() ?: 20} 周") {
                        wheelSetting = WheelSetting("总周数", (1..60).toList(), totalWeeksText.toIntOrNull() ?: 20, "周") {
                            totalWeeksText = it.toString()
                        }
                    }
                    HorizontalDivider()
                    SettingTapRow("默认提前提醒", "${reminderText.toIntOrNull() ?: 20} 分钟") {
                        wheelSetting = WheelSetting("默认提前提醒", (0..1440 step 5).toList(), reminderText.toIntOrNull() ?: 20, "分钟") {
                            reminderText = it.toString()
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("上课强提醒", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "响铃 20 秒并震动，避免错过上课",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = strongReminderDraft, onCheckedChange = { strongReminderDraft = it })
                    }
                }
            }

            Spacer(Modifier.padding(top = 12.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("上课节次时间", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "点击起止时刻可调整各节作息",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    periodsDraft.forEachIndexed { index, period ->
                        if (index > 0) HorizontalDivider()
                        PeriodRow(
                            index = index,
                            start = period.first,
                            end = period.second,
                            onEditStart = { editingPeriod = index to true },
                            onEditEnd = { editingPeriod = index to false },
                        )
                    }
                }
            }
        }

        if (secondaryPage == "任务") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("每天早上播报", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "汇总今天要上的课与到点待办",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = scheduleDraft.digestEnabled,
                            onCheckedChange = { scheduleDraft = scheduleDraft.copy(digestEnabled = it) },
                        )
                    }
                    HorizontalDivider()
                    SettingTapRow("播报时间", clockText(scheduleDraft.digestMinute)) {
                        clockSetting = ClockSetting("播报时间", scheduleDraft.digestMinute, 0, 1439) {
                            scheduleDraft = scheduleDraft.copy(digestMinute = it)
                        }
                    }
                }
            }
        }

        if (secondaryPage == "学期与作息" || secondaryPage == "任务") {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val academicChanged = termStartText != settings.termStartDate ||
                        totalWeeksText != settings.totalWeeks.toString() ||
                        reminderText != settings.defaultReminderMinutes.toString() ||
                        calibrationText != initialCalibrationText || calibrationEnabled != (settings.manualWeek > 0) ||
                        periodsDraft != settings.periods.map { it.startLabel to it.endLabel }
                    val error = if (academicChanged) validateSettingsDraft(
                        termStartText, totalWeeksText, reminderText, calibrationText, calibrationEnabled, periodsDraft,
                    ) else null // 未配置学期也允许单独保存任务设置
                    if (error != null) {
                        dataMessage = error
                        dataIsError = true
                        return@Button
                    }
                    val totalWeeks = totalWeeksText.trim().toInt()
                    val calibrationChanged = calibrationEnabled &&
                        (settings.manualWeek <= 0 || calibrationText.trim() != initialCalibrationText)
                    val manualWeek = when {
                        !calibrationEnabled -> 0
                        calibrationChanged -> calibrationText.trim().toInt()
                        else -> settings.manualWeek
                    }
                    val next = settings.copy(
                        termStartDate = termStartText.trim(),
                        totalWeeks = totalWeeks,
                        defaultReminderMinutes = reminderText.trim().toInt(),
                        strongReminder = strongReminderDraft,
                        periods = if (academicChanged) periodsDraft.map {
                            PeriodTime(requireNotNull(parseStrictMinute(it.first)), requireNotNull(parseStrictMinute(it.second)))
                        } else settings.periods,
                        manualWeek = manualWeek,
                        manualWeekMonday = when {
                            manualWeek == 0 -> ""
                            calibrationChanged -> WeekCalc.mondayOf(LocalDate.now()).toString()
                            else -> settings.manualWeekMonday
                        },
                        digestEnabled = scheduleDraft.digestEnabled,
                        digestMinute = scheduleDraft.digestMinute,
                    )
                    onChange(next)
                    dataMessage = ""
                    dataIsError = false
                    Toast.makeText(context, "设置已保存", Toast.LENGTH_SHORT).show()
                }) { Text("保存设置") }
                OutlinedButton(onClick = {
                    termStartText = settings.termStartDate
                    totalWeeksText = settings.totalWeeks.toString()
                    reminderText = settings.defaultReminderMinutes.toString()
                    calibrationText = initialCalibrationText
                    calibrationEnabled = settings.manualWeek > 0
                    strongReminderDraft = settings.strongReminder
                    periodsDraft = settings.periods.map { it.startLabel to it.endLabel }
                    scheduleDraft = settings
                    dataMessage = "已取消本次修改"
                    dataIsError = false
                }) { Text("取消") }
            }
        }

        if (secondaryPage == "数据备份") {
            val backupPath = remember(dataMessage) { Store.get(context).externalBackupPath() }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("本地备份（planner.txt）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "包含全部课程、作息、设置与待办任务。换包或重装前导出到外部目录，重装后可一键恢复。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider()
                    Text(
                        if (backupPath != null) "已有备份：$backupPath" else "外部目录暂无备份文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val path = Store.get(context).exportToExternal()
                            dataIsError = path == null
                            dataMessage = path?.let { "已导出到：$it" } ?: "导出失败（外部存储不可用）"
                        }) { Text("导出备份") }
                        OutlinedButton(
                            onClick = { confirmRestore = true },
                            enabled = backupPath != null,
                        ) { Text("从备份恢复") }
                    }
                }
            }
        }

        if (secondaryPage == "提醒权限") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingTapRow(
                        label = "通知权限",
                        value = if (notificationsOn) "已开启" else "未开启（去开启）",
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            )
                        },
                    )
                    HorizontalDivider()
                    SettingTapRow(
                        label = "精确闹钟",
                        value = if (exactAlarmOn) "已允许" else "未允许（去开启）",
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                            .setData(Uri.fromParts("package", context.packageName, null))
                                    )
                                }
                            } else {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.fromParts("package", context.packageName, null))
                                )
                            }
                        },
                    )
                    HorizontalDivider()
                    SettingTapRow(
                        label = "后台省电策略",
                        value = if (ignoringBattery) "无限制" else "受限（去放行）",
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }.onFailure {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.fromParts("package", context.packageName, null))
                                )
                            }
                        },
                    )
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("系统闹钟通道", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "防止国产系统后台冻结截留提醒；开启后状态栏会显示闹钟图标",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.useAlarmClock,
                            onCheckedChange = { onChange(settings.copy(useAlarmClock = it)) },
                        )
                    }
                    HorizontalDivider()
                    Text(
                        "小米 / HyperOS 等系统建议在应用设置中开启「自启动」并把省电策略设为「无限制」，避免后台冻结截留闹钟。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onTestNotification) { Text("发一条测试通知") }
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.fromParts("package", context.packageName, null))
                    )
                }) { Text("应用系统设置") }
            }
        }
        if (dataMessage.isNotBlank()) {
            Text(
                dataMessage,
                color = if (dataIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("从备份恢复？") },
            text = { Text("将用外部备份文件覆盖当前课程、设置和待办任务。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    if (Store.get(context).importFromExternal()) {
                        onRestore?.invoke()
                        dataIsError = false
                        dataMessage = if (onRestore != null) "已从备份恢复，课程、设置和任务已同步"
                        else "备份已恢复，请重新打开应用刷新课程、设置和任务"
                        Toast.makeText(context, "备份已恢复", Toast.LENGTH_SHORT).show()
                    } else {
                        dataIsError = true
                        dataMessage = "外部目录里没有备份文件"
                    }
                }) { Text("恢复") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = false }) { Text("取消") }
            },
        )
    }

    wheelSetting?.let { setting ->
        NumberWheelDialog(setting = setting, onDismiss = { wheelSetting = null })
    }
    clockSetting?.let { setting ->
        ClockWheelDialog(setting = setting, onDismiss = { clockSetting = null })
    }
    editingPeriod?.let { (index, editStart) ->
        val period = periodsDraft[index]
        WheelTimeDialog(
            initial = if (editStart) period.first else period.second,
            onDismiss = { editingPeriod = null },
            onConfirm = { selected ->
                periodsDraft = periodsDraft.toMutableList().also {
                    it[index] = if (editStart) selected to period.second else period.first to selected
                }
                editingPeriod = null
            },
        )
    }
}

@Composable
private fun SettingsHeader(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = if (showBack) 0.dp else 4.dp),
        )
        actions()
    }
}

private fun Modifier.swipeRightToBack(enabled: Boolean = true, onBack: () -> Unit): Modifier {
    if (!enabled) return this
    return pointerInput(onBack) {
        var dragDistance = 0f
        detectHorizontalDragGestures(
            onDragStart = { dragDistance = 0f },
            onHorizontalDrag = { change, amount ->
                if (amount > 0f || dragDistance > 0f) {
                    dragDistance = (dragDistance + amount).coerceAtLeast(0f)
                    change.consume()
                }
            },
            onDragEnd = {
                if (dragDistance >= 96.dp.toPx()) onBack()
                dragDistance = 0f
            },
            onDragCancel = { dragDistance = 0f },
        )
    }
}

@Composable
private fun PeriodRow(index: Int, start: String, end: String, onEditStart: () -> Unit, onEditEnd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("第 ${index + 1} 节", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium)
        Surface(
            tonalElevation = 2.dp,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            modifier = Modifier.weight(1f).clickable(onClick = onEditStart),
        ) {
            Text(start, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        }
        Text("–", modifier = Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            tonalElevation = 2.dp,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            modifier = Modifier.weight(1f).clickable(onClick = onEditEnd),
        ) {
            Text(end, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun SettingTapRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun validateSettingsDraft(
    termStart: String,
    totalWeeks: String,
    reminder: String,
    calibration: String,
    calibrationEnabled: Boolean,
    periods: List<Pair<String, String>>,
): String? {
    val total = parseStrictInteger(totalWeeks) // 保留原文，拒绝空白、符号和混入的字符
    val reminderMinutes = parseStrictInteger(reminder)
    val calibrationWeek = parseStrictInteger(calibration)
    if (!(calibrationEnabled && termStart.isBlank()) &&
        (!Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(termStart.trim()) || WeekCalc.parseDate(termStart.trim()) == null)) {
        return "第一周日期必须是有效的 yyyy-MM-dd"
    }
    if (total == null) return "总周数必须填写数字"
    if (total !in 1..60) return "总周数必须在 1～60 之间"
    if (reminderMinutes == null) return "默认提前提醒必须填写数字"
    if (reminderMinutes !in 0..1440) return "默认提前提醒必须在 0～1440 分钟之间"
    if (calibrationEnabled) {
        if (calibrationWeek == null) return "校准周不能为空且必须填写数字；取消校准请点恢复按开学日"
        if (calibrationWeek !in 1..total) return "校准周必须在 1～总周数之间"
    }
    periods.forEachIndexed { index, (start, end) ->
        val startMinute = parseStrictMinute(start) ?: return "第 ${index + 1} 节开始时间无效"
        val endMinute = parseStrictMinute(end) ?: return "第 ${index + 1} 节结束时间无效"
        if (endMinute <= startMinute) return "第 ${index + 1} 节必须满足结束时间晚于开始时间"
    }
    return null
}

private fun parseStrictInteger(text: String): Int? =
    text.trim().takeIf { Regex("[0-9]+").matches(it) }?.toIntOrNull()

private fun parseStrictMinute(text: String): Int? {
    val match = Regex("^(\\d{1,2})[:：](\\d{2})$").matchEntire(text.trim()) ?: return null
    val hour = match.groupValues[1].toIntOrNull() ?: return null
    val minute = match.groupValues[2].toIntOrNull() ?: return null
    return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
}

private fun clockText(minute: Int): String {
    if (minute == 1440) return "24:00"
    val m = ((minute % 1440) + 1440) % 1440
    return "%02d:%02d".format(m / 60, m % 60)
}

private data class WheelSetting(
    val title: String,
    val values: List<Int>,
    val selected: Int,
    val suffix: String,
    val onSelect: (Int) -> Unit,
)

private data class ClockSetting(
    val title: String,
    val selected: Int,
    val first: Int,
    val last: Int,
    val onSelect: (Int) -> Unit,
)

@Composable
private fun ClockWheelDialog(setting: ClockSetting, onDismiss: () -> Unit) {
    ClockTimeDialog(
        title = setting.title,
        initial = setting.selected,
        range = setting.first..setting.last,
        onDismiss = onDismiss,
        onConfirm = { setting.onSelect(it); onDismiss() },
    )
}

@Composable
private fun NumberWheelDialog(setting: WheelSetting, onDismiss: () -> Unit) {
    var selected by remember(setting) { mutableIntStateOf(setting.selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(setting.title) },
        text = {
            NumberWheel(
                values = setting.values,
                selected = selected,
                suffix = setting.suffix,
                modifier = Modifier.fillMaxWidth(),
                onSelect = { selected = it },
            )
        },
        confirmButton = {
            TextButton(onClick = { setting.onSelect(selected); onDismiss() }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

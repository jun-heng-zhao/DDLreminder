package com.balance.deadlinereminder.ui

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.PeriodTime
import com.balance.deadlinereminder.data.defaultPeriods
import com.balance.deadlinereminder.ocr.ParsedCourse
import java.time.LocalDate
import java.util.UUID

/**
 * OCR 核对页的纯逻辑：识别结果怎么合成最终写入的数据。
 * 只做纯计算，不碰 Android API，方便 JVM 单测。
 */
object ImportApply {

    /**
     * 稀疏作息按节次对位合并：parsed[i] 就是第 i+1 节，null 表示没读到、保留 current 原值。
     * 识别缺了哪一节就空着哪一节，不许把后面的节次往前挪。
     * 超出当前列表的节次先用默认作息补位；默认作息也没有的节次不猜，宁可不写。
     */
    fun mergePeriods(current: List<PeriodTime>, parsed: List<PeriodTime?>): List<PeriodTime> {
        val merged = current.toMutableList()
        parsed.forEachIndexed { index, period ->
            if (period == null) return@forEachIndexed
            while (merged.size <= index) {
                val filler = defaultPeriods().getOrNull(merged.size) ?: break
                merged += filler
            }
            if (index < merged.size) merged[index] = period
        }
        return merged
    }

    /** 校历结果合成新设置：只覆盖读到的字段，读不到的保留原值；应用即改回按开学日算周次。 */
    fun applyCalendar(settings: AppSettings, firstMonday: String?, totalWeeks: Int?): AppSettings =
        settings.copy(
            termStartDate = firstMonday ?: settings.termStartDate,
            totalWeeks = totalWeeks ?: settings.totalWeeks,
            manualWeek = 0,
            manualWeekMonday = "",
        )

    /** 应用前预览：开学周一与教学周数的前后对比，加上最终覆盖的日期范围。全部没读到时为空。 */
    fun calendarPreview(settings: AppSettings, firstMonday: String?, totalWeeks: Int?): List<String> {
        if (firstMonday == null && totalWeeks == null) return emptyList()
        return buildList {
            if (firstMonday != null) {
                val oldText = settings.termStartDate.ifBlank { "未设置" }
                add("第一周周一：$oldText → $firstMonday")
            }
            if (totalWeeks != null) add("教学周数：${settings.totalWeeks} → $totalWeeks")
            val start = runCatching { LocalDate.parse(firstMonday ?: settings.termStartDate) }.getOrNull()
            val weeks = totalWeeks ?: settings.totalWeeks
            if (start != null && weeks > 0) {
                val end = start.plusWeeks(weeks.toLong()).minusDays(1)
                add("课表覆盖 $start 至 $end")
            }
        }
    }

    /** 识别草稿转正式课程：id 与颜色在这里定好，导入回调拿到的就是最终形态。 */
    fun toCourse(parsed: ParsedCourse): Course = Course(
        id = UUID.randomUUID().toString(),
        name = parsed.name,
        location = parsed.location,
        teacher = parsed.teacher,
        dayOfWeek = parsed.dayOfWeek,
        startPeriod = parsed.period,
        endPeriod = parsed.endPeriod,
        startWeek = parsed.startWeek,
        endWeek = parsed.endWeek,
        parity = parsed.parity,
        reminderMinutes = -1,
        colorIndex = (parsed.dayOfWeek + parsed.period).mod(8),
        weekSpec = parsed.weekSpec,
    )
}

// 文件标题：基于课表与法定调休的纯 Kotlin 空闲窗口与 DDL 可行性核验引擎
package com.balance.deadlinereminder.domain

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.DayOverride
import com.balance.deadlinereminder.data.Task
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** 某段时间内的一块课表或待办占用区间。 */
data class BusyBlock(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val title: String,
    val location: String = "",
)

/** 某天扣除课程后可供安排学习或完成 DDL 的空闲窗口。 */
data class FreeSlot(
    val date: LocalDate,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val durationMinutes: Int,
)

/** AI 提出的新增/修改任务前，本地日程规则返回的冲突与负载核验结果。 */
data class FeasibilityReport(
    val feasible: Boolean,
    val warnings: List<String>,
    val overlappingCourses: List<Occurrence>,
    val dayOverride: DayOverride?,
    val sameDayPendingCount: Int,
    val suggestedFreeSlots: List<FreeSlot>,
    val recommendedReminderAt: LocalDateTime?,
)

/**
 * 纯 Kotlin 空档与冲突核验引擎：
 * 把课表、单双周、不规则周次与法定节假日调休换算成具体可用空档，
 * 为外部 AI 助手提供确定性的本地时间约束依据。
 */
object FreeSlotEngine {

    private const val DEFAULT_DAY_START_HOUR = 8   // 默认可安排学习起点：08:00
    private const val DEFAULT_DAY_END_HOUR = 22    // 默认可安排学习终点：22:30
    private const val DEFAULT_DAY_END_MINUTE = 30
    private const val CONGESTION_THRESHOLD = 3     // 同日未完成待办达到 3 条时给出拥挤提示

    /** 计算从 [startDate] 起连续 [days] 天内每日的空闲时段（默认排除正在进行的课程并受 08:00–22:30 窗口限制）。 */
    fun findFreeSlots(
        courses: List<Course>,
        settings: AppSettings,
        startDate: LocalDate,
        days: Int,
        minMinutes: Int = 30,
        now: LocalDateTime = LocalDateTime.now(),
        dayStart: LocalTime = LocalTime.of(DEFAULT_DAY_START_HOUR, 0),
        dayEnd: LocalTime = LocalTime.of(DEFAULT_DAY_END_HOUR, DEFAULT_DAY_END_MINUTE),
    ): List<FreeSlot> {
        val safeDays = days.coerceIn(1, 30)
        val safeMin = minMinutes.coerceAtLeast(1)
        val out = mutableListOf<FreeSlot>()

        for (offset in 0 until safeDays) {
            val date = startDate.plusDays(offset.toLong())
            // 若该日为待安排的调休上班日，课程未知时仍按当前已排课程扣除，但调用方可结合 dayOverride 提示用户
            var cursor = LocalDateTime.of(date, dayStart)
            val windowEnd = LocalDateTime.of(date, dayEnd)
            if (date == now.toLocalDate() && now.isAfter(cursor)) {
                cursor = now.truncatedTo(ChronoUnit.MINUTES)
            }
            if (!cursor.isBefore(windowEnd)) continue

            val busy = mergeBusyBlocks(
                WeekCalc.coursesOn(settings, courses, date).map { occ ->
                    BusyBlock(occ.start, occ.end, occ.course.name, occ.course.location)
                }
            )

            for (block in busy) {
                if (!block.end.isAfter(cursor)) continue
                if (!block.start.isBefore(windowEnd)) break
                val gapEnd = if (block.start.isBefore(windowEnd)) block.start else windowEnd
                val minutes = ChronoUnit.MINUTES.between(cursor, gapEnd).toInt()
                if (minutes >= safeMin) {
                    out += FreeSlot(date, cursor, gapEnd, minutes)
                }
                if (block.end.isAfter(cursor)) {
                    cursor = block.end
                }
            }

            if (cursor.isBefore(windowEnd)) {
                val tailMinutes = ChronoUnit.MINUTES.between(cursor, windowEnd).toInt()
                if (tailMinutes >= safeMin) {
                    out += FreeSlot(date, cursor, windowEnd, tailMinutes)
                }
            }
        }
        return out
    }

    /** 合并同一天重叠或首尾相接的忙碌时段，避免碎片化切分空档。 */
    internal fun mergeBusyBlocks(blocks: List<BusyBlock>): List<BusyBlock> {
        if (blocks.isEmpty()) return emptyList()
        val sorted = blocks.sortedBy { it.start }
        val merged = mutableListOf(sorted.first())
        for (idx in 1 until sorted.size) {
            val current = sorted[idx]
            val last = merged.last()
            if (!current.start.isAfter(last.end)) {
                val newEnd = if (current.end.isAfter(last.end)) current.end else last.end
                merged[merged.lastIndex] = last.copy(end = newEnd)
            } else {
                merged += current
            }
        }
        return merged
    }

    /**
     * 核验拟新建或调整的 DDL / 提醒时刻与本地课表、调休及现有待办的冲突情况，
     * 并推荐可用的空闲窗口与提醒时刻。
     */
    fun checkTaskFeasibility(
        courses: List<Course>,
        settings: AppSettings,
        tasks: List<Task>,
        proposedDeadline: LocalDateTime?,
        proposedReminderAt: LocalDateTime?,
        now: LocalDateTime = LocalDateTime.now(),
    ): FeasibilityReport {
        val warnings = mutableListOf<String>()
        val targetDate = (proposedDeadline ?: proposedReminderAt)?.toLocalDate() ?: now.toLocalDate()
        val override = WeekCalc.overrideOf(settings, targetDate)
        val dayCourses = WeekCalc.coursesOn(settings, courses, targetDate)
        val overlaps = mutableListOf<Occurrence>()

        // 1. 校验截止或提醒时刻是否已过期
        if (proposedDeadline != null && proposedDeadline.isBefore(now)) {
            warnings += "截止时间早于当前时刻"
        }
        val effectiveRemind = proposedReminderAt ?: proposedDeadline?.minusDays(1)
        if (effectiveRemind != null && effectiveRemind.isBefore(now)) {
            warnings += "有效提醒时刻早于当前时刻，将不会注册系统闹钟"
        }

        // 2. 检查是否撞上当天正在上的课程
        val checkPoints = listOfNotNull(proposedDeadline, effectiveRemind).distinct()
        dayCourses.forEach { occ ->
            val hits = checkPoints.any { pt -> !pt.isBefore(occ.start) && pt.isBefore(occ.end) }
            if (hits) overlaps += occ
        }
        if (overlaps.isNotEmpty()) {
            val names = overlaps.joinToString("、") { it.course.name }
            warnings += "目标时刻与课程「$names」上课时间重叠"
        }

        // 3. 检查当天是否法定放假或调休待安排
        if (override != null) {
            when (override.kind) {
                DayKind.HOLIDAY -> warnings += "目标日期为放假日（${override.note.ifBlank { "法定放假" }}）"
                DayKind.SWAP -> if (override.swapToDayOfWeek !in 1..7) {
                    warnings += "目标日期为调休待安排日，课表尚未指派"
                } else {
                    warnings += "目标日期为调休上课日（${override.note}）"
                }
                DayKind.NORMAL -> Unit
            }
        }

        // 4. 统计同日待办拥挤度
        val sameDayCount = tasks.count { task ->
            !task.done && !task.daily && task.deadlineTime?.toLocalDate() == targetDate
        }
        if (sameDayCount >= CONGESTION_THRESHOLD) {
            warnings += "当天已有 $sameDayCount 项未完成 DDL，注意任务堆积"
        }

        // 5. 生成从当前起到截止日的推荐空闲窗口（最多 3 天，至少 45 分钟）
        val horizonDays = if (proposedDeadline != null) {
            ChronoUnit.DAYS.between(now.toLocalDate(), proposedDeadline.toLocalDate()).toInt().coerceIn(0, 7) + 1
        } else {
            3
        }
        val freeSlots = findFreeSlots(
            courses = courses,
            settings = settings,
            startDate = now.toLocalDate(),
            days = horizonDays,
            minMinutes = 45,
            now = now,
        ).filter { slot ->
            proposedDeadline == null || !slot.start.isAfter(proposedDeadline)
        }

        val recommendedRemind = pickRecommendedReminder(effectiveRemind, freeSlots, proposedDeadline, now)
        val hardInvalid = proposedDeadline != null && proposedDeadline.isBefore(now)

        return FeasibilityReport(
            feasible = !hardInvalid,
            warnings = warnings,
            overlappingCourses = overlaps,
            dayOverride = override,
            sameDayPendingCount = sameDayCount,
            suggestedFreeSlots = freeSlots.take(8),
            recommendedReminderAt = recommendedRemind,
        )
    }

    private fun pickRecommendedReminder(
        currentEffective: LocalDateTime?,
        freeSlots: List<FreeSlot>,
        deadline: LocalDateTime?,
        now: LocalDateTime,
    ): LocalDateTime? {
        if (currentEffective != null && currentEffective.isAfter(now)) return currentEffective
        val firstValidSlot = freeSlots.firstOrNull { slot ->
            slot.start.isAfter(now) && (deadline == null || slot.start.isBefore(deadline))
        }
        return firstValidSlot?.start ?: deadline?.minusHours(3)?.takeIf { it.isAfter(now) }
    }
}

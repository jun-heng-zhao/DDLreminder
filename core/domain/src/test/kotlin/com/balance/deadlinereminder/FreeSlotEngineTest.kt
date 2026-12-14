// 文件标题：验证 FreeSlotEngine 课表空档推演、法定调休适配与 DDL 冲突核验测试
package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.DayOverride
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.domain.FreeSlotEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class FreeSlotEngineTest {

    private val settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20)

    private val morningClass = Course(
        id = "c1",
        name = "移动软件开发",
        location = "E3-201",
        dayOfWeek = 1, // 周一 08:00-09:40（1-2 节）
        startPeriod = 1,
        endPeriod = 2,
        startWeek = 1,
        endWeek = 16,
    )

    private val afternoonClass = Course(
        id = "c2",
        name = "数据库原理",
        location = "E4-102",
        dayOfWeek = 1, // 周一 14:30-16:10（6-7 节）
        startPeriod = 6,
        endPeriod = 7,
        startWeek = 1,
        endWeek = 16,
    )

    @Test
    fun `扣除周一上下午课程后准确返回午间与晚间空闲窗口`() {
        val monday = LocalDate.parse("2026-09-07")
        val now = LocalDateTime.parse("2026-09-07T07:30")

        val slots = FreeSlotEngine.findFreeSlots(
            courses = listOf(morningClass, afternoonClass),
            settings = settings,
            startDate = monday,
            days = 1,
            minMinutes = 30,
            now = now,
        )

        assertEquals(2, slots.size)
        assertEquals(LocalDateTime.parse("2026-09-07T09:40"), slots[0].start)
        assertEquals(LocalDateTime.parse("2026-09-07T14:30"), slots[0].end)
        assertEquals(290, slots[0].durationMinutes)
        assertEquals(LocalDateTime.parse("2026-09-07T16:10"), slots[1].start)
        assertEquals(LocalDateTime.parse("2026-09-07T22:30"), slots[1].end)
        assertEquals(380, slots[1].durationMinutes)
    }

    @Test
    fun `当天已过去的早晨时段不会作为空闲窗口推荐`() {
        val monday = LocalDate.parse("2026-09-07")
        val now = LocalDateTime.parse("2026-09-07T15:00")

        val slots = FreeSlotEngine.findFreeSlots(
            courses = listOf(morningClass, afternoonClass),
            settings = settings,
            startDate = monday,
            days = 1,
            minMinutes = 30,
            now = now,
        )

        assertEquals(1, slots.size)
        assertEquals(LocalDateTime.parse("2026-09-07T16:10"), slots[0].start)
        assertEquals(LocalDateTime.parse("2026-09-07T22:30"), slots[0].end)
    }

    @Test
    fun `放假日全天释放空档且调休日按借用星期扣除课程`() {
        val wednesdayHoliday = LocalDate.parse("2026-09-09")
        val saturdaySwap = LocalDate.parse("2026-09-12")
        val customSettings = settings.copy(
            overrides = listOf(
                DayOverride(date = wednesdayHoliday.toString(), kind = DayKind.HOLIDAY, note = "放假"),
                DayOverride(date = saturdaySwap.toString(), kind = DayKind.SWAP, swapToDayOfWeek = 1, note = "补周一课"),
            ),
        )
        val wednesdayCourse = morningClass.copy(id = "c3", name = "高等数学", dayOfWeek = 3)

        val holidaySlots = FreeSlotEngine.findFreeSlots(
            courses = listOf(wednesdayCourse),
            settings = customSettings,
            startDate = wednesdayHoliday,
            days = 1,
            now = LocalDateTime.parse("2026-09-09T07:00"),
        )
        assertEquals(1, holidaySlots.size)
        assertEquals(870, holidaySlots[0].durationMinutes) // 08:00-22:30 整天可用

        val swapSlots = FreeSlotEngine.findFreeSlots(
            courses = listOf(morningClass),
            settings = customSettings,
            startDate = saturdaySwap,
            days = 1,
            now = LocalDateTime.parse("2026-09-12T07:00"),
        )
        assertEquals(1, swapSlots.size)
        assertEquals(LocalDateTime.parse("2026-09-12T09:40"), swapSlots[0].start)
    }

    @Test
    fun `拟定提醒落入上课时段且同日任务拥挤时返回明确冲突告警与建议空档`() {
        val now = LocalDateTime.parse("2026-09-07T07:00")
        val existingTasks = (1..3).map { idx ->
            Task(id = "t$idx", title = "任务$idx", deadline = "2026-09-07T20:00")
        }

        val report = FreeSlotEngine.checkTaskFeasibility(
            courses = listOf(morningClass, afternoonClass),
            settings = settings,
            tasks = existingTasks,
            proposedDeadline = LocalDateTime.parse("2026-09-07T23:59"),
            proposedReminderAt = LocalDateTime.parse("2026-09-07T08:30"),
            now = now,
        )

        assertTrue(report.feasible)
        assertEquals(1, report.overlappingCourses.size)
        assertEquals("移动软件开发", report.overlappingCourses.single().course.name)
        assertEquals(3, report.sameDayPendingCount)
        assertTrue(report.warnings.any { it.contains("移动软件开发") })
        assertTrue(report.warnings.any { it.contains("拥挤") || it.contains("堆积") })
        assertTrue(report.suggestedFreeSlots.isNotEmpty())
    }

    @Test
    fun `截止时间早于当前时刻时判定为不可行`() {
        val now = LocalDateTime.parse("2026-09-07T12:00")
        val report = FreeSlotEngine.checkTaskFeasibility(
            courses = emptyList(),
            settings = settings,
            tasks = emptyList(),
            proposedDeadline = LocalDateTime.parse("2026-09-07T10:00"),
            proposedReminderAt = null,
            now = now,
        )

        assertFalse(report.feasible)
        assertTrue(report.warnings.any { it.contains("早于当前时刻") })
    }
}

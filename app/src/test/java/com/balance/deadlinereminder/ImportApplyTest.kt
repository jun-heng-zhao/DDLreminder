package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.PeriodTime
import com.balance.deadlinereminder.data.WeekParity
import com.balance.deadlinereminder.ocr.ParsedCourse
import com.balance.deadlinereminder.ui.ImportApply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OCR 核对页的纯逻辑测试：识别结果怎么合成最终写入的数据。 */
class ImportApplyTest {

    private fun period(h: Int, m: Int) = PeriodTime(h * 60, h * 60 + m)

    @Test
    fun `稀疏作息按节次对位，null 保留原值，不整体偏移`() {
        val current = listOf(period(8, 45), period(8, 55), period(10, 0))
        val parsed = listOf(null, period(9, 0), null)

        val merged = ImportApply.mergePeriods(current, parsed)

        // 第 1、3 节没读到，必须还是原来的值，识别到的第 2 节不许挤掉别的节次
        assertEquals(period(8, 45), merged[0])
        assertEquals(period(9, 0), merged[1])
        assertEquals(period(10, 0), merged[2])
    }

    @Test
    fun `识别出的节数超过现有列表时向后扩展`() {
        val current = listOf(period(8, 45))
        val parsed = listOf(period(8, 45), null, period(10, 0))

        val merged = ImportApply.mergePeriods(current, parsed)

        assertEquals(3, merged.size)
        assertEquals(period(10, 0), merged[2])
    }

    @Test
    fun `识别结果比现有列表短时，尾部原样保留`() {
        val current = listOf(period(8, 45), period(10, 0), period(14, 30))
        val parsed = listOf(period(8, 45))

        val merged = ImportApply.mergePeriods(current, parsed)

        assertEquals(current, merged)
    }

    @Test
    fun `校历只覆盖读到的字段，其余保留`() {
        val settings = AppSettings(
            termStartDate = "2026-09-07",
            totalWeeks = 20,
            manualWeek = 3,
            manualWeekMonday = "2026-10-12",
        )

        val applied = ImportApply.applyCalendar(settings, "2026-09-14", null)

        assertEquals("2026-09-14", applied.termStartDate)
        assertEquals(20, applied.totalWeeks)
    }

    @Test
    fun `应用校历会清除手动周次校准`() {
        val settings = AppSettings(
            termStartDate = "2026-09-07",
            manualWeek = 3,
            manualWeekMonday = "2026-10-12",
        )

        val applied = ImportApply.applyCalendar(settings, "2026-09-14", 18)

        assertEquals(0, applied.manualWeek)
        assertEquals("", applied.manualWeekMonday)
    }

    @Test
    fun `校历预览给出开学日与周数的前后对比`() {
        val settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20)

        val preview = ImportApply.calendarPreview(settings, "2026-09-14", 18)

        assertTrue(preview.any { it.contains("2026-09-07") && it.contains("2026-09-14") })
        assertTrue(preview.any { it.contains("20") && it.contains("18") })
    }

    @Test
    fun `预览给出教学周覆盖范围`() {
        val settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20)

        val preview = ImportApply.calendarPreview(settings, "2026-09-14", 18)

        // 18 周从 2026-09-14 周一起，到第 18 周周日 2027-01-17 止
        assertTrue(preview.any { it.contains("2026-09-14") && it.contains("2027-01-17") })
    }

    @Test
    fun `校历什么都没读到时预览为空`() {
        val settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20)

        assertTrue(ImportApply.calendarPreview(settings, null, null).isEmpty())
    }

    @Test
    fun `只读到周数时用现有开学日给出覆盖范围`() {
        val settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20)

        val preview = ImportApply.calendarPreview(settings, null, 16)

        // 只改周数不动开学日：仍应给出最终的覆盖范围
        assertEquals(2, preview.size)
        assertTrue(preview[0].contains("16"))
        assertTrue(preview[1].contains("2026-09-07"))
    }

    @Test
    fun `识别草稿映射成课程，字段不丢失`() {
        val parsed = ParsedCourse(
            dayOfWeek = 3,
            period = 1,
            endPeriod = 2,
            name = "数据结构",
            location = "教三201",
            teacher = "王老师",
            startWeek = 1,
            endWeek = 16,
            parity = WeekParity.ODD,
            rawText = "数据结构 教三201",
            confidence = 0.9f,
            weekSpec = "1-16",
        )

        val course: Course = ImportApply.toCourse(parsed)

        assertEquals("数据结构", course.name)
        assertEquals("教三201", course.location)
        assertEquals("王老师", course.teacher)
        assertEquals(3, course.dayOfWeek)
        assertEquals(1, course.startPeriod)
        assertEquals(2, course.endPeriod)
        assertEquals(1, course.startWeek)
        assertEquals(16, course.endWeek)
        assertEquals(WeekParity.ODD, course.parity)
        assertEquals("1-16", course.weekSpec)
        assertFalse(course.id.isBlank())
    }
}

package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.BuiltInHolidays
import com.balance.deadlinereminder.data.DayKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 内置 2026 节假日：设置→课表的一键导入数据源，条数与调休标记不能错。 */
class BuiltInHolidaysTest {

    @Test
    fun `全年共 33 天放假加 6 天补班`() {
        val entries = BuiltInHolidays.entriesBetween(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"))
        assertEquals(39, entries.size)
        assertEquals(33, entries.count { it.kind == DayKind.HOLIDAY })
        assertEquals(6, entries.count { it.kind == DayKind.SWAP })
    }

    @Test
    fun `补班日不带星期，留给用户在核对弹窗里安排`() {
        val entries = BuiltInHolidays.entriesBetween(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"))
        val swaps = entries.filter { it.kind == DayKind.SWAP }
        assertTrue(swaps.isNotEmpty())
        assertTrue(swaps.all { it.swapToDayOfWeek == 0 })
        assertEquals("国庆调休（周六上班）", swaps.last { it.date == "2026-10-10" }.note)
    }

    @Test
    fun `区间过滤只返回覆盖到的日期`() {
        val entries = BuiltInHolidays.entriesBetween(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-10"))
        assertEquals(8, entries.size)
        assertTrue(entries.take(7).all { it.kind == DayKind.HOLIDAY })
        assertEquals(DayKind.SWAP, entries.last().kind)
    }

    @Test
    fun `学期区间外不返回任何条目`() {
        val entries = BuiltInHolidays.entriesBetween(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"))
        assertTrue(entries.isEmpty())
    }
}

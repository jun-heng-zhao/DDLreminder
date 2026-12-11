package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Codec
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.PeriodTime
import com.balance.deadlinereminder.data.ScheduleData
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.domain.WeekCalc
import com.balance.deadlinereminder.remind.ReminderReceiver
import com.balance.deadlinereminder.remind.ReminderScheduler
import com.balance.deadlinereminder.ui.circularInitialIndex
import com.balance.deadlinereminder.ui.circularValueAt
import com.balance.deadlinereminder.ui.circularWheelCount
import com.balance.deadlinereminder.ui.taskRowMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class BugReproTest {

    @Test
    fun 每日播报包含未完成的每日待办且排除已完成的每日待办() {
        val date = LocalDate.parse("2026-12-11")
        val dailyTodo = Task(id = "d1", title = "背单词", daily = true, reminderAt = "19:00")
        val dailyDefault = Task(id = "d2", title = "喝水", daily = true)
        val dailyDone = Task(id = "d3", title = "早起", daily = true, done = true, completedOn = date.toString())

        val text = ReminderReceiver().digestText(
            AppSettings(),
            emptyList(),
            listOf(dailyTodo, dailyDefault, dailyDone),
            date,
        )

        assertTrue(text.contains("背单词"))
        assertTrue(text.contains("19:00"))
        assertTrue(text.contains("喝水"))
        assertFalse(text.contains("早起"))
    }

    @Test
    fun 闹钟提前数秒到达仍可触发不会静默丢弃() {
        val scheduled = LocalDateTime.parse("2026-12-11T19:00:00")
        val twoSecondsEarly = LocalDateTime.parse("2026-12-11T18:59:58")
        val tooEarly = LocalDateTime.parse("2026-12-11T18:59:00")

        assertTrue(ReminderReceiver.isWithinTriggerWindow(twoSecondsEarly, scheduled))
        assertFalse(ReminderReceiver.isWithinTriggerWindow(tooEarly, scheduled))
    }

    @Test
    fun 编解码保留正文中的回车符不会截断记录() {
        val task = Task(id = "t1", title = "测试", notes = "第一行\r\n第二行", reminderAt = "2026-12-12T09:00")
        val encoded = Codec.encode(ScheduleData(tasks = listOf(task)))
        val decoded = Codec.decode(encoded).tasks.single()

        assertEquals("第一行\r\n第二行", decoded.notes)
        assertEquals("2026-12-12T09:00", decoded.reminderAt)
    }

    @Test
    fun 节次结束时间为24点时不会回卷成零点() {
        val periods = listOf(PeriodTime(23 * 60, 1440))
        val settings = AppSettings(termStartDate = "2026-12-07", periods = periods)
        val course = Course(id = "c1", name = "夜课", dayOfWeek = 1, startPeriod = 1, endPeriod = 1)

        val occ = WeekCalc.occurrenceOn(course, LocalDate.parse("2026-12-07"), settings, LocalDate.parse("2026-12-07"))

        assertNotNull(occ)
        assertTrue(occ!!.end.isAfter(occ.start))
        assertEquals(LocalTime.of(23, 59), occ.end.toLocalTime())
    }

    @Test
    fun 今日待办状态文案显示倒计时过期与每日提醒() {
        val now = LocalDateTime.parse("2026-12-11T16:00")
        val upcoming = Task(id = "u1", title = "实验报告", deadline = "2026-12-11T18:30")
        val overdue = Task(id = "o1", title = "交作业", deadline = "2026-12-11T14:00")
        val daily = Task(id = "d1", title = "背单词", daily = true, reminderAt = "21:00")
        val plain = Task(id = "p1", title = "随手记")

        val (upText, upOverdue) = taskRowMeta(upcoming, now)
        assertTrue(upText.contains("还剩 2 小时 30 分钟"))
        assertFalse(upOverdue)

        val (ovText, ovOverdue) = taskRowMeta(overdue, now)
        assertTrue(ovText.contains("已过期 2 小时"))
        assertTrue(ovOverdue)

        val (dyText, dyOverdue) = taskRowMeta(daily, now)
        assertEquals("每日 · 21:00 提醒", dyText)
        assertFalse(dyOverdue)

        val (plText, plOverdue) = taskRowMeta(plain, now)
        assertEquals("", plText)
        assertFalse(plOverdue)
    }

    @Test
    fun 循环滚轮索引在跨零点与尾部时无缝回绕() {
        val hours = (0..23).toList()
        val count = circularWheelCount(hours.size, cycles = 100)
        val start = circularInitialIndex(hours, 0, cycles = 100)

        assertEquals(2400, count)
        assertEquals(0, circularValueAt(hours, start))
        assertEquals(23, circularValueAt(hours, start - 1))
        assertEquals(0, circularValueAt(hours, start + 24))
        assertEquals(1, circularWheelCount(1, cycles = 100))
    }

    @Test
    fun 仅用户提醒在开启且具备精确权限时走系统闹钟通道() {
        assertTrue(ReminderScheduler.shouldUseAlarmClock(ReminderScheduler.ACTION_DEADLINE, useAlarmClock = true, exactAllowed = true))
        assertTrue(ReminderScheduler.shouldUseAlarmClock(ReminderScheduler.ACTION_CLASS, useAlarmClock = true, exactAllowed = true))
        assertFalse(ReminderScheduler.shouldUseAlarmClock(ReminderScheduler.ACTION_TASK_REFRESH, useAlarmClock = true, exactAllowed = true))
        assertFalse(ReminderScheduler.shouldUseAlarmClock(ReminderScheduler.ACTION_DEADLINE, useAlarmClock = false, exactAllowed = true))
        assertFalse(ReminderScheduler.shouldUseAlarmClock(ReminderScheduler.ACTION_DEADLINE, useAlarmClock = true, exactAllowed = false))
    }
}

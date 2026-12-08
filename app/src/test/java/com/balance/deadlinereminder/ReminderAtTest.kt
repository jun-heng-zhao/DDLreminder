package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/** 提醒时刻规则：手填时刻是唯一提醒；没填才回退到截止前一天；两者都没有则不提醒。 */
class ReminderAtTest {

    @Test
    fun `没手填提醒时回退到截止前一天同一时刻`() {
        val task = Task(id = "t1", title = "写报告", deadline = "2026-12-20T23:59")
        assertEquals(LocalDateTime.parse("2026-12-19T23:59"), task.effectiveReminderAt)
    }

    @Test
    fun `手填提醒优先于截止前一天`() {
        val task = Task(id = "t2", title = "写报告", deadline = "2026-12-20T23:59", reminderAt = "2026-12-18T09:00")
        assertEquals(LocalDateTime.parse("2026-12-18T09:00"), task.effectiveReminderAt)
    }

    @Test
    fun `截止时间改晚后手填提醒保持原值`() {
        val task = Task(id = "t3", title = "写报告", deadline = "2026-12-25T23:59", reminderAt = "2026-12-18T09:00")
        assertEquals(LocalDateTime.parse("2026-12-18T09:00"), task.effectiveReminderAt)
    }

    @Test
    fun `手填提醒已过期也不回退到截止前一天`() {
        val task = Task(id = "t4", title = "写报告", deadline = "2026-12-20T23:59", reminderAt = "2026-12-01T09:00")
        assertEquals(LocalDateTime.parse("2026-12-01T09:00"), task.effectiveReminderAt)
    }

    @Test
    fun `没截止时间也没手填时不提醒`() {
        val task = Task(id = "t5", title = "长期任务", deadline = "")
        assertNull(task.effectiveReminderAt)
    }

    @Test
    fun `没截止时间但手填了提醒则按手填时刻提醒`() {
        val task = Task(id = "t6", title = "长期任务", deadline = "", reminderAt = "2026-12-10T08:00")
        assertEquals(LocalDateTime.parse("2026-12-10T08:00"), task.effectiveReminderAt)
    }
}

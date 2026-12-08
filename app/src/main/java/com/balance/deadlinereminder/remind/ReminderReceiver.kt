package com.balance.deadlinereminder.remind

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.Store
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.countdownLabel
import com.balance.deadlinereminder.data.deadlineLabel
import com.balance.deadlinereminder.data.parseDateTime
import com.balance.deadlinereminder.domain.WeekCalc
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 所有闹钟的落点。通知文字在**响的那一刻**才现算：
 * 用户中途加了任务、改了截止时间，提醒说的就是最新情况，不会念旧数据。
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val now = LocalDateTime.now()
        runCatching {
            when (intent.action) {
                ReminderScheduler.ACTION_CLASS -> onClass(context, intent)
                ReminderScheduler.ACTION_DEADLINE -> onDeadline(context, intent, now)
                ReminderScheduler.ACTION_DAILY -> onDaily(context, intent, now)
                ReminderScheduler.ACTION_DIGEST -> onDigest(context, intent, now)
                ReminderScheduler.ACTION_TASK_REFRESH -> Store.get(context).refreshDailyTasks(now)
            }
        }
        // 响过一次之后余下的安排都要重算
        runCatching { ReminderScheduler.reschedule(context) }
    }

    private fun onClass(context: Context, intent: Intent) {
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        val location = intent.getStringExtra(EXTRA_LOCATION).orEmpty()
        val startLabel = intent.getStringExtra(EXTRA_START).orEmpty()
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        val strong = intent.getBooleanExtra(EXTRA_STRONG, false)
        val courseId = intent.getStringExtra(EXTRA_COURSE_ID).orEmpty()
        val id = ("class:$courseId@$startLabel").let { ReminderScheduler.notificationId(it) }
        Notifier.showClass(context, id, name, location, startLabel, minutes, strong)
    }

    private fun onDeadline(context: Context, intent: Intent, now: LocalDateTime) {
        val taskId = intent.getStringExtra(TaskActionReceiver.EXTRA_TASK_ID) ?: return
        val store = Store.get(context)
        store.refreshDailyTasks(now)
        val task = store.tasks.firstOrNull { it.id == taskId } ?: return
        if (task.done) return
        val scheduledAt = parseDateTime(intent.getStringExtra(EXTRA_KEY).orEmpty()) ?: return
        if (task.effectiveReminderAt != scheduledAt || now.isBefore(scheduledAt)) return

        val title = "DDL 提醒：${task.title}"
        val text = buildString {
            task.deadlineTime?.let { deadline ->
                append(deadlineLabel(deadline))
                append(" · ").append(countdownLabel(deadline, now))
            }
        }
        Notifier.showDeadline(context, ReminderScheduler.notificationId("$taskId@remind"), taskId, title, text.ifBlank { "到设好的提醒时间了。" }, urgent = true)
    }

    private fun onDaily(context: Context, intent: Intent, now: LocalDateTime) {
        val taskId = intent.getStringExtra(TaskActionReceiver.EXTRA_TASK_ID) ?: return
        val store = Store.get(context)
        store.refreshDailyTasks(now)
        val task = store.tasks.firstOrNull { it.id == taskId } ?: return
        if (!task.daily || task.done) return
        val minute = task.dailyRemindMinute
        // 只在设定时刻之后响：提前不响；用户当天勾掉后（done=true）当天静音。
        if (now.toLocalTime().let { it.hour * 60 + it.minute } < minute) return
        Notifier.showDaily(context, ReminderScheduler.notificationId("$taskId@daily@" + now.toLocalDate()), taskId, task.title)
    }

    private fun onDigest(context: Context, intent: Intent, now: LocalDateTime) {
        val store = Store.get(context)
        store.refreshDailyTasks(now)
        val date = intent.getStringExtra(EXTRA_KEY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: now.toLocalDate()
        val text = digestText(store.settings, store.courses, store.tasks, date)
        Notifier.showDigest(context, ReminderScheduler.notificationId("digest:$date"), "今天要推进的事", text)
    }

    /** 每日播报正文：今天有哪些课、哪些待办到点，最多各报四条。 */
    fun digestText(settings: AppSettings, courses: List<Course>, tasks: List<Task>, date: LocalDate): String {
        fun clock(hour: Int, minute: Int) = "%02d:%02d".format(hour, minute)
        val classes = WeekCalc.coursesOn(settings, courses, date)
        val due = tasks.filterNot { it.done }.mapNotNull { task ->
            val time = task.deadlineTime ?: parseDateTime(task.reminderAt) ?: return@mapNotNull null
            if (time.toLocalDate() != date) return@mapNotNull null
            val kind = if (task.deadlineTime != null) "截止" else "提醒"
            time to "${task.title}（$kind）"
        }.sortedBy { it.first }

        return buildString {
            if (classes.isEmpty() && due.isEmpty()) {
                append("今天没课，待办也没有到点的，轻松一天。")
                return@buildString
            }
            classes.take(4).forEach { occ ->
                append("· ").append(clock(occ.start.hour, occ.start.minute)).append(' ').append(occ.course.name)
                if (occ.course.location.isNotBlank()) append(" @").append(occ.course.location)
                append("\n")
            }
            if (classes.size > 4) append("· 还有 ").append(classes.size - 4).append(" 节课\n")
            due.take(4).forEach { (time, label) ->
                append("· ").append(clock(time.hour, time.minute)).append(' ').append(label).append("\n")
            }
            if (due.size > 4) append("· 还有 ").append(due.size - 4).append(" 条待办\n")
        }.trim()
    }

    companion object {
        const val EXTRA_COURSE_ID = "courseId"
        const val EXTRA_NAME = "name"
        const val EXTRA_LOCATION = "location"
        const val EXTRA_START = "start"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_STRONG = "strong"
        const val EXTRA_KEY = "key"
    }
}

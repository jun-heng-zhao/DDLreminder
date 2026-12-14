package com.balance.deadlinereminder.remind

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.balance.deadlinereminder.MainActivity
import com.balance.deadlinereminder.data.Store
import com.balance.deadlinereminder.data.nextTaskRefreshAt
import com.balance.deadlinereminder.domain.PlannerRepository
import com.balance.deadlinereminder.domain.WeekCalc
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 把三类通知提醒与一类维护任务挂成 AlarmManager 精确闹钟，全部落在 ReminderReceiver 上：
 *
 * 1. **上课提醒** —— 跟课表走，课前 N 分钟。
 * 2. **DDL 提醒** —— 每个任务只有一个提醒点：手填时刻优先，没填按截止前一天。
 * 3. **每日待办提醒** —— 每日待办每天在设定时刻提醒，默认 19:00。
 * 4. **每日播报** —— 每天早上把今天的课程与待办播一次。
 * 4. **任务刷新** —— 每天凌晨 4 点切换任务日并重排，不发送通知。
 *
 * 排窗是未来 [HORIZON_DAYS] 天，每次响铃、开机、改数据都全部重排一次。
 * 不常驻后台，也不会因为手机重启漏提醒。
 */
object ReminderScheduler {

    const val ACTION_CLASS = "com.balance.deadlinereminder.REMIND_CLASS"
    const val ACTION_DEADLINE = "com.balance.deadlinereminder.REMIND_DEADLINE"
    const val ACTION_DAILY = "com.balance.deadlinereminder.REMIND_DAILY"
    const val ACTION_DIGEST = "com.balance.deadlinereminder.REMIND_DIGEST"
    const val ACTION_TASK_REFRESH = "com.balance.deadlinereminder.REFRESH_TASKS"

    private const val PREFS = "reminder_pending"
    private const val KEY_CODES = "codes"
    private const val HORIZON_DAYS = 8
    /** 闹钟总量上限：留出余量，但不想把 AlarmManager 塞爆。 */
    private const val MAX_ALARMS = 200
    private const val MIN_LEAD_MILLIS = 5_000L

    private data class Alarm(val code: Int, val atMillis: Long, val intent: Intent)

    fun reschedule(context: Context, repository: PlannerRepository = Store.get(context)) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        cancelAll(context)

        val now = LocalDateTime.now()
        repository.refreshDailyTasks(now)
        val nowMillis = System.currentTimeMillis()
        val settings = repository.settings
        val alarms = mutableListOf<Alarm>()
        val used = mutableSetOf<Int>()

        fun add(group: Int, key: String, at: LocalDateTime, intent: Intent) {
            val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            // 已经过点的提醒不补发：重排时连环弹一堆通知比漏提醒更糟
            if (millis <= nowMillis + MIN_LEAD_MILLIS) return
            var code = group * 7_919_999 xor (31 * key.hashCode())
            while (!used.add(code)) code++
            alarms += Alarm(code, millis, intent)
        }

        // 1. 上课提醒
        WeekCalc.upcoming(repository.courses, settings, now, HORIZON_DAYS).forEach { occ ->
            val lead = WeekCalc.reminderMinutes(occ.course, settings)
            add(
                group = 1,
                key = occ.course.id + "@" + occ.start.toLocalDate(),
                at = occ.start.minusMinutes(lead.toLong()),
                intent = classIntent(context, occ.course.id, occ.course.name, occ.course.location, occ.start, lead, settings.strongReminder),
            )
        }

        // 2. DDL 提醒：手填时刻是唯一提醒点，没填才用截止前一天；已过点的提醒不补发。
        repository.tasks.filter { !it.done && !it.daily }.forEach { task ->
            val remindAt = task.effectiveReminderAt ?: return@forEach
            add(3, task.id + "@remind", remindAt, deadlineIntent(context, task.id, remindAt))
        }

        // 3. 每日待办：每天在设定时刻各挂一条；当天已勾掉的由接收端静音。
        repository.tasks.filter { it.daily }.forEach { task ->
            val minute = task.dailyRemindMinute
            var date = now.toLocalDate()
            val horizon = now.plusDays(HORIZON_DAYS.toLong()).toLocalDate()
            while (!date.isAfter(horizon)) {
                add(4, task.id + "@daily@" + date, date.atTime(minute / 60, minute % 60), dailyIntent(context, task.id, date))
                date = date.plusDays(1)
            }
        }

        // 4. 每日播报
        if (settings.digestEnabled) {
            val horizon = now.plusDays(HORIZON_DAYS.toLong())
            var date = now.toLocalDate()
            while (date.isBefore(horizon.toLocalDate()) || date == horizon.toLocalDate()) {
                val at = date.atTime(settings.digestMinute / 60, settings.digestMinute % 60)
                add(7, date.toString(), at, digestIntent(context, date))
                date = date.plusDays(1)
            }
        }

        // 5. 每天凌晨 4 点切换任务日；即使没有其他提醒，也会重置每日任务并触发重排。
        add(
            group = 8,
            key = "task-refresh@${nextTaskRefreshAt(now)}",
            at = nextTaskRefreshAt(now),
            intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_TASK_REFRESH),
        )

        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        val showIntent = if (settings.useAlarmClock && exactAllowed) {
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else null
        val entries = mutableListOf<String>()
        val refreshAlarm = alarms.firstOrNull { it.intent.action == ACTION_TASK_REFRESH }
        val selectedAlarms = alarms
            .filterNot { it.intent.action == ACTION_TASK_REFRESH }
            .sortedBy { it.atMillis }
            .take(MAX_ALARMS - if (refreshAlarm == null) 0 else 1)
            .toMutableList()
            .apply { refreshAlarm?.let(::add) }
            .sortedBy { it.atMillis }
        selectedAlarms.forEach { alarm ->
            runCatching {
                val operation = pending(context, alarm, PendingIntent.FLAG_UPDATE_CURRENT)
                if (shouldUseAlarmClock(alarm.intent.action, settings.useAlarmClock, exactAllowed) && showIntent != null) {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.atMillis, showIntent), operation)
                } else if (exactAllowed) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.atMillis, operation)
                } else {
                    // 没拿到精确闹钟权限就退化成普通闹钟，宁可晚几分钟也不能不响
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alarm.atMillis, operation)
                }
                val actionIndex = ALL_ACTIONS.indexOf(alarm.intent.action)
                entries += if (actionIndex >= 0) "${alarm.code}:$actionIndex" else alarm.code.toString()
            }
        }
        saveCodeEntries(context, entries)
    }

    /** 04:00 静默维护任务不走系统闹钟图标通道，其余提醒按开关与权限决定。 */
    fun shouldUseAlarmClock(action: String?, useAlarmClock: Boolean, exactAllowed: Boolean): Boolean =
        useAlarmClock && exactAllowed && action != ACTION_TASK_REFRESH

    fun cancelAll(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        loadCodeEntries(context).forEach { entry ->
            val parts = entry.split(':')
            val code = parts.getOrNull(0)?.toIntOrNull() ?: return@forEach
            val actionIndex = parts.getOrNull(1)?.toIntOrNull()
            val actions = actionIndex?.let { ALL_ACTIONS.getOrNull(it) }?.let(::listOf) ?: ALL_ACTIONS
            actions.forEach { action ->
                val template = Intent(context, ReminderReceiver::class.java).setAction(action)
                val pi = PendingIntent.getBroadcast(context, code, template, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                if (pi != null) {
                    am.cancel(pi)
                    pi.cancel()
                }
            }
        }
        saveCodeEntries(context, emptyList())
    }

    private val ALL_ACTIONS = listOf(ACTION_CLASS, ACTION_DEADLINE, ACTION_DAILY, ACTION_DIGEST, ACTION_TASK_REFRESH)

    private fun pending(context: Context, alarm: Alarm, flags: Int): PendingIntent =
        PendingIntent.getBroadcast(context, alarm.code, alarm.intent, flags or PendingIntent.FLAG_IMMUTABLE)

    private fun classIntent(
        context: Context,
        courseId: String,
        name: String,
        location: String,
        start: LocalDateTime,
        minutes: Int,
        strong: Boolean,
    ) = Intent(context, ReminderReceiver::class.java).apply {
        action = ACTION_CLASS
        putExtra(ReminderReceiver.EXTRA_COURSE_ID, courseId)
        putExtra(ReminderReceiver.EXTRA_NAME, name)
        putExtra(ReminderReceiver.EXTRA_LOCATION, location)
        putExtra(ReminderReceiver.EXTRA_START, "%02d:%02d".format(start.hour, start.minute))
        putExtra(ReminderReceiver.EXTRA_MINUTES, minutes)
        putExtra(ReminderReceiver.EXTRA_STRONG, strong)
    }

    private fun deadlineIntent(context: Context, taskId: String, remindAt: LocalDateTime) =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_DEADLINE
            putExtra(TaskActionReceiver.EXTRA_TASK_ID, taskId)
            putExtra(ReminderReceiver.EXTRA_KEY, remindAt.toString())
        }

    private fun dailyIntent(context: Context, taskId: String, date: java.time.LocalDate) =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_DAILY
            putExtra(TaskActionReceiver.EXTRA_TASK_ID, taskId)
            putExtra(ReminderReceiver.EXTRA_KEY, date.toString())
        }

    private fun digestIntent(context: Context, date: java.time.LocalDate) =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_DIGEST
            putExtra(ReminderReceiver.EXTRA_KEY, date.toString())
        }

    private fun loadCodeEntries(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CODES, "")
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun saveCodeEntries(context: Context, entries: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CODES, entries.joinToString(","))
            .apply()
    }

    /** 通知 id：用稳定 key 算，同一个工作块重复提醒会覆盖而不是堆叠。 */
    fun notificationId(key: String): Int = key.hashCode() and 0x7fffffff
}

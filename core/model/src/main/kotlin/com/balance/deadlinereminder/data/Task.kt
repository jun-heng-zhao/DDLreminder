package com.balance.deadlinereminder.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 一条待办：要做什么（[title]）、正文（[notes]）、什么时候交（[deadline]）。
 *
 * 提醒时刻只有一个 [reminderAt]：手填优先，没填就按截止前一天同一时刻；
 * 每日任务每天重新出现，完成状态只对当天有效。
 */
data class Task(
    val id: String,
    val title: String,
    /** 关联的课程/科目，可空；留空就是纯私人事务。 */
    val courseName: String = "",
    /** 截止时间，格式 yyyy-MM-ddTHH:mm；空串表示还没填。 */
    val deadline: String = "",
    val notes: String = "",
    val done: Boolean = false,
    val createdAt: String = "",
    /** 每日任务每天重新出现，完成状态只对当天有效。 */
    val daily: Boolean = false,
    /** 每日任务最近一次完成日期，格式 yyyy-MM-dd。 */
    val completedOn: String = "",
    /** 手动指定的提醒时刻，格式 yyyy-MM-ddTHH:mm；空串表示没填，按截止前一天提醒。 */
    val reminderAt: String = "",
) {
    val deadlineTime: LocalDateTime? get() = parseDateTime(deadline)

    /** 每日待办的到点提醒时刻（当天第几分钟）；没手选默认 19:00。 */
    val dailyRemindMinute: Int get() = parseClockMinute(reminderAt) ?: 19 * 60

    /**
     * 实际提醒时刻：手填的优先，即使它已过期、或截止时间后来改过；没填才回退到
     * 截止前一天。截止时间与手填时刻都没有则为 null，表示不提醒。
     */
    val effectiveReminderAt: LocalDateTime?
        get() = parseDateTime(reminderAt) ?: deadlineTime?.minusDays(1)

    fun isOverdue(now: LocalDateTime): Boolean =
        !done && deadlineTime?.isBefore(now) == true
}

const val DATE_TIME_PATTERN = "yyyy-MM-dd'T'HH:mm"

/** "HH:mm" 转当天第几分钟；不是这个形状（空串或完整日期时间）返回 null。 */
fun parseClockMinute(value: String): Int? =
    value.takeIf { it.length == 5 }
        ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        ?.let { it.hour * 60 + it.minute }

private val DEADLINE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern(DATE_TIME_PATTERN)

fun formatDateTime(time: LocalDateTime): String = time.format(DEADLINE_FORMAT)

/** 解析 yyyy-MM-ddTHH:mm；也容忍只有日期（补 23:59）或只有 "yyyy-MM-dd HH:mm"。 */
fun parseDateTime(text: String): LocalDateTime? {
    val t = text.trim().replace(' ', 'T')
    if (t.isEmpty()) return null
    runCatching { return LocalDateTime.parse(t, DEADLINE_FORMAT) }
    runCatching { return LocalDateTime.parse(t) }
    runCatching { return LocalDate.parse(t).atTime(23, 59) }
    return null
}

/**
 * 距离截止还剩多久的人话描述。已过期返回"已过期 X"。
 * [now] 显式传入，方便单测固定时间。
 */
fun countdownLabel(deadline: LocalDateTime?, now: LocalDateTime): String {
    if (deadline == null) return "未设截止时间"
    val minutes = ChronoUnit.MINUTES.between(now, deadline)
    if (minutes <= 0) return "已过期 " + humanDuration(-minutes)
    return "还剩 " + humanDuration(minutes)
}

/** 把分钟数写成"3 天 2 小时"这类描述；不足 1 分钟显示"0 分钟"。 */
fun humanDuration(minutes: Long): String {
    val m = minutes.coerceAtLeast(0)
    val days = m / 1440
    val hours = (m % 1440) / 60
    val mins = m % 60
    return when {
        days > 0 && hours > 0 -> "$days 天 $hours 小时"
        days > 0 -> "$days 天"
        hours > 0 && mins > 0 && hours < 6 -> "$hours 小时 $mins 分钟"
        hours > 0 -> "$hours 小时"
        mins > 0 -> "$mins 分钟"
        else -> "不到 1 分钟"
    }
}

/** "10月15日 周三 23:59" 这种好扫读的截止时间写法。 */
fun deadlineLabel(deadline: LocalDateTime?): String =
    deadline?.let { "%d月%d日 %s %02d:%02d".format(it.monthValue, it.dayOfMonth, dayName(it.dayOfWeek.value), it.hour, it.minute) }
        ?: "未设截止时间"

/** 今天的 23:59，用于"今晚"这类快捷按钮。 */
fun endOfDay(date: LocalDate): LocalDateTime = date.atTime(23, 59)

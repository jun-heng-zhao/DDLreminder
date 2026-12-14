// 文件标题：统一日程聚合快照与 04:00 任务日边界规则定义
package com.balance.deadlinereminder.data

import java.time.LocalDate
import java.time.LocalDateTime

/** 全部落盘数据聚合：课表 + 设置 + DDL 任务。 */
data class ScheduleData(
    val courses: List<Course> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val tasks: List<Task> = emptyList(),
)

private const val TASK_DAY_CUTOFF_HOUR = 4L // 凌晨 4 点作为任务日边界，避免熬夜跨零点立即复位

/** 清除普通已完成任务并复位过期的每日任务；同一天重复调用不会改变数据。 */
fun refreshDailyTaskStates(tasks: List<Task>, today: LocalDate): List<Task> {
    val date = today.toString()
    val completedTaskIds = tasks.filter { !it.daily && it.done }.mapTo(mutableSetOf(), Task::id)
    return tasks.mapNotNull { task ->
        if (task.id in completedTaskIds) return@mapNotNull null
        if (task.daily && task.done && task.completedOn != date) {
            task.copy(done = false, completedOn = "")
        } else {
            task
        }
    }
}

/** 凌晨 4 点前仍算前一个任务日，避免熬夜完成后刚过午夜就立刻复位。 */
fun taskDayAt(now: LocalDateTime): LocalDate = now.minusHours(TASK_DAY_CUTOFF_HOUR).toLocalDate()

/** 严格晚于当前时刻的下一次凌晨 4 点刷新。 */
fun nextTaskRefreshAt(now: LocalDateTime): LocalDateTime {
    val todayAtFour = now.toLocalDate().atTime(TASK_DAY_CUTOFF_HOUR.toInt(), 0)
    return if (todayAtFour.isAfter(now)) todayAtFour else todayAtFour.plusDays(1)
}

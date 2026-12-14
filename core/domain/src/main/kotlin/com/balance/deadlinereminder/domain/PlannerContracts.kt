// 文件标题：数据仓库契约与后台提醒调度端口接口定义
package com.balance.deadlinereminder.domain

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.ScheduleData
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.taskDayAt
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 日程事实仓库契约：统一暴露课程、设置与任务的单一状态流，
 * 消除 UI 局部副本与外部 MCP / 后台接收器之间的状态不对称。
 */
interface PlannerRepository {
    val dataFlow: StateFlow<ScheduleData>
    val taskFlow: StateFlow<List<Task>>
    val courses: List<Course>
    val settings: AppSettings
    val tasks: List<Task>

    fun update(
        courses: List<Course> = this.courses,
        settings: AppSettings = this.settings,
        tasks: List<Task> = this.tasks,
        taskDay: LocalDate = taskDayAt(LocalDateTime.now()),
    )

    fun upsertCourse(course: Course): List<Course>
    fun deleteCourse(courseId: String): List<Course>
    fun upsertTask(task: Task): List<Task>
    fun deleteTask(taskId: String): List<Task>
    fun setTaskDone(taskId: String, done: Boolean, now: LocalDateTime = LocalDateTime.now()): List<Task>
    fun refreshDailyTasks(now: LocalDateTime = LocalDateTime.now()): List<Task>
    fun exportSnapshot(): String?
    fun externalSnapshotPath(): String?
    fun importSnapshot(): Boolean
}

/** 提醒重排端口：让纯 Kotlin 数据层与 MCP 层在不依赖 Android AlarmManager 的前提下触发闹钟重排。 */
fun interface ReminderTriggerPort {
    fun reschedule()
}

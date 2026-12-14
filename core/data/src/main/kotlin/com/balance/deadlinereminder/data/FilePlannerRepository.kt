// 文件标题：线程安全任务状态流与原子文本落盘仓库实现
package com.balance.deadlinereminder.data

import com.balance.deadlinereminder.domain.PlannerRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** 任务列表的唯一可观察状态，后台刷新与前台操作共用同一份数据。 */
class TaskState(initial: List<Task> = emptyList()) {
    private val mutableFlow = MutableStateFlow(initial)

    val flow: StateFlow<List<Task>> = mutableFlow.asStateFlow()
    val value: List<Task> get() = mutableFlow.value

    fun replace(tasks: List<Task>) {
        mutableFlow.value = tasks
    }

    fun refreshDaily(today: LocalDate): List<Task> {
        val refreshed = refreshDailyTaskStates(value, today)
        if (refreshed != value) replace(refreshed)
        return refreshed
    }
}

/**
 * 纯 Kotlin 文本文件仓库实现：持有全量 [ScheduleData] 状态流与独立 [taskFlow]，
 * 通过互斥锁与临时文件重命名保证前台 UI、提醒接收器与 MCP 服务并发读写不损坏数据。
 */
class FilePlannerRepository(
    private val primaryFile: File,
    private val backupFileProvider: () -> File? = { null },
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
) : PlannerRepository {

    private val lock = Any()
    private val taskState = TaskState()
    private val _dataFlow = MutableStateFlow(ScheduleData())

    override val dataFlow: StateFlow<ScheduleData> = _dataFlow.asStateFlow()
    override val taskFlow: StateFlow<List<Task>> = taskState.flow

    override val courses: List<Course> get() = _dataFlow.value.courses
    override val settings: AppSettings get() = _dataFlow.value.settings
    override val tasks: List<Task> get() = taskState.value

    init {
        synchronized(lock) {
            load()
            refreshDailyTasks(nowProvider())
        }
    }

    private fun load() {
        if (!primaryFile.exists()) {
            backupFileProvider()?.takeIf { it.exists() }?.let { backup ->
                runCatching { writeAtomic(primaryFile, backup.readText()) }
            }
        }
        if (!primaryFile.exists()) return
        val data = runCatching { Codec.decode(primaryFile.readText()) }.getOrNull() ?: return
        taskState.replace(data.tasks)
        _dataFlow.value = data
    }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    override fun update(
        courses: List<Course>,
        settings: AppSettings,
        tasks: List<Task>,
        taskDay: LocalDate,
    ) = synchronized(lock) {
        val maintainedTasks = refreshDailyTaskStates(tasks, taskDay)
        val snapshot = ScheduleData(courses, settings, maintainedTasks)
        taskState.replace(maintainedTasks)
        _dataFlow.value = snapshot
        runCatching { writeAtomic(primaryFile, Codec.encode(snapshot)) }
        Unit
    }

    override fun upsertCourse(course: Course): List<Course> = synchronized(lock) {
        val next = courses.toMutableList()
        val idx = next.indexOfFirst { it.id == course.id }
        if (idx >= 0) next[idx] = course else next += course
        update(courses = next, taskDay = taskDayAt(nowProvider()))
        courses
    }

    override fun deleteCourse(courseId: String): List<Course> = synchronized(lock) {
        val next = courses.filterNot { it.id == courseId }
        update(courses = next, taskDay = taskDayAt(nowProvider()))
        courses
    }

    override fun upsertTask(task: Task): List<Task> = synchronized(lock) {
        val next = tasks.toMutableList()
        val idx = next.indexOfFirst { it.id == task.id }
        if (idx >= 0) next[idx] = task else next += task
        update(tasks = next, taskDay = taskDayAt(nowProvider()))
        tasks
    }

    override fun deleteTask(taskId: String): List<Task> = synchronized(lock) {
        val next = tasks.filterNot { it.id == taskId }
        update(tasks = next, taskDay = taskDayAt(nowProvider()))
        tasks
    }

    override fun setTaskDone(taskId: String, done: Boolean, now: LocalDateTime): List<Task> = synchronized(lock) {
        val taskDay = taskDayAt(now)
        val next = tasks.map { task ->
            if (task.id != taskId) task
            else if (done) task.copy(
                done = true,
                completedOn = if (task.daily) taskDay.toString() else task.completedOn,
            )
            else task.copy(done = false, completedOn = if (task.daily) "" else task.completedOn)
        }
        update(tasks = next, taskDay = taskDay)
        tasks
    }

    override fun refreshDailyTasks(now: LocalDateTime): List<Task> = synchronized(lock) {
        val taskDay = taskDayAt(now)
        val previous = tasks
        val next = taskState.refreshDaily(taskDay)
        if (next != previous) update(tasks = next, taskDay = taskDay)
        next
    }

    override fun exportSnapshot(): String? = synchronized(lock) {
        val target = backupFileProvider() ?: return null
        runCatching {
            writeAtomic(target, Codec.encode(_dataFlow.value))
            target.absolutePath
        }.getOrNull()
    }

    override fun externalSnapshotPath(): String? =
        backupFileProvider()?.takeIf { it.exists() }?.absolutePath

    override fun importSnapshot(): Boolean = synchronized(lock) {
        val source = backupFileProvider()?.takeIf { it.exists() } ?: return false
        val parsed = runCatching { Codec.decode(source.readText()) }.getOrNull() ?: return false
        update(parsed.courses, parsed.settings, parsed.tasks, taskDayAt(nowProvider()))
        true
    }
}

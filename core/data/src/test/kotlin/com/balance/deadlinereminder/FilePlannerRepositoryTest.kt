// 文件标题：验证 FilePlannerRepository 原子落盘、外部备份恢复与统一 StateFlow 同步测试
package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.FilePlannerRepository
import com.balance.deadlinereminder.data.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

class FilePlannerRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `课程设置与任务变更均通过统一 dataFlow 发布并原子持久化`() {
        val primary = File(tempFolder.root, "planner.txt")
        val backup = File(tempFolder.root, "backup/planner.txt")
        val repo = FilePlannerRepository(
            primaryFile = primary,
            backupFileProvider = { backup },
            nowProvider = { LocalDateTime.parse("2026-09-07T10:00") },
        )

        val course = Course(id = "c1", name = "移动软件开发")
        val task = Task(id = "t1", title = "提交实验报告", deadline = "2026-09-08T23:59")
        repo.upsertCourse(course)
        repo.upsertTask(task)

        assertEquals(listOf(course), repo.dataFlow.value.courses)
        assertEquals(listOf(task), repo.dataFlow.value.tasks)
        assertEquals(listOf(task), repo.taskFlow.value)
        assertTrue(primary.exists())

        // 模拟进程重启并删除主文件后从外部备份自动恢复
        val exported = repo.exportSnapshot()
        assertEquals(backup.absolutePath, exported)
        assertTrue(primary.delete())

        val reloaded = FilePlannerRepository(
            primaryFile = primary,
            backupFileProvider = { backup },
            nowProvider = { LocalDateTime.parse("2026-09-07T10:00") },
        )
        assertEquals(listOf(course), reloaded.courses)
        assertEquals(listOf(task), reloaded.tasks)
    }

    @Test
    fun `每日任务跨过凌晨四点边界在仓库加载与维护时自动复位`() {
        val primary = File(tempFolder.root, "planner.txt")
        var currentNow = LocalDateTime.parse("2026-09-07T23:00")
        val repo = FilePlannerRepository(
            primaryFile = primary,
            nowProvider = { currentNow },
        )
        repo.upsertTask(Task(id = "d1", title = "每日背单词", daily = true))
        repo.setTaskDone("d1", done = true, now = currentNow)
        assertTrue(repo.tasks.single().done)

        currentNow = LocalDateTime.parse("2026-09-08T04:01")
        repo.refreshDailyTasks(currentNow)
        assertEquals(false, repo.tasks.single().done)
        assertEquals("", repo.tasks.single().completedOn)
    }
}

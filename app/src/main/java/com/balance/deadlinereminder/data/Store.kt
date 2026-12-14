// 文件标题：Android 端文件仓库适配单例，桥接应用目录与纯 Kotlin 仓库实现
package com.balance.deadlinereminder.data

import android.content.Context
import com.balance.deadlinereminder.domain.PlannerRepository
import java.io.File

/**
 * Android 进程内仓库单例：将具体文件读写与统一状态流委托给纯 Kotlin [FilePlannerRepository]，
 * 仅保留应用私有目录与外部备份目录路径解析。
 */
class Store private constructor(
    private val appContext: Context,
    private val delegate: FilePlannerRepository = FilePlannerRepository(
        primaryFile = File(appContext.filesDir, "planner.txt"),
        backupFileProvider = { appContext.getExternalFilesDir(null)?.let { File(it, "planner.txt") } },
    ),
) : PlannerRepository by delegate {

    fun exportToExternal(): String? = delegate.exportSnapshot()

    fun externalBackupPath(): String? = delegate.externalSnapshotPath()

    fun importFromExternal(): Boolean = delegate.importSnapshot()

    fun upsert(course: Course): List<Course> = delegate.upsertCourse(course)

    fun delete(courseId: String): List<Course> = delegate.deleteCourse(courseId)

    companion object {
        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}

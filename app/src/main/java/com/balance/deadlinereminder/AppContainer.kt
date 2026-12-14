// 文件标题：应用级轻量显式依赖容器，统一管理仓库、提醒端口与 MCP 服务实例
package com.balance.deadlinereminder

import android.content.Context
import com.balance.deadlinereminder.data.Store
import com.balance.deadlinereminder.domain.PlannerRepository
import com.balance.deadlinereminder.domain.ReminderTriggerPort
import com.balance.deadlinereminder.mcp.LocalMcpHttpServer
import com.balance.deadlinereminder.mcp.McpConfigStore
import com.balance.deadlinereminder.mcp.McpProtocolHandler
import com.balance.deadlinereminder.remind.ReminderScheduler

/**
 * 进程内轻量依赖装配器（不引入 Hilt/Dagger）：
 * 让前台 UI、后台广播与本地 MCP 服务共享同一个仓库实例、闹钟重排端口与审计日志流。
 */
class AppContainer private constructor(appContext: Context) {

    val repository: PlannerRepository = Store.get(appContext)
    val reminderTrigger: ReminderTriggerPort = ReminderTriggerPort {
        ReminderScheduler.reschedule(appContext, repository)
    }
    val mcpConfigStore: McpConfigStore = McpConfigStore(appContext)
    val mcpHandler: McpProtocolHandler = McpProtocolHandler(
        repository = repository,
        reminderTrigger = reminderTrigger,
        configProvider = { mcpConfigStore.current },
    )
    val mcpServer: LocalMcpHttpServer = LocalMcpHttpServer(
        protocolHandler = mcpHandler,
        configProvider = { mcpConfigStore.current },
    )

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer = instance ?: synchronized(this) {
            instance ?: AppContainer(context.applicationContext).also { instance = it }
        }
    }
}

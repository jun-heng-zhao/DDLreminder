// 文件标题：MCP 服务配置、权限分级与调用审计数据模型
package com.balance.deadlinereminder.mcp

const val DEFAULT_MCP_PORT = 18765   // 默认本地回环监听端口
const val MAX_AUDIT_ENTRIES = 30     // 设置页最多保留的近期 AI 调用审计记录条数

/** 外部 AI 访问本地数据的权限等级。 */
enum class McpPermissionMode {
    READ_ONLY,   // 只读查询课表、空档与冲突核验，禁止修改本地数据
    READ_WRITE,  // 允许创建、更新、完成与删除待办，并触发本地闹钟重排
}

/** 本地 MCP 服务运行配置。 */
data class McpServerConfig(
    val enabled: Boolean = false,
    val port: Int = DEFAULT_MCP_PORT,
    val permissionMode: McpPermissionMode = McpPermissionMode.READ_ONLY,
)

/** 单次 MCP 请求或工具调用的审计摘要。 */
data class McpAuditEntry(
    val timestamp: String,
    val method: String,
    val toolName: String,
    val status: String,
    val summary: String,
)

/** 本地 HTTP/SSE 服务实时运行状态。 */
data class McpServerStatus(
    val running: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = DEFAULT_MCP_PORT,
    val permissionMode: McpPermissionMode = McpPermissionMode.READ_ONLY,
    val lastError: String = "",
)

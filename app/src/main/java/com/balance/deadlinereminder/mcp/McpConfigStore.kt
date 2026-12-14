// 文件标题：应用私有 SharedPreferences 中的本地 MCP 服务配置存储
package com.balance.deadlinereminder.mcp

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 持久化管理本地 MCP 服务开关、监听端口与读写分级权限。 */
class McpConfigStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _configFlow = MutableStateFlow(load())
    val configFlow: StateFlow<McpServerConfig> = _configFlow.asStateFlow()

    val current: McpServerConfig get() = _configFlow.value

    companion object {
        private const val PREFS_NAME = "mcp_config"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PORT = "port"
        private const val KEY_MODE = "permission_mode"
        private const val MIN_PORT = 1024
        private const val MAX_PORT = 65535
    }

    private fun load(): McpServerConfig {
        val port = prefs.getInt(KEY_PORT, DEFAULT_MCP_PORT).coerceIn(MIN_PORT, MAX_PORT)
        val modeName = prefs.getString(KEY_MODE, McpPermissionMode.READ_ONLY.name).orEmpty()
        val mode = runCatching { McpPermissionMode.valueOf(modeName) }.getOrDefault(McpPermissionMode.READ_ONLY)
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        return McpServerConfig(enabled = enabled, port = port, permissionMode = mode)
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _configFlow.value = _configFlow.value.copy(enabled = enabled)
    }

    fun setPermissionMode(mode: McpPermissionMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _configFlow.value = _configFlow.value.copy(permissionMode = mode)
    }

    fun setPort(port: Int): Boolean {
        if (port !in MIN_PORT..MAX_PORT) return false
        prefs.edit().putInt(KEY_PORT, port).apply()
        _configFlow.value = _configFlow.value.copy(port = port)
        return true
    }
}

// 文件标题：设置页中的 AI 与本地 MCP 接口管理界面组件
package com.balance.deadlinereminder.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.balance.deadlinereminder.AppContainer
import com.balance.deadlinereminder.mcp.McpForegroundService
import com.balance.deadlinereminder.mcp.McpPermissionMode

/**
 * 展示并控制本地 MCP Server 开关、只读/可写权限分级、回环端点配置
 * 以及外部 AI 调用实时审计日志（免令牌本地回环直连）。
 */
@Composable
fun McpSettingsPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = remember { AppContainer.get(context) }
    val config by container.mcpConfigStore.configFlow.collectAsState()
    val status by container.mcpServer.statusFlow.collectAsState()
    val audits by container.mcpHandler.auditFlow.collectAsState()

    var portText by remember(config.port) { mutableStateOf(config.port.toString()) }
    var portError by remember { mutableStateOf("") }

    fun copyText(label: String, content: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, content))
        Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 服务总开关与实时运行状态
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("本地 MCP 接口服务", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (status.running) "运行中 · 127.0.0.1:${status.port}"
                            else "未启动 · 默认关闭以保护本地数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = config.enabled,
                        onCheckedChange = { checked ->
                            container.mcpConfigStore.setEnabled(checked)
                            if (checked) {
                                McpForegroundService.start(context)
                            } else {
                                McpForegroundService.stop(context)
                            }
                        },
                    )
                }
                if (status.lastError.isNotBlank()) {
                    Text(
                        "服务提示：${status.lastError}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    "将本地课表、调休空档计算与 DDL 闹钟开放给外部 AI 助手（仅监听本机回环地址，无需配置令牌）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 读写分级授权控制
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(
                    "访问权限级别",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
                val modes = listOf(
                    Triple(
                        McpPermissionMode.READ_ONLY,
                        "仅只读查询（推荐默认）",
                        "仅开放查课表、算空闲窗口与冲突核验，拦截所有写入",
                    ),
                    Triple(
                        McpPermissionMode.READ_WRITE,
                        "允许读写待办并重排闹钟",
                        "允许外部 AI 创建、修改、完成待办并立即重排系统闹钟",
                    ),
                )
                modes.forEachIndexed { idx, (mode, title, desc) ->
                    if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                container.mcpConfigStore.setPermissionMode(mode)
                                if (config.enabled) McpForegroundService.refresh(context)
                            }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = config.permissionMode == mode,
                            onClick = {
                                container.mcpConfigStore.setPermissionMode(mode)
                                if (config.enabled) McpForegroundService.refresh(context)
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // 端口与本地联调配置
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("连接端口与联调地址", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit).take(5); portError = "" },
                        label = { Text("本地端口 (1024-65535)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        val parsed = portText.toIntOrNull()
                        if (parsed == null || !container.mcpConfigStore.setPort(parsed)) {
                            portError = "端口范围需在 1024～65535"
                        } else {
                            portError = ""
                            if (config.enabled) {
                                McpForegroundService.stop(context)
                                container.mcpConfigStore.setEnabled(true)
                                McpForegroundService.start(context)
                            }
                            Toast.makeText(context, "端口已保存为 $parsed", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("应用端口") }
                }
                if (portError.isNotBlank()) {
                    Text(portError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                val activePort = if (status.running) status.port else config.port
                Text(
                    "HTTP 端点：http://127.0.0.1:$activePort/mcp\nSSE 端点：http://127.0.0.1:$activePort/sse\n电脑端 ADB 转发：adb forward tcp:$activePort tcp:$activePort",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = {
                    val snippet = """
                        {
                          "mcpServers": {
                            "deadlinereminder": {
                              "url": "http://127.0.0.1:$activePort/mcp"
                            }
                          }
                        }
                    """.trimIndent()
                    copyText("MCP 客户端配置", snippet)
                }) { Text("复制客户端 JSON 配置") }
            }
        }

        // 近期外部 AI 调用审计日志
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("近期外部 AI 调用审计", style = MaterialTheme.typography.titleSmall)
                if (audits.isEmpty()) {
                    Text(
                        "暂无调用记录。开启服务并接入外部 AI 后，每次读/写操作都会记录在此。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    audits.take(10).forEachIndexed { idx, entry ->
                        if (idx > 0) HorizontalDivider()
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${entry.timestamp} · ${if (entry.toolName == "-") entry.method else entry.toolName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    entry.status,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when (entry.status) {
                                        "OK" -> MaterialTheme.colorScheme.primary
                                        "DENIED", "ERROR" -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Text(
                                entry.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

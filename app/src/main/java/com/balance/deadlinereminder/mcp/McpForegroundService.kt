// 文件标题：承载本地 MCP HTTP/SSE 服务的 Android 前台服务与通知控制
package com.balance.deadlinereminder.mcp

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.balance.deadlinereminder.AppContainer
import com.balance.deadlinereminder.MainActivity
import com.balance.deadlinereminder.R

/**
 * 在用户显式开启本地 MCP 服务时运行回环 HTTP/SSE 监听，
 * 通过常驻通知明确标明监听端口与当前只读/可写权限状态。
 */
class McpForegroundService : Service() {

    companion object {
        const val CHANNEL_MCP = "mcp_local_server"
        private const val NOTIFICATION_ID = 990_100
        private const val ACTION_START = "com.balance.deadlinereminder.MCP_START"
        private const val ACTION_STOP = "com.balance.deadlinereminder.MCP_STOP"
        private const val ACTION_REFRESH = "com.balance.deadlinereminder.MCP_REFRESH"

        fun start(context: Context) {
            val intent = Intent(context, McpForegroundService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun refresh(context: Context) {
            val intent = Intent(context, McpForegroundService::class.java).setAction(ACTION_REFRESH)
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, McpForegroundService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = AppContainer.get(this)
        when (intent?.action) {
            ACTION_STOP -> {
                container.mcpConfigStore.setEnabled(false)
                container.mcpServer.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                val cfg = container.mcpConfigStore.current
                if (!cfg.enabled) {
                    container.mcpServer.stop()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                container.mcpServer.refreshStatus()
                promoteForeground(cfg)
            }
            else -> {
                val cfg = container.mcpConfigStore.current
                promoteForeground(cfg)
                runCatching {
                    container.mcpServer.start(cfg.port)
                }.onFailure {
                    container.mcpConfigStore.setEnabled(false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { AppContainer.get(this).mcpServer.stop() }
        super.onDestroy()
    }

    private fun promoteForeground(config: McpServerConfig) {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_MCP, "本地 MCP 服务", NotificationManager.IMPORTANCE_LOW).apply {
                description = "为外部 AI 助手提供受控本地课表与 DDL 接口时显示"
            }
        )
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, McpForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val modeLabel = if (config.permissionMode == McpPermissionMode.READ_WRITE) "可写待办" else "仅只读"
        val notification = NotificationCompat.Builder(this, CHANNEL_MCP)
            .setSmallIcon(R.drawable.ic_notify_clock)
            .setContentTitle("本地 MCP 接口运行中（$modeLabel）")
            .setContentText("监听 127.0.0.1:${config.port}/mcp · 本地回环服务")
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止服务", stopIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}

package com.balance.deadlinereminder.remind

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.balance.deadlinereminder.AppContainer
import com.balance.deadlinereminder.mcp.McpForegroundService

/** 开机 / 应用更新 / 改时间改时区 / 精确闹钟权限变更后，及时重建闹钟与已开启的 MCP 服务。 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> {
                runCatching { ReminderScheduler.reschedule(context) }
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    runCatching {
                        if (AppContainer.get(context).mcpConfigStore.current.enabled) {
                            McpForegroundService.start(context)
                        }
                    }
                }
            }
        }
    }
}

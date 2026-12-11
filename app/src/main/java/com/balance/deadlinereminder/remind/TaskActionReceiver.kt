// 通知按钮与划掉停音的落点：支持停音与直接标完成。

package com.balance.deadlinereminder.remind

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.balance.deadlinereminder.data.Store

/**
 * 通知按钮动作：
 * - [ACTION_STOP_ALARM]：立即停止响铃并关闭当前通知，不改任务状态；
 * - [ACTION_TASK_DONE]：停止响铃、写回完成状态、关闭通知并重排后续提醒。
 */
class TaskActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        when (intent.action) {
            ACTION_STOP_ALARM -> {
                Notifier.stopAlarm()
                if (notificationId != 0) {
                    runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
                }
            }
            ACTION_TASK_DONE -> {
                Notifier.stopAlarm()
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (taskId.isNullOrBlank()) return
                runCatching { Store.get(context).setTaskDone(taskId, true) }
                runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
                // 完成一改，剩下的排程全变了，立刻重排
                runCatching { ReminderScheduler.reschedule(context) }
            }
        }
    }

    companion object {
        const val ACTION_TASK_DONE = "com.balance.deadlinereminder.TASK_DONE"
        const val ACTION_STOP_ALARM = "com.balance.deadlinereminder.STOP_ALARM"
        const val EXTRA_TASK_ID = "taskId"
        const val EXTRA_NOTIFICATION_ID = "notificationId"
    }
}

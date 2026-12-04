package cn.pylin.xykcb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class CourseReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action.orEmpty()
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        ShellExecutors.io.execute {
            try {
                if (CourseNotificationManager.ACTION_CHECK_REMINDERS == action) {
                    CourseNotificationManager.handleAlarmTrigger(appContext)
                } else {
                    CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

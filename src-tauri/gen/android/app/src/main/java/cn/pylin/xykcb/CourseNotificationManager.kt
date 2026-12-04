package cn.pylin.xykcb

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

object CourseNotificationPlanner {
    const val EARLY_WAKEUP_TOLERANCE_MS = 30_000L
    const val POST_START_GRACE_MS = 10L * 60_000L

    fun isClassReminderDue(
        startTimeMs: Long,
        endTimeMs: Long?,
        beforeMinutes: Int,
        nowMs: Long,
    ): Boolean {
        val remindAt = startTimeMs - beforeMinutes * 60_000L
        val effectiveDeadline = if (endTimeMs != null && endTimeMs > startTimeMs) {
            minOf(startTimeMs + POST_START_GRACE_MS, endTimeMs)
        } else {
            startTimeMs + POST_START_GRACE_MS
        }
        return nowMs + EARLY_WAKEUP_TOLERANCE_MS >= remindAt && nowMs < effectiveDeadline
    }

    fun isDailyReminderDue(nowMs: Long, todayTargetMs: Long): Boolean =
        nowMs + EARLY_WAKEUP_TOLERANCE_MS >= todayTargetMs

    fun findNextTriggerMillis(
        schedule: CourseScheduleEngine.PreparedSchedule,
        now: Calendar,
        beforeMinutes: Int,
        dailyHour: Int,
        dailyMinute: Int,
        lookaheadDays: Int,
        isClassDelivered: (CourseOccurrence) -> Boolean,
        lastDailyDateKey: String?,
    ): Long? {
        val nowMs = now.timeInMillis
        val days = lookaheadDays.coerceAtLeast(1)
        var earliest: Long? = null

        for (day in 0 until days) {
            val dayStart = startOfDay(now).apply { add(Calendar.DAY_OF_YEAR, day) }
            if (earliest != null && dayStart.timeInMillis - beforeMinutes * 60_000L > earliest) {
                break
            }

            val occurrences = schedule.getReminderOccurrencesForDate(dayStart)
            for (occ in occurrences) {
                if (isClassDelivered(occ)) continue
                val triggerMs = occ.startTime.timeInMillis - beforeMinutes * 60_000L
                if (triggerMs > nowMs && (earliest == null || triggerMs < earliest)) {
                    earliest = triggerMs
                }
            }

            val dailyKey = dateKey(dayStart)
            if (dailyKey != lastDailyDateKey) {
                val dailyTriggerCal = (dayStart.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, dailyHour)
                    set(Calendar.MINUTE, dailyMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val dailyTriggerMs = dailyTriggerCal.timeInMillis
                if (dailyTriggerMs > nowMs && (earliest == null || dailyTriggerMs < earliest)) {
                    val tomorrow = (dayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
                    if (schedule.getCourseOccurrencesForDate(tomorrow).isNotEmpty()) {
                        earliest = dailyTriggerMs
                    }
                }
            }
        }
        return earliest
    }

    internal fun startOfDay(source: Calendar): Calendar = (source.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    internal fun dateKey(calendar: Calendar): String = String.format(
        Locale.US,
        "%04d%02d%02d",
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
    )
}

object CourseNotificationManager {
    const val ACTION_CHECK_REMINDERS = "cn.pylin.xykcb.ACTION_CHECK_REMINDERS"
    const val MIN_REMIND_BEFORE_MINUTES = 0
    const val MAX_REMIND_BEFORE_MINUTES = 120
    const val REMIND_BEFORE_STEP_MINUTES = 5

    private const val CHANNEL_CLASS_ID = "course_reminder_channel"
    private const val CHANNEL_DAILY_ID = "daily_course_reminder_channel"
    private const val PREFS = "CourseNotificationPrefs"
    private const val KEY_LAST_DAILY_DATE = "last_daily_date"
    private const val KEY_LAST_SCHEDULE_DATE = "last_schedule_date"
    private const val KEY_NEXT_ALARM_MS = "next_alarm_ms"
    private const val KEY_REMIND_BEFORE_MINUTES = "remind_before_minutes"
    private const val KEY_DAILY_HOUR = "daily_hour"
    private const val KEY_DAILY_MINUTE = "daily_minute"
    private const val DAILY_NOTIFICATION_ID = 1001
    private const val CLASS_NOTIFICATION_BASE_ID = 2000
    private const val REQUEST_CODE_NEXT_ALARM = 10_001
    private const val DEFAULT_DAILY_HOUR = 22
    private const val DEFAULT_DAILY_MINUTE = 0
    private const val DEFAULT_REMIND_BEFORE_MINUTES = 15
    private const val MIN_SCHEDULE_DAYS = 7
    private const val MAX_SCHEDULE_DAYS = 35

    private val scheduleLock = Any()

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val localized = ShellPrefs.localizedContext(context)

        val classChannel = NotificationChannel(
            CHANNEL_CLASS_ID,
            localized.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        )
        manager.createNotificationChannel(classChannel)

        val dailyChannel = NotificationChannel(
            CHANNEL_DAILY_ID,
            localized.getString(R.string.notification_daily_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        manager.createNotificationChannel(dailyChannel)
    }

    fun getClassReminderBeforeMinutes(context: Context): Int =
        prefs(context)
            .getInt(KEY_REMIND_BEFORE_MINUTES, DEFAULT_REMIND_BEFORE_MINUTES)
            .coerceIn(MIN_REMIND_BEFORE_MINUTES, MAX_REMIND_BEFORE_MINUTES)

    fun setClassReminderBeforeMinutes(context: Context, minutes: Int) {
        val safe = minutes.coerceIn(MIN_REMIND_BEFORE_MINUTES, MAX_REMIND_BEFORE_MINUTES)
        prefs(context).edit { putInt(KEY_REMIND_BEFORE_MINUTES, safe) }
        refreshSchedules(context, emitDueNow = false)
    }

    fun getDailyReminderHour(context: Context): Int =
        prefs(context).getInt(KEY_DAILY_HOUR, DEFAULT_DAILY_HOUR).coerceIn(0, 23)

    fun getDailyReminderMinute(context: Context): Int =
        prefs(context).getInt(KEY_DAILY_MINUTE, DEFAULT_DAILY_MINUTE).coerceIn(0, 59)

    fun setDailyReminderTime(context: Context, hour: Int, minute: Int) {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        prefs(context).edit {
            putInt(KEY_DAILY_HOUR, safeHour)
            putInt(KEY_DAILY_MINUTE, safeMinute)
            remove(KEY_LAST_DAILY_DATE)
        }
        refreshSchedules(context, emitDueNow = false)
    }

    fun checkAndSendNotification(context: Context) {
        val appContext = context.applicationContext
        if (!ShellStatus.notificationsAllowed(appContext)) return
        createNotificationChannel(appContext)

        val schedule = CourseDataManager.prepare(appContext)
        val now = Calendar.getInstance()
        synchronized(scheduleLock) {
            sendDueClassReminders(appContext, schedule, now)
            sendDailyReminderIfDue(appContext, schedule, now)
        }
    }

    fun handleAlarmTrigger(context: Context) {
        refreshSchedules(context.applicationContext, emitDueNow = true)
    }

    fun refreshSchedulesIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (!ShellStatus.notificationsAllowed(appContext)) return
        val store = prefs(appContext)
        val now = Calendar.getInstance()
        val today = CourseNotificationPlanner.dateKey(now)
        val nextAlarmMs = store.getLong(KEY_NEXT_ALARM_MS, 0L)
        val alreadyScheduledToday = store.getString(KEY_LAST_SCHEDULE_DATE, null) == today &&
            nextAlarmMs > now.timeInMillis
        if (alreadyScheduledToday) {
            checkAndSendNotification(appContext)
        } else {
            refreshSchedules(appContext, emitDueNow = true)
        }
    }

    fun refreshSchedules(context: Context, emitDueNow: Boolean = true) {
        val appContext = context.applicationContext
        if (!ShellStatus.notificationsAllowed(appContext)) {
            synchronized(scheduleLock) {
                cancelScheduledAlarms(appContext)
            }
            return
        }
        createNotificationChannel(appContext)

        val schedule = CourseDataManager.prepare(appContext)
        val now = Calendar.getInstance()
        val todayStr = CourseScheduleEngine.formatDateStr(now)

        synchronized(scheduleLock) {
            if (emitDueNow) {
                sendDueClassReminders(appContext, schedule, now)
                sendDailyReminderIfDue(appContext, schedule, now)
            }

            cancelScheduledAlarms(appContext)
            val store = prefs(appContext)
            val lookaheadDays = remainingScheduleDays(schedule, todayStr)
            val beforeMinutes = getClassReminderBeforeMinutes(appContext)
            val dailyHour = getDailyReminderHour(appContext)
            val dailyMinute = getDailyReminderMinute(appContext)
            val lastDailyDateKey = store.getString(KEY_LAST_DAILY_DATE, null)

            val nextTriggerMs = CourseNotificationPlanner.findNextTriggerMillis(
                schedule = schedule,
                now = now,
                beforeMinutes = beforeMinutes,
                dailyHour = dailyHour,
                dailyMinute = dailyMinute,
                lookaheadDays = lookaheadDays,
                isClassDelivered = { occ -> store.getBoolean(classDeliveryKey(occ), false) },
                lastDailyDateKey = lastDailyDateKey,
            )

            val scheduledTriggerAt = nextTriggerMs?.takeIf {
                scheduleAlarm(appContext, it, REQUEST_CODE_NEXT_ALARM)
            }
            val cutoffDateKey = CourseNotificationPlanner.dateKey(
                (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) },
            )
            store.edit {
                putString(KEY_LAST_SCHEDULE_DATE, CourseNotificationPlanner.dateKey(now))
                if (scheduledTriggerAt != null) {
                    putLong(KEY_NEXT_ALARM_MS, scheduledTriggerAt)
                } else {
                    remove(KEY_NEXT_ALARM_MS)
                }
                for (key in store.all.keys) {
                    if (key.startsWith("class_")) {
                        val datePart = key.substringAfter('_').take(8)
                        if (datePart.length == 8 && datePart.all { it.isDigit() } && datePart < cutoffDateKey) {
                            remove(key)
                        }
                    }
                }
            }
        }
    }

    private fun scheduleAlarm(
        context: Context,
        triggerAtMillis: Long,
        requestCode: Int,
    ): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        val intent = Intent(context, CourseReminderReceiver::class.java).apply {
            action = ACTION_CHECK_REMINDERS
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                alarmManager.canScheduleExactAlarms()
            if (canExact) {
                try {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent,
                    )
                } catch (_: SecurityException) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent,
                    )
                }
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            }
            true
        }.getOrDefault(false)
    }

    private fun sendDueClassReminders(
        context: Context,
        schedule: CourseScheduleEngine.PreparedSchedule,
        now: Calendar,
    ) {
        val occurrences = schedule.getReminderOccurrencesForDate(now)
        if (occurrences.isEmpty()) return
        val nowMillis = now.timeInMillis
        val beforeMinutes = getClassReminderBeforeMinutes(context)
        val store = prefs(context)
        for (occurrence in occurrences) {
            val due = CourseNotificationPlanner.isClassReminderDue(
                startTimeMs = occurrence.startTime.timeInMillis,
                endTimeMs = occurrence.endTime?.timeInMillis,
                beforeMinutes = beforeMinutes,
                nowMs = nowMillis,
            )
            if (!due) continue
            val key = classDeliveryKey(occurrence)
            if (store.getBoolean(key, false)) continue
            if (sendClassNotification(context, occurrence)) {
                store.edit { putBoolean(key, true) }
            }
        }
    }

    private fun sendDailyReminderIfDue(
        context: Context,
        schedule: CourseScheduleEngine.PreparedSchedule,
        now: Calendar,
    ) {
        val todayTarget = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, getDailyReminderHour(context))
            set(Calendar.MINUTE, getDailyReminderMinute(context))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!CourseNotificationPlanner.isDailyReminderDue(now.timeInMillis, todayTarget.timeInMillis)) {
            return
        }

        val today = CourseNotificationPlanner.dateKey(now)
        val store = prefs(context)
        if (today == store.getString(KEY_LAST_DAILY_DATE, "")) return

        val tomorrow = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val tomorrowCourses = schedule.getCourseOccurrencesForDate(tomorrow)
        if (tomorrowCourses.isEmpty()) return

        if (sendDailyNotification(context, tomorrowCourses)) {
            store.edit { putString(KEY_LAST_DAILY_DATE, today) }
        }
    }

    private fun sendClassNotification(context: Context, occurrence: CourseOccurrence): Boolean {
        val course = occurrence.course
        val content = buildString {
            val loc = CourseScheduleEngine.processLocation(course.location)
            if (loc.isNotEmpty()) {
                append(loc).append(' ')
            }
            append(course.courseName).append(' ')
            append(timeText(occurrence.startTime))
            if (occurrence.endTime != null) {
                append('-').append(timeText(occurrence.endTime))
            }
        }
        val title = ShellPrefs.localizedContext(context).getString(R.string.notification_channel_name)
        val builder = baseBuilder(context, CHANNEL_CLASS_ID)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))

        return notifySafely(context, classNotificationId(occurrence), builder.build())
    }

    private fun sendDailyNotification(
        context: Context,
        tomorrowCourses: List<CourseOccurrence>,
    ): Boolean {
        val separator = when (ShellPrefs.currentLanguage(context)) {
            ShellPrefs.LANG_ZH_CN -> "、"
            ShellPrefs.LANG_AR -> "، "
            else -> ", "
        }
        val entries = LinkedHashSet<String>()
        for (occurrence in tomorrowCourses) {
            val name = occurrence.course.courseName.trim()
            if (name.isEmpty()) continue
            val startStr = timeText(occurrence.startTime)
            entries.add(if (startStr.isNotEmpty()) "$startStr $name" else name)
        }
        if (entries.isEmpty()) return false
        val content = entries.joinToString(separator)
        val title = ShellPrefs.localizedContext(context)
            .getString(R.string.notification_daily_channel_name)
        val builder = baseBuilder(context, CHANNEL_DAILY_ID)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))

        return notifySafely(context, DAILY_NOTIFICATION_ID, builder.build())
    }

    private fun notifySafely(
        context: Context,
        id: Int,
        notification: Notification,
    ): Boolean {
        if (!ShellStatus.notificationsAllowed(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        }.getOrDefault(false)
    }

    private fun baseBuilder(context: Context, channelId: String): NotificationCompat.Builder {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
    }

    private fun classNotificationId(occurrence: CourseOccurrence): Int =
        CLASS_NOTIFICATION_BASE_ID + abs(classDeliveryKey(occurrence).hashCode() % 1000)

    private fun classDeliveryKey(occurrence: CourseOccurrence): String =
        "class_${CourseNotificationPlanner.dateKey(occurrence.startTime)}_${timeText(occurrence.startTime)}_" +
            "${timeText(occurrence.endTime)}_${occurrence.course.courseName}_" +
            occurrence.course.location

    private fun timeText(calendar: Calendar?): String {
        if (calendar == null) return ""
        return String.format(
            Locale.US,
            "%02d:%02d",
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
        )
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun remainingScheduleDays(
        schedule: CourseScheduleEngine.PreparedSchedule,
        todayStr: String,
    ): Int {
        val currentWeek = schedule.getCurrentWeek(todayStr)
        val totalWeeks = schedule.getTotalWeeks(todayStr)
        val remainingWeeks = maxOf(1, totalWeeks - currentWeek + 1)
        return (remainingWeeks * 7 + 1).coerceIn(MIN_SCHEDULE_DAYS, MAX_SCHEDULE_DAYS)
    }

    private fun cancelScheduledAlarms(context: Context) {
        cancelAlarm(context, REQUEST_CODE_NEXT_ALARM)
        prefs(context).edit {
            remove(KEY_NEXT_ALARM_MS)
            remove(KEY_LAST_SCHEDULE_DATE)
        }
    }

    private fun cancelAlarm(context: Context, requestCode: Int) {
        val intent = Intent(context, CourseReminderReceiver::class.java).apply {
            action = ACTION_CHECK_REMINDERS
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent)
        pendingIntent.cancel()
    }
}

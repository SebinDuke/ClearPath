package com.local.clearpath.reminder

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.local.clearpath.R
import com.local.clearpath.data.RecurrenceEngine
import com.local.clearpath.data.TaskRepository
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Maintains a rolling queue of up to 16 upcoming local task alarms in AlarmManager.
 * Avoids hitting Android's per-app alarm limit even with decades of recurring tasks.
 */
object ReminderScheduler {

    const val CHANNEL_ID = "clearpath_reminders"
    const val EXTRA_RULE_ID = "extra_rule_id"
    const val EXTRA_OCC_DATE = "extra_occ_date"
    const val EXTRA_START_DATE = "extra_start_date"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_TIME_TEXT = "extra_time_text"
    const val EXTRA_COLOR_INDEX = "extra_color_index"
    const val EXTRA_REMINDER_MIN = "extra_reminder_min"

    private const val MAX_SCHEDULED_SLOTS = 16
    private const val BASE_REQUEST_CODE = 1000

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    fun syncUpcomingReminders(context: Context) {
        val appCtx = context.applicationContext
        ensureChannel(appCtx)

        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // 1. Cancel previous rolling slots so deleted/completed/rescheduled tasks never fire.
        for (slot in 0 until MAX_SCHEDULED_SLOTS) {
            val intent = Intent(appCtx, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                appCtx,
                BASE_REQUEST_CODE + slot,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }

        // 2. Schedule next upcoming pending reminders.
        val repo = TaskRepository(appCtx)
        val now = LocalDateTime.now()
        val upcoming = repo.getUpcomingPendingReminders(now, MAX_SCHEDULED_SLOTS)
        val zone = ZoneId.systemDefault()
        val exactAllowed = canScheduleExactAlarms(appCtx)

        upcoming.forEachIndexed { slot, task ->
            val remDt = task.reminderDateTime ?: return@forEachIndexed
            val triggerMillis = remDt.atZone(zone).toInstant().toEpochMilli()
            val timeRange = "${RecurrenceEngine.formatMinutes(task.startMinute)} (${RecurrenceEngine.formatDuration(task.durationMinutes)})"
            val lead = task.reminderMinutesBefore ?: 0

            val intent = Intent(appCtx, ReminderReceiver::class.java).apply {
                putExtra(EXTRA_RULE_ID, task.ruleId)
                putExtra(EXTRA_OCC_DATE, task.occurrenceDate.toString())
                putExtra(EXTRA_START_DATE, task.startDate.toString())
                putExtra(EXTRA_TITLE, task.title)
                putExtra(EXTRA_TIME_TEXT, timeRange)
                putExtra(EXTRA_COLOR_INDEX, task.colorIndex)
                putExtra(EXTRA_REMINDER_MIN, lead)
            }

            val pi = PendingIntent.getBroadcast(
                appCtx,
                BASE_REQUEST_CODE + slot,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val safeTrigger = maxOf(triggerMillis, System.currentTimeMillis() + 1000L)
            try {
                if (exactAllowed) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pi)
                }
            } catch (_: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pi)
            }
        }
    }
}

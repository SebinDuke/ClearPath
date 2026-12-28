package com.local.clearpath.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.local.clearpath.R
import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.TaskRepository
import com.local.clearpath.data.TaskStatus
import com.local.clearpath.ui.MainActivity
import java.time.LocalDate

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val ruleId = intent.getLongExtra(ReminderScheduler.EXTRA_RULE_ID, -1L)
        val occDateStr = intent.getStringExtra(ReminderScheduler.EXTRA_OCC_DATE)
        val startDateStr = intent.getStringExtra(ReminderScheduler.EXTRA_START_DATE)
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "Task reminder"
        val timeText = intent.getStringExtra(ReminderScheduler.EXTRA_TIME_TEXT) ?: ""
        val colorIndex = intent.getIntExtra(ReminderScheduler.EXTRA_COLOR_INDEX, 10)
        val leadMinutes = intent.getIntExtra(ReminderScheduler.EXTRA_REMINDER_MIN, 0)

        // Verify the task is still PENDING before displaying notification.
        val stillPending = if (ruleId > 0 && occDateStr != null) {
            val inst = TaskRepository(context).findInstance(ruleId, LocalDate.parse(occDateStr))
            inst != null && inst.status == TaskStatus.PENDING
        } else {
            true
        }

        if (stillPending && hasNotificationPermission(context)) {
            ReminderScheduler.ensureChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (startDateStr != null) {
                    putExtra(MainActivity.EXTRA_OPEN_DATE, startDateStr)
                }
            }
            val openPi = PendingIntent.getActivity(
                context,
                (ruleId.toInt() xor (occDateStr?.hashCode() ?: 0)) and 0x7FFFFFFF,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val prefix = when {
                leadMinutes <= 0 -> "Starting now"
                leadMinutes == 1 -> "In 1 min"
                leadMinutes % 60 == 0 -> "In ${leadMinutes / 60}h"
                else -> "In $leadMinutes min"
            }
            val body = if (timeText.isNotEmpty()) "$prefix • $timeText" else prefix

            val notification = Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ClearPathPalette.get(colorIndex).fillColor)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .setCategory(Notification.CATEGORY_REMINDER)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notifId = ((ruleId * 31L) + (occDateStr?.hashCode() ?: 0)).toInt() and 0x7FFFFFFF
            nm.notify(notifId, notification)
        }

        // Keep the rolling 16-alarm queue filled for future tasks.
        ReminderScheduler.syncUpcomingReminders(context)
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}

package eu.remk.study

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class StudyReminderReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SMART_REMINDER = "eu.remk.study.SMART_REMINDER"
        const val CHANNEL_ID = "remk_study_reminder_channel"
        const val NOTIF_ID = 4201

        fun scheduleNext(context: Context, enabled: Boolean, hour: Int, minute: Int) {
            val prefs = context.getSharedPreferences("remk_study_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean("rem_enabled", enabled)
                .putInt("rem_hour", hour.coerceIn(0, 23))
                .putInt("rem_min", minute.coerceIn(0, 59))
                .apply()

            val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = reminderPendingIntent(context)
            alarmMgr.cancel(pi)

            if (!enabled) return

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 5000L) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }
            alarmMgr.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        }

        private fun reminderPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, StudyReminderReceiver::class.java).apply {
                action = ACTION_SMART_REMINDER
            }
            return PendingIntent.getBroadcast(
                context,
                610,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("remk_study_prefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("rem_enabled", false)
        val hour = prefs.getInt("rem_hour", 19)
        val min = prefs.getInt("rem_min", 30)

        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            if (enabled) scheduleNext(context, true, hour, min)
            return
        }

        if (!enabled) return
        scheduleNext(context, true, hour, min)

        // Respectful check: stay silent if user already studied today!
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val lastStudied = prefs.getString("last_studied_iso", "") ?: ""
        if (lastStudied == todayIso) return

        val due = prefs.getInt("widget_due", 15)
        val course = prefs.getString("widget_course", "RE:MK Study") ?: "RE:MK Study"
        val countdown = prefs.getString("widget_countdown", "") ?: ""

        val nm = context.getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "RE:MK Study Lern-Erinnerung",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Freundliche Erinnerung, falls du heute noch nicht gelernt hast"
        }
        nm.createNotificationChannel(ch)

        val openIntent = PendingIntent.getActivity(
            context,
            611,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(StudyWidgetProvider.EXTRA_WIDGET_ACTION, StudyWidgetProvider.ACTION_START_DAILY)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (countdown.isNotBlank()) {
            "$due Karten warten ($course) · $countdown"
        } else {
            "Kurze 10-Min.-Session für $course ($due Karten fällig)"
        }

        val notif = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("RE:MK Study · Tages-Fokus")
            .setContentText(bodyText)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        try {
            nm.notify(NOTIF_ID, notif)
        } catch (_: SecurityException) {}
    }
}

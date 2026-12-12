package com.myassistant.device

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.myassistant.MainActivity
import com.myassistant.R
import com.myassistant.data.MemoryStore
import com.myassistant.data.Reminder

/** Reminders are kept in the database and fired by AlarmManager, so they survive restarts of the app and the phone. */
class ReminderScheduler(private val context: Context, private val store: MemoryStore) {
    private val alarms: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    /** Android 12+ makes exact alarms a special permission the owner has to switch on. */
    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    fun add(text: String, atMillis: Long): Reminder {
        val id = store.addReminder(text, atMillis)
        val reminder = Reminder(id, text, atMillis)
        schedule(reminder)
        return reminder
    }

    fun cancel(id: Long): Boolean {
        alarms.cancel(pending(id))
        return store.deleteReminder(id)
    }

    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        for (reminder in store.reminders()) {
            if (reminder.atMillis <= now) {
                // Due while the phone was off: say so now instead of dropping it.
                notify(context, "Missed: ${reminder.text}", reminder.id)
                store.deleteReminder(reminder.id)
            } else {
                schedule(reminder)
            }
        }
    }

    private fun schedule(reminder: Reminder) {
        val intent = pending(reminder.id)
        try {
            if (canScheduleExact()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.atMillis, intent)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.atMillis, intent)
            }
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.atMillis, intent)
        }
    }

    private fun pending(id: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        id.toInt(),
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_FIRE).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        private const val CHANNEL = "reminders"

        fun notify(context: Context, text: String, id: Long) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Reminder")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            // Without the notification permission Android drops this silently; the wizard asks for it.
            manager.notify(10_000 + id.toInt(), notification)
        }
    }
}

/** Fires one reminder when its alarm goes off. */
class ReminderReceiver : BroadcastReceiver() {
    companion object { const val ACTION_FIRE = "com.myassistant.REMINDER_FIRE" }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val id = intent.getLongExtra("id", -1)
        val store = MemoryStore(context)
        val reminder = store.reminder(id) ?: return
        ReminderScheduler.notify(context, reminder.text, id)
        store.deleteReminder(id)
    }
}

/** Puts the reminders back after a restart, an app update or the owner granting exact-alarm access. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" ->
                ReminderScheduler(context, MemoryStore(context)).rescheduleAll()
        }
        // Android 14+ will not start a microphone service from here, so ask the owner to open the app once.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            com.myassistant.wake.WakeService.postRestartNotice(context)
        }
    }
}

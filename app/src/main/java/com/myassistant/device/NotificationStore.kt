package com.myassistant.device

import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.myassistant.control.UiPolicy

data class SeenNotification(val packageName: String, val app: String, val title: String, val text: String, val time: Long)

/** The last notifications that arrived, kept in memory only. They are gone when the app process ends. */
object NotificationStore {
    private const val MAX = 60

    /** Latest login code from the SMS app. Stays on the phone: never sent to the model. */
    class Otp(val code: String, val sender: String, val time: Long)
    @Volatile var otp: Otp? = null
    private val items = ArrayDeque<SeenNotification>()

    @Synchronized
    fun add(item: SeenNotification) {
        // The same notification is posted again whenever it updates: keep the newest copy only.
        items.removeAll { it.packageName == item.packageName && it.title == item.title && it.text == item.text }
        items.addFirst(item)
        while (items.size > MAX) items.removeLast()
    }

    @Synchronized
    fun recent(appFilter: String, limit: Int): List<SeenNotification> {
        val f = appFilter.trim().lowercase()
        return items.filter { f.isEmpty() || it.app.lowercase().contains(f) || it.packageName.lowercase().contains(f) }
            .take(limit.coerceIn(1, 15))
    }

    @Synchronized
    fun clear() = items.clear()

    fun listenerEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
}

/** Receives every notification once the owner switches it on under Notification access. */
class AssistantNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        runCatching { activeNotifications?.forEach { record(it) } }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = record(sbn)

    private fun record(sbn: StatusBarNotification) {
        val packageName = sbn.packageName
        if (packageName == this.packageName || SensitiveApps.isSensitive(packageName)) return
        val notification = sbn.notification
        // Skip music players, downloads and "app is running" entries, and the group header lines.
        if (sbn.isOngoing || notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras
        val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        if (packageName == android.provider.Telephony.Sms.getDefaultSmsPackage(this)) {
            UiPolicy.otpIn("$title $text")?.let { NotificationStore.otp = NotificationStore.Otp(it, title.take(30), sbn.postTime) }
        }
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
        NotificationStore.add(
            SeenNotification(
                packageName, label,
                UiPolicy.redact(title).take(80), UiPolicy.redact(text).take(200), sbn.postTime
            )
        )
    }
}

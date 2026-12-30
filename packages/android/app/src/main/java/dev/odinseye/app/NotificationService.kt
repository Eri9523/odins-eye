package dev.odinseye.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.text.format.DateUtils

class NotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    fun read(): String {
        val access = Access(this)
        return activeNotifications.orEmpty()
            .filter { !it.isOngoing && !access.isPrivate(it.packageName) && !Access.isViewOnly(it.packageName) }
            .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .sortedByDescending { it.postTime }
            .take(40)
            .joinToString("\n") {
                val extras = it.notification.extras
                val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                val time = DateUtils.formatDateTime(this, it.postTime, DateUtils.FORMAT_SHOW_TIME)
                "$time | ${access.label(it.packageName)} | ${extras.getCharSequence(Notification.EXTRA_TITLE)} | $body"
            }
            .ifEmpty { "No notifications" }
    }

    companion object {
        @Volatile var instance: NotificationService? = null
            private set
    }
}

package com.kompakt.sleep.core

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kompakt.sleep.screens.Aod2Screen

/** The notifications Kompakt AOD shows, read through a notification listener the user allows. */
object Notifications {
    class Shown(val title: String, val text: String, val icon: Drawable?)

    @Volatile
    internal var listener: Watcher? = null

    private fun component(c: Context) = ComponentName(c, Watcher::class.java)

    fun allowed(c: Context): Boolean =
        c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(c))

    /** Android's page for this app's notification access. */
    fun openAccess(c: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(c).flattenToString())
        runCatching { c.startActivity(intent) }
            .onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
    }

    /** What a person would read: no ongoing ones (music, calls, downloads), no group summaries. */
    private fun worth(sbn: StatusBarNotification, own: String): Boolean {
        val n = sbn.notification
        return sbn.packageName != own && sbn.isClearable && !sbn.isOngoing &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            n.extras.getCharSequence(Notification.EXTRA_TITLE) != null
    }

    /** A Settings.Secure switch of the lock screen's, on unless set off. */
    private fun lockScreen(c: Context, key: String) = try {
        Settings.Secure.getInt(c.contentResolver, key, 1) != 0
    } catch (e: Exception) {
        true
    }

    /**
     * The newest [count], each with its app's small icon, as the lock screen would show them: none
     * when it shows none, a secret one not at all. Its app's name only: one whose app is set to hide
     * content, and a private one (the default) when the lock screen hides sensitive content.
     */
    fun top(c: Context, count: Int): List<Shown> {
        if (!lockScreen(c, "lock_screen_show_notifications")) return emptyList()
        val l = listener ?: return emptyList()
        val all = try {
            l.activeNotifications ?: return emptyList()
        } catch (e: RuntimeException) {
            return emptyList()
        }
        val allowPrivate = lockScreen(c, "lock_screen_allow_private_notifications")
        val ranking = try { l.currentRanking } catch (e: RuntimeException) { null }
        // The user's choice for the app on the lock screen; VISIBILITY_NO_OVERRIDE when none.
        fun override(sbn: StatusBarNotification): Int {
            val r = NotificationListenerService.Ranking()
            return if (ranking?.getRanking(sbn.key, r) == true) r.lockscreenVisibilityOverride
                   else NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE
        }
        fun visibility(sbn: StatusBarNotification): Int {
            val o = override(sbn)
            return if (o != NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE) o
                   else sbn.notification.visibility
        }
        return all.filter { worth(it, c.packageName) && visibility(it) != Notification.VISIBILITY_SECRET }
            .sortedByDescending { it.postTime }
            .take(count)
            .map { sbn ->
                val e = sbn.notification.extras
                // The lock screen's rule (NotificationLockscreenUserManagerImpl.getRedactionType).
                val hidden = override(sbn) == Notification.VISIBILITY_PRIVATE ||
                    (!allowPrivate && sbn.notification.visibility == Notification.VISIBILITY_PRIVATE)
                val title = if (hidden) appName(c, sbn.packageName)
                            else e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = if (hidden) "" else (e.getCharSequence(Notification.EXTRA_TEXT)
                    ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
                val icon = try {
                    sbn.notification.smallIcon?.loadDrawable(c.createPackageContext(sbn.packageName, 0))
                } catch (t: Throwable) {
                    null
                }
                Shown(title, text, icon)
            }
    }

    private fun appName(c: Context, pkg: String): String = try {
        val pm = c.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    /** What the picture shows, so a new one is sent only when that changes. */
    internal fun signature(c: Context): String =
        top(c, 3).joinToString("\u0000") { it.title + "\u0001" + it.text }

    /** Listens while the user allows it; a change Kompakt AOD shows sends a new picture. */
    class Watcher : NotificationListenerService() {
        private var last: String? = null

        override fun onListenerConnected() {
            listener = this
            last = signature(this)
            // Connected late after a restart: the picture drawn without the notifications is drawn again.
            if (Screens.active(this) == Aod2Screen) Updater.run(applicationContext)
        }

        override fun onListenerDisconnected() {
            if (listener === this) listener = null
        }

        /** Drawn again as the listener reports it, as Android AOD does; an update that shows nothing new is not. */
        private fun changed() {
            val now = signature(this)
            if (now == last) return
            last = now
            if (Screens.active(this) == Aod2Screen) Updater.run(applicationContext)
        }

        override fun onNotificationPosted(sbn: StatusBarNotification) = changed()
        override fun onNotificationRemoved(sbn: StatusBarNotification) = changed()
    }
}

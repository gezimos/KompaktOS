package com.kompakt.service.switcher

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.IRemoteCallback
import android.os.Looper
import android.util.Log
import com.android.systemui.shared.recents.ILauncherProxy
import com.kompakt.service.Sysfs

/**
 * The launcher service SystemUI binds for the Recents key (frameworks_base 0192). It answers the
 * few calls Kompakt Switcher needs; SystemUI's others are oneway and are dropped.
 */
class SwitcherProxyService : Service() {

    private val main = Handler(Looper.getMainLooper())

    private val binder = object : ILauncherProxy.Stub() {
        override fun onOverviewToggle() {
            main.post { toggle() }
        }

        override fun onOverviewShown(triggeredFromAltTab: Boolean) {
            main.post { if (SwitcherActivity.shown == null) show() }
        }

        override fun onOverviewHidden(triggeredFromAltTab: Boolean, triggeredFromHomeKey: Boolean) {
            main.post { SwitcherActivity.shown?.close() }
        }

        // SystemUI waits for this before it binds again.
        override fun onUnbind(reply: IRemoteCallback?) {
            try {
                reply?.sendResult(null)
            } catch (t: Throwable) {
                Log.w(Sysfs.TAG, "kompakt-switcher: unbind reply failed (${t.javaClass.simpleName})")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        bound = true
        return binder
    }

    companion object {
        /** SystemUI bound us, so Kompakt Switcher is the Recents running now; with Android's it never does. */
        @Volatile var bound = false
            private set
    }

    private fun toggle() {
        // A second press, also one that comes before the switcher is up, switches apps.
        if (SwitcherActivity.shown != null || SwitcherActivity.starting()) switchBack() else show()
    }

    /**
     * Launcher3's quick switch: over an app, the app used before it (or back to it when it is the
     * only one); over Home, the newest app.
     */
    private fun switchBack() {
        val open = SwitcherActivity.shown
        SwitcherActivity.drop()
        if (!quickSwitch(SwitcherActivity.openedOver, open?.taskId ?: -1, "toggle again")) open?.close()
    }

    /** The quick switch from [front], the app in front (null over Home). False when there is no app to go to. */
    private fun quickSwitch(front: String?, skip: Int, why: String): Boolean {
        val tasks = Tasks.list(skip)
        val newest = tasks.firstOrNull()
        val to = if (newest != null && newest.pkg == front) tasks.getOrNull(1) ?: newest else newest
        if (to == null) {
            Log.i(Sysfs.TAG, "kompakt-switcher: $why, no apps")
            return false
        }
        Log.i(Sysfs.TAG, "kompakt-switcher: $why, to ${to.pkg}")
        if (Tasks.open(this, to)) return true
        // Its task is gone: start the app instead.
        packageManager.getLaunchIntentForPackage(to.pkg)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), com.kompakt.service.PanelScreen.noSplash(this))
        }
        return true
    }

    private fun show() = SwitcherActivity.open(this)
}

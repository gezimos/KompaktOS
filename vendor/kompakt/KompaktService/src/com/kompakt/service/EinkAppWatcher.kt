package com.kompakt.service

import android.app.ActivityManager
import android.app.ActivityManager.RunningTaskInfo
import android.app.ActivityTaskManager
import android.app.TaskStackListener
import android.app.WindowConfiguration
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.kompakt.service.controls.ControlsActivity
import com.kompakt.service.switcher.SwitcherActivity

/** Per-app e-ink modes, driven by the system's own task stack callback. */
object EinkAppWatcher {

    /** The app in front, for re-applying its mode after an unlock. */
    @Volatile
    var foreground: String? = null
        private set

    /** A burst of stack changes is one check. */
    private const val SETTLE_MS = 40L

    private var registered = false
    private var last: String? = null
    @Volatile
    private var pending = false
    private lateinit var context: Context
    private var handler: Handler? = null

    @Synchronized
    fun start(c: Context) {
        if (registered) return
        context = c.applicationContext
        val h = handler ?: Handler(HandlerThread("eink-top-app").apply { start() }.looper)
            .also { handler = it }
        try {
            ActivityTaskManager.getInstance().registerTaskStackListener(object : TaskStackListener() {
                override fun onTaskStackChanged() = poke()
                override fun onTaskMovedToFront(taskInfo: RunningTaskInfo) = poke()
            })
            registered = true
            Log.i(Sysfs.TAG, "eink: per-app watcher registered")
            h.post { check() }
        } catch (t: Throwable) {
            Log.e(Sysfs.TAG, "eink: cannot register the per-app watcher", t)
        }
    }

    /** The app in front now, read from the system rather than from the last event. */
    fun topNow(): String? = top()

    private fun poke() {
        if (pending) return
        pending = true
        handler?.postDelayed({ check() }, SETTLE_MS)
    }

    /**
     * Kompakt Control changed what [pkg] shows: apply it now. [top] skips it, as it skips Kompakt
     * Switcher, so on return [pkg] would be no change and nothing would be applied.
     * [flash] flushes the panel when the mode changed, as the e-ink tiles do.
     */
    fun reapply(pkg: String, flash: Boolean) {
        handler?.post {
            last = pkg
            foreground = pkg
            apply(pkg, master = true, flash = flash)
        }
    }

    private fun check() {
        pending = false
        val pkg = top() ?: return
        if (pkg == last) return
        last = pkg
        foreground = pkg
        apply(pkg)
    }

    /** Everything the app in front decides; [master] also sets the master mode while per-app modes are off. */
    private fun apply(pkg: String, master: Boolean = false, flash: Boolean = false) {
        // SpeedGuard: an app held closed is free again once it is opened.
        BackgroundGuard.opened(pkg)
        // E-reader mode: the driver waits for SystemUI's page while a reading app is in front.
        SleepImage.syncDefer(context)

        AppInvert.apply(context, pkg)
        // Before the mode: a mode change repaints the whole screen, in the new pattern.
        Eink.usePattern(context, pkg)

        val mode = when {
            Prefs.perAppEnabled(context) -> Prefs.appMode(context, pkg)
            master -> Prefs.mode(context)
            else -> return
        }
        // Skip an unchanged mode: writing waveform_mode forces a full repaint.
        if (mode == Eink.applied) {
            Log.i(Sysfs.TAG, "eink: $pkg -> $mode (unchanged)")
            return
        }
        Log.i(Sysfs.TAG, "eink: $pkg -> $mode")
        Eink.setMode(mode)
        if (flash) Flash.show(context)
    }

    private fun topTask(): RunningTaskInfo? = try {
        context.getSystemService(ActivityManager::class.java)?.getRunningTasks(1)?.firstOrNull()
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "eink: top task unavailable (${t.javaClass.simpleName})")
        null
    }

    /** The top task's app; Recents, Kompakt Switcher and Kompakt Control show over an app and are not one. */
    private fun top(): String? {
        val task = topTask() ?: return null
        if (task.activityType == WindowConfiguration.ACTIVITY_TYPE_RECENTS) return null
        val shown = task.topActivity?.className
        if (shown == SwitcherActivity::class.java.name || shown == ControlsActivity::class.java.name) return null
        return task.topActivity?.packageName
    }
}

package com.kompakt.sleep.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.kompakt.sleep.screens.Aod2Screen
import com.kompakt.sleep.screens.CoverScreen
import com.kompakt.sleep.screens.PictureScreen
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Draws the Dynamic kind while this app draws the sleep screen, sends it, and sets the alarm for
 * its next change; otherwise it stops. Sends the Static picture when the user changes it.
 */
object Updater {
    /** One at a time, off the main thread: decoding a photo takes a moment. */
    private val worker = Executors.newSingleThreadExecutor()

    /** A draw is waiting to start: events until it starts are drawn by it, not each by its own. */
    private val queued = AtomicBoolean(false)

    /** Work on the worker; [done] is called even when the work throws. */
    private fun <T> onWorker(fallback: T, work: () -> T, done: (T) -> Unit) {
        worker.execute {
            val result = try {
                work()
            } catch (t: Throwable) {
                Log.w("KompaktSleep", "update failed", t)
                fallback
            }
            done(result)
        }
    }

    private fun tick(c: Context) = PendingIntent.getBroadcast(
        c, 0, Intent(c, TickReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /**
     * Draw now, or stop when this app does not draw the sleep screen. [done] gets whether a picture
     * was sent; a call while another draw waits to start joins it and gets false.
     */
    fun run(c: Context, done: (Boolean) -> Unit = {}) {
        if (!queued.compareAndSet(false, true)) {
            done(false)
            return
        }
        onWorker(false, {
            queued.set(false)
            update(c)
        }, done)
    }

    /** The phone was unlocked: a screen that changes on unlock sends its next picture; a clock its time. */
    fun unlocked(c: Context, done: () -> Unit) {
        onWorker(Unit, {
            if (SleepScreenApi.selected(c)) {
                val screen = Screens.active(c)
                if (screen.onUnlock(c) || screen === Aod2Screen) update(c)
            }
            // A cover written while nothing watched it, or a file chosen in place of KOReader's.
            checkCover(c)
        }) { done() }
    }

    /** KOReader may have written a new cover: whatever shows it gets it. [done] gets whether one was sent. */
    fun coverCheck(c: Context, done: (Boolean) -> Unit = {}) {
        onWorker(false, { checkCover(c) }, done)
    }

    /** The Static picture changed: send it, or the phone's own. [done] gets whether KompaktOS took it. */
    fun static(c: Context, done: (Boolean) -> Unit = {}) {
        onWorker(false, { pushStatic(c) }, done)
    }

    /** Blocking. */
    fun pushStatic(c: Context): Boolean {
        val picture = PictureScreen.draw(c, System.currentTimeMillis())
        val sent = if (picture != null) SleepScreenApi.pushStatic(c, picture) else SleepScreenApi.clearStatic(c)
        picture?.recycle()
        return sent
    }

    private fun checkCover(c: Context): Boolean {
        val kind = SleepScreenApi.selected(c) && Screens.active(c) === CoverScreen
        val reader = Cover.inReader(c)
        if (!kind && !reader) return false
        Cover.update(c)
        val version = Cover.version(c)
        var sent = false
        if (kind && version != Cover.shown(c, Cover.KIND)) sent = update(c)
        if (reader) {
            // Fit or Fill is part of what the lock shows.
            val fill = Screens.fill(c, CoverScreen)
            if ("$version|$fill" != Cover.shown(c, Cover.READER)) {
                val (ok, used) = Cover.sendToReader(c, fill)
                if (ok) {
                    Cover.setShown(c, Cover.READER, "$used|$fill")
                    sent = true
                }
            }
        }
        return sent
    }

    private fun update(c: Context): Boolean {
        // Before the first unlock after the update that moves the choices: nothing to go by yet.
        if (!Screens.ready(c)) return false
        Screens.migrate(c)
        val alarms = c.getSystemService(AlarmManager::class.java)
        // Static, Android AOD or another app: nothing to draw, nothing to wake the phone for.
        if (!SleepScreenApi.selected(c)) {
            alarms.cancel(tick(c))
            return false
        }
        val now = System.currentTimeMillis()
        val screen = Screens.active(c)
        // Before the first unlock only the clock can be drawn (photos are locked): the rest keep the
        // picture KompaktOS put back, and BOOT_COMPLETED draws them after the unlock.
        if (screen !== Aod2Screen && !Screens.unlocked(c)) return false
        val picture = screen.draw(c, now)
        // Nothing of its own (no pictures, no cover): Static shows in its place.
        val sent = if (picture != null) SleepScreenApi.push(c, picture) else SleepScreenApi.clear(c)
        picture?.recycle()
        if (sent && screen === CoverScreen) Cover.setShown(c, Cover.KIND, CoverScreen.drawn.get())
        val next = screen.nextChange(c, now)
        if (next == SleepScreen.NEVER) {
            alarms.cancel(tick(c))
        } else {
            // On the step itself: the sleep screen shows each picture as it comes.
            val at = maxOf(next, now + 1_000)
            // A clock needs its minute: exact, which idle would otherwise hold back for up to 9 minutes.
            // Pictures that change hourly or on unlock are fine inexact.
            if (at - now <= 15 * 60_000L && alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick(c))
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick(c))
            }
        }
        return sent
    }
}

/** The alarm, and what drops it or moves the clock: a restart, an update, a new time or time zone. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Updater.run(context.applicationContext) { pending.finish() }
    }
}

/** KompaktOS watches KOReader's cover file, which MediaStore never hears of, and tells us when it changes. */
class CoverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Updater.coverCheck(context.applicationContext) { pending.finish() }
    }
}

/** KompaktOS: Static or Dynamic changed, or dark mode (Kompakt AOD draws in it). Draw, or stop. */
class RedrawReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Updater.run(context.applicationContext) { pending.finish() }
    }
}

/** KompaktOS tells the app it draws for that the phone was unlocked. */
class UnlockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Updater.unlocked(context.applicationContext) { pending.finish() }
    }
}

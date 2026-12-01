package com.kompakt.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.util.Log

/**
 * Kompakt: locked in a reading app with its page kept on the glass, the volume keys turn the
 * page. PhoneWindowManager sends each press here instead of waking the phone (frameworks_base
 * 0172, while kompakt_reader_keys is 1); the reading app turns the page off screen and writes it
 * to content://com.kompakt.sleepscreen/reader_page, which paints it on the sleeping panel.
 * Only a reading app that declares the receiver takes part: KompaktKoreader does.
 */
object ReaderKeys {
    /** From PhoneWindowManager, with the key code. Protected: only the system sends it. */
    const val ACTION_KEY = "com.kompakt.service.action.READER_KEY"
    /** To the reading app, with the key code; its receiver needs the sender to hold DEVICE_POWER. */
    const val ACTION_READER_KEY = "com.kompakt.reader.action.KEY"
    const val EXTRA_KEYCODE = "keycode"

    /** Awake from the press until the page is on the glass. */
    private const val WAKE_MS = 3_000L

    private var wake: PowerManager.WakeLock? = null

    /** Whether the reading app turns its page for us. */
    fun supports(c: Context, pkg: String?): Boolean {
        if (pkg == null) return false
        return try {
            c.packageManager.queryBroadcastReceivers(Intent(ACTION_READER_KEY).setPackage(pkg), 0).isNotEmpty()
        } catch (t: Throwable) {
            false
        }
    }

    fun key(c: Context, keycode: Int) {
        val pkg = SleepImage.pageReader
        if (pkg == null) {
            Log.i(Sysfs.TAG, "reader key $keycode: no reading app's page on the glass, ignored")
            return
        }
        hold(c)
        c.sendBroadcast(Intent(ACTION_READER_KEY)
            .setPackage(pkg)
            .putExtra(EXTRA_KEYCODE, keycode)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
        Log.i(Sysfs.TAG, "reader key $keycode -> $pkg")
    }

    @Synchronized
    private fun hold(c: Context) {
        val w = wake ?: c.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Kompakt:readerkey")
            ?.apply { setReferenceCounted(false) }
            ?.also { wake = it }
        w?.acquire(WAKE_MS)
    }

    /** The page is on the glass, or could not be: the phone may sleep. */
    @Synchronized
    fun done() {
        wake?.let { if (it.isHeld) it.release() }
    }
}

/** PhoneWindowManager's volume key, locked in a reading app. */
class ReaderKeyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val keycode = intent.getIntExtra(ReaderKeys.EXTRA_KEYCODE, 0)
        if (keycode != 0) ReaderKeys.key(context.applicationContext, keycode)
    }
}

package com.kompakt.service.switcher

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.kompakt.service.Sysfs

/** What the Recents key opens: Kompakt Switcher, or Android's Recents (Launcher3); and whether its tap and hold swap. */
object RecentsChoice {

    // Read by SystemUI once, as it starts (frameworks_base 0192): a change restarts the phone.
    private const val KEY = "kompakt_recents"

    fun android(c: Context): Boolean = Settings.Secure.getString(c.contentResolver, KEY) == "android"

    // Read by PhoneWindowManager (frameworks_base 0195): 1 swaps the key's tap and hold.
    private const val SWAP = "kompakt_recents_swap"

    fun swapped(c: Context): Boolean = Settings.Secure.getInt(c.contentResolver, SWAP, 0) == 1

    fun setSwapped(c: Context, on: Boolean) {
        try {
            Settings.Secure.putInt(c.contentResolver, SWAP, if (on) 1 else 0)
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "kompakt-switcher: cannot set $SWAP (${t.javaClass.simpleName})")
        }
    }

    /** Saves the choice; SystemUI takes it at the next restart. */
    fun set(c: Context, android: Boolean) {
        try {
            Settings.Secure.putString(c.contentResolver, KEY, if (android) "android" else "kompakt")
            Log.i(Sysfs.TAG, "kompakt-switcher: recents ${if (android) "android" else "kompakt"} from the next restart")
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "kompakt-switcher: cannot set $KEY (${t.javaClass.simpleName})")
        }
    }

    /** The saved choice is not the one running: true until the phone restarts. */
    fun restartPending(c: Context): Boolean = android(c) == SwitcherProxyService.bound

    fun restart(c: Context) {
        Log.i(Sysfs.TAG, "kompakt-switcher: restarting for the Recents choice")
        Sysfs.onIo { c.getSystemService(PowerManager::class.java)?.reboot(null) }
    }
}

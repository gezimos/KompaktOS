package com.kompakt.service

import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import android.util.Log

/** Ink colours per app: every colour the app draws goes to black or white (frameworks_base 0174). */
object AppInk {

    // Settings.Secure.KOMPAKT_INK_PACKAGES, read by each app's windows.
    private const val SETTING = "kompakt_ink_packages"

    private fun list(c: Context): List<String> =
        Settings.Secure.getString(c.contentResolver, SETTING)
            ?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()

    fun wanted(c: Context, pkg: String): Boolean = pkg in list(c)

    fun setWanted(c: Context, pkg: String, on: Boolean) {
        val now = list(c).filter { it != pkg } + if (on) listOf(pkg) else emptyList()
        try {
            Settings.Secure.putString(c.contentResolver, SETTING, now.joinToString(","))
            // A window reads the list when it opens; a background copy of the app would keep its old colours.
            c.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg)
            Log.i(Sysfs.TAG, "ink: $pkg ${if (on) "on" else "off"}")
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "ink: cannot set $pkg (${t.javaClass.simpleName})")
        }
    }
}

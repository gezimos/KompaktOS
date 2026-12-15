package com.kompakt.service

import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import java.io.File

/**
 * Kompakt: the e-ink settings from boot, not from the first unlock. They are kept in credential
 * storage, which opens only with the PIN, so after a restart the lock screen and the PIN pad ran
 * the defaults (the stock speed, and before kernel 0064 the lock and wake clears were mostly
 * dropped). A copy in device storage is applied at LOCKED_BOOT_COMPLETED.
 * The speeds are not in it: at the user's Fast speed the lock screen kept the boot screens as a
 * ghost, so they stay stock until BOOT_COMPLETED sets them after the first unlock, as in 1.3.
 */
object EinkBoot {
    private const val DE_PREFS = "eink_boot"

    /** Made ours by the vendor at sys.boot_completed, which can land just after the broadcast. */
    private val NODES = listOf(
        "/sys/einkinfo/waveform_mode", "/sys/einkinfo/pixelbits", "/sys/einkinfo/eink_temperature",
        "/sys/einkinfo/kompakt_wf_a2frames", "/sys/einkinfo/kompakt_wf_dither",
        "/sys/module/meink_hal/parameters/partial_full_every",
        "/sys/module/meink_hal/parameters/deghost_every")
    private const val WAIT_MS = 20_000L

    private fun de(c: Context) =
        c.createDeviceProtectedStorageContext().getSharedPreferences(DE_PREFS, Context.MODE_PRIVATE)

    /** Copies the current settings; after the first unlock and on every change. */
    fun save(c: Context) {
        if (c.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        de(c).edit()
            .putString("mode", Prefs.mode(c))
            .putInt("pattern", Prefs.pattern(c))
            .putInt("light", Prefs.ditherLight(c))
            .putInt("clean", Prefs.cleanEvery(c))
            .apply()
    }

    /** At LOCKED_BOOT_COMPLETED, off the main thread: the saved copy, in the order BOOT_COMPLETED uses. */
    fun apply(c: Context) {
        val until = SystemClock.uptimeMillis() + WAIT_MS
        val nodes = NODES.filter { File(it).exists() }
        while (!nodes.all(Sysfs::writable)) {
            if (SystemClock.uptimeMillis() > until) {
                Log.w(Sysfs.TAG, "e-ink nodes not writable before the unlock; settings wait for it")
                return
            }
            SystemClock.sleep(200)
        }
        LockFlash.apply()
        val p = de(c)
        if (!p.contains("mode")) return
        Eink.setPattern(p.getInt("pattern", Eink.STOCK_PATTERN))
        Eink.setDitherLight(p.getInt("light", Eink.STOCK_LIGHT))
        Eink.setCleanEvery(p.getInt("clean", Eink.CLEAN_STOCK))
        Eink.setMode(p.getString("mode", null) ?: Eink.DEFAULT)
    }
}

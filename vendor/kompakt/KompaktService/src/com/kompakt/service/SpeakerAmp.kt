package com.kompakt.service

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Kompakt: the Volume booster. The speaker amp's mode (kernel 0073, opened by the vendor):
 * 3 is loud and hisses faintly while a sound plays, 6 is quieter with no hiss. Loudspeaker only.
 */
object SpeakerAmp {
    private const val MODE = "/sys/module/mtk_soc_codec_6357/parameters/extamp_mode"
    // Device storage, so the mode is back before the first unlock: a call can ring on the lock screen.
    private const val DE_PREFS = "kompakt_speaker"
    private const val KEY_BOOST = "volume_booster"

    /** Our boot has the parameter. */
    fun kernelOk(): Boolean = File(MODE).exists()

    /** Our boot and vendor: the parameter is there and open to this app. */
    fun available(): Boolean = Sysfs.writable(MODE)

    private fun prefs(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences(DE_PREFS, Context.MODE_PRIVATE)

    fun boosted(c: Context): Boolean = prefs(c).getBoolean(KEY_BOOST, true)

    fun setBoosted(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(KEY_BOOST, on).apply()
        Sysfs.onIo { write(on) }
    }

    /** The parameter is back to 3 at every boot, so BootReceiver calls this before the first unlock. */
    fun applyBlocking(c: Context) {
        if (available()) write(boosted(c))
    }

    private fun write(on: Boolean) {
        Sysfs.putBlocking(MODE, if (on) "3\n" else "6\n")
    }
}

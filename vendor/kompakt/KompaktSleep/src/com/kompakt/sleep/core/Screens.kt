package com.kompakt.sleep.core

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import com.kompakt.sleep.screens.Aod2Screen
import com.kompakt.sleep.screens.AodScreen
import com.kompakt.sleep.screens.CarouselScreen
import com.kompakt.sleep.screens.PictureScreen
import com.kompakt.sleep.screens.PolaroidScreen

/**
 * Static, the picture underneath, and the Dynamic kinds on top of it. The AOD switch turns Dynamic
 * on and off; the user picks which Dynamic one here. Android AOD is KompaktOS's to draw, another
 * app's is that app's, the rest this app draws.
 */
object Screens {
    /** Static: the phone's own picture or one chosen, fit or filled. */
    val static: SleepScreen = PictureScreen

    /** The Dynamic kinds, in the order they are listed. */
    val dynamics: List<SleepScreen> = listOf(
        AodScreen,
        Aod2Screen,
        PolaroidScreen,
        CarouselScreen,
    )

    private const val PREFS = "kompakt_sleep"
    /** The Dynamic choice: a kind's id, or [APP] and another app's package. */
    private const val KEY_DYNAMIC = "dynamic"
    /** Up to version 21: the kind put on last. */
    private const val KEY_ACTIVE_OLD = "active"
    private const val KEY_MIGRATED = "static_dynamic"
    const val APP = "app:"

    /** Device storage: the clock runs before the first unlock after a restart, and reads these. */
    fun prefs(c: Context): SharedPreferences {
        moveOnce(c)
        return c.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** Credential storage is open: what only it holds (photos, calendar, weather apps) can be read. */
    fun unlocked(c: Context) = c.getSystemService(UserManager::class.java)?.isUserUnlocked == true

    /** The choices are in device storage; false only before the first unlock after the update that moves them. */
    fun ready(c: Context): Boolean {
        moveOnce(c)
        return moved
    }

    private const val MOVED = "moved_to_device_storage"

    @Volatile
    private var moved = false

    /** Up to version 50 the choices were in credential storage: moved across once, when it is open. */
    private fun moveOnce(c: Context) {
        if (moved) return
        synchronized(this) {
            if (moved) return
            val de = c.createDeviceProtectedStorageContext()
            val mark = de.getSharedPreferences(MOVED, Context.MODE_PRIVATE)
            if (!mark.getBoolean(MOVED, false)) {
                if (!unlocked(c) || !de.moveSharedPreferencesFrom(c, PREFS)) return
                mark.edit().putBoolean(MOVED, true).commit()
            }
            moved = true
        }
    }

    /** A kind no longer listed (Book cover, now only E-reader mode's cover) falls back to the default. */
    fun dynamicChoice(c: Context): String {
        val choice = prefs(c).getString(KEY_DYNAMIC, null) ?: return Aod2Screen.id
        return if (choice.startsWith(APP) || dynamics.any { it.id == choice }) choice else Aod2Screen.id
    }

    /** The Dynamic kind this app draws when it is the choice; another app's choice draws none here. */
    fun active(c: Context): SleepScreen =
        dynamics.firstOrNull { it.id == dynamicChoice(c) } ?: Aod2Screen

    /** Blocking (provider calls): the Dynamic choice, and KompaktOS told who draws it. */
    fun setDynamic(c: Context, choice: String) {
        prefs(c).edit().putString(KEY_DYNAMIC, choice).apply()
        tell(c, choice)
    }

    private fun tell(c: Context, choice: String) {
        val source = when {
            choice == AodScreen.id -> SleepScreenApi.ANDROID
            choice.startsWith(APP) -> choice.removePrefix(APP)
            else -> c.packageName
        }
        SleepScreenApi.setSource(c, source)
    }

    /**
     * Blocking, once: a phone from before Static and Dynamic keeps what it showed. A Dynamic kind
     * in use stays the choice; a picture in use becomes the Static picture.
     */
    fun migrate(c: Context) {
        val p = prefs(c)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        // Only the built-in app may: on a phone without the call nothing is changed.
        if (SleepScreenApi.apps(c) == null) return
        val old = p.getString(KEY_ACTIVE_OLD, null)
        if (!p.contains(KEY_DYNAMIC)) {
            val was = dynamics.firstOrNull { it.id == old }
            p.edit().putString(KEY_DYNAMIC, was?.id ?: Aod2Screen.id).apply()
        }
        tell(c, dynamicChoice(c))
        if (old == PictureScreen.id) Updater.pushStatic(c)
        p.edit().putBoolean(KEY_MIGRATED, true).remove(KEY_ACTIVE_OLD).apply()
    }

    /** Fit or Fill, kept for each kind that shows photos. */
    fun fill(c: Context, screen: SleepScreen) = prefs(c).getBoolean("fill_${screen.id}", true)

    fun setFill(c: Context, screen: SleepScreen, fill: Boolean) =
        prefs(c).edit().putBoolean("fill_${screen.id}", fill).apply()
}

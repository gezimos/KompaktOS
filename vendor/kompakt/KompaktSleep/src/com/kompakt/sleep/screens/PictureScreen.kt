package com.kompakt.sleep.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Pictures
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SleepScreen

/** Static: one picture of your own, or the phone's default one. Always underneath Dynamic. */
object PictureScreen : SleepScreen {
    override val id = "picture"
    override val title = "Static"
    override val description = "The picture the phone keeps"
    override val sized = true

    private const val KEY_PICTURE = "picture_uri"

    private fun picture(c: Context): Uri? =
        Screens.prefs(c).getString(KEY_PICTURE, null)?.let(Uri::parse)

    /** Whether a picture of the owner's is in use, rather than the phone's own. */
    fun hasOwn(c: Context) = picture(c) != null

    override fun draw(c: Context, now: Long): Bitmap? {
        val uri = picture(c) ?: return null
        return Pictures.frame(c, uri, Screens.fill(c, this))
    }

    override fun settings(c: Context): List<Option> = listOf(
        Option.Action("Choose picture",
            if (picture(c) != null) "Yours is in use" else "The default one is in use",
            R.drawable.ic_picture) { host ->
            host.pickImages(multiple = false) { picked ->
                Screens.prefs(c).edit().putString(KEY_PICTURE, picked.first()).apply()
                host.changed()
            }
        },
        Option.Action("Default picture", "Back to the phone's own", R.drawable.ic_refresh) { host ->
            Screens.prefs(c).edit().remove(KEY_PICTURE).apply()
            host.changed()      // draws nothing: Static goes back to the phone's own
        })
}

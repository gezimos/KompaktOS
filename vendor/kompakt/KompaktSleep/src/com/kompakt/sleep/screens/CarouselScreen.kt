package com.kompakt.sleep.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Pictures
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SleepScreen
import java.util.TimeZone

/** The pictures you choose, one after the other: on every unlock, or on the clock. */
object CarouselScreen : SleepScreen {
    override val id = "carousel"
    override val title = "Carousel"
    override val description = "Multiple images that rotate"
    override val dynamic = true
    override val sized = true

    private const val KEY_PICTURES = "carousel_pictures"
    private const val KEY_MINUTES = "carousel_minutes"
    private const val KEY_INDEX = "carousel_index"

    /** Minutes between pictures; 0 is every unlock. */
    private val UPDATES = listOf(
        0 to "On unlock", 15 to "15 min", 60 to "1 hour", 360 to "6 hours", 1440 to "1 day")

    private fun minutes(c: Context) = Screens.prefs(c).getInt(KEY_MINUTES, 0)

    private fun pictures(c: Context): List<Uri> =
        Screens.prefs(c).getString(KEY_PICTURES, null).orEmpty()
            .split('\n').filter { it.isNotEmpty() }.map(Uri::parse)

    override fun draw(c: Context, now: Long): Bitmap? {
        val all = pictures(c)
        if (all.isEmpty()) return null
        val minutes = minutes(c)
        val turn = if (minutes == 0) Screens.prefs(c).getInt(KEY_INDEX, 0).toLong()
                   else local(now) / (minutes * 60_000L)
        // A picture that was deleted is skipped.
        for (i in all.indices) {
            Pictures.frame(c, all[((turn + i) % all.size).toInt()], Screens.fill(c, this))?.let { return it }
        }
        return null
    }

    /** On the local clock: the start of the next turn, so a day turns at midnight, not in UTC. */
    override fun nextChange(c: Context, now: Long): Long {
        val minutes = minutes(c)
        if (minutes == 0) return SleepScreen.NEVER
        val step = minutes * 60_000L
        val offset = TimeZone.getDefault().getOffset(now)
        return (local(now) / step + 1) * step - offset
    }

    private fun local(now: Long) = now + TimeZone.getDefault().getOffset(now)

    override fun onUnlock(c: Context): Boolean {
        val count = pictures(c).size
        if (minutes(c) != 0 || count < 2) return false
        val prefs = Screens.prefs(c)
        prefs.edit().putInt(KEY_INDEX, (prefs.getInt(KEY_INDEX, 0) + 1) % count).apply()
        return true
    }

    override fun update(c: Context): Option.Value {
        val now = UPDATES.indexOfFirst { it.first == minutes(c) }.coerceAtLeast(0)
        return Option.Value("Update interval", "When the next picture comes", R.drawable.ic_update,
            UPDATES.map { it.second }, now) { host, picked ->
            Screens.prefs(c).edit().putInt(KEY_MINUTES, UPDATES[picked].first).apply()
            host.changed()
        }
    }

    override fun settings(c: Context): List<Option> {
        val count = pictures(c).size
        return listOf(
            Option.Action("Choose pictures", "Shown in the order you pick",
                R.drawable.ic_carousel, if (count == 0) "None" else count.toString()) { host ->
                host.pickImages(multiple = true) { picked ->
                    Screens.prefs(c).edit().putString(KEY_PICTURES, picked.joinToString("\n"))
                        .putInt(KEY_INDEX, 0).apply()
                    host.changed()
                }
            },
            Option.Action("Remove all", "Back to the default picture",
                R.drawable.ic_refresh) { host ->
                Screens.prefs(c).edit().remove(KEY_PICTURES).putInt(KEY_INDEX, 0).apply()
                host.changed()      // draws nothing: Static shows in its place
            })
    }
}

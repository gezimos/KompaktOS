package com.kompakt.sleep.screens

import android.content.Context
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.SleepScreen
import com.kompakt.sleep.core.SleepScreenApi

/** The phone's own always-on display: clock, date, notifications. KompaktOS draws it, not this app. */
object AodScreen : SleepScreen {
    override val id = "aod"
    override val title = "Android AOD"
    override val description = "Android always-on display"
    override val dynamic = true

    /** Minutes between updates; 0 is auto: the clock every minute, notifications as they come. */
    private val UPDATES = listOf(0 to "Auto", 1 to "1 min", 5 to "5 min", 10 to "10 min", 60 to "60 min")

    override fun update(c: Context): Option.Value {
        val now = UPDATES.indexOfFirst { it.first == SleepScreenApi.state(c).aodRefresh }.coerceAtLeast(0)
        return Option.Value("Update interval", "How often the clock updates", R.drawable.ic_update,
            UPDATES.map { it.second }, now) { host, picked ->
            SleepScreenApi.setAodRefresh(c, UPDATES[picked].first)
            host.changed()
        }
    }

    override fun settings(c: Context): List<Option> = listOf(
        Option.Toggle("Wallpaper", "The lock screen wallpaper behind the clock", R.drawable.ic_brush,
            SleepScreenApi.state(c).aodWallpaper) { _, on ->
            SleepScreenApi.setAodWallpaper(c, on)
        })
}

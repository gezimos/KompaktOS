package com.kompakt.sleep.core

import android.content.Context
import android.graphics.Bitmap

/**
 * One kind of sleep screen. To add yours: implement this, then list it in [Screens].
 * The panel is 480 x 800 and shows 16 greys: draw in black and white.
 */
interface SleepScreen {
    /** Stable name, kept in the settings. */
    val id: String

    /** Its name in the "Sleep screen" list. */
    val title: String

    /** The line under its name in that list. */
    val description: String get() = ""

    /** Updates while the phone sleeps: a Dynamic sleep screen. A Static one stays as it is. */
    val dynamic: Boolean get() = false

    /** The picture for [now] (milliseconds), 480 x 800, or null for the phone's default picture. */
    fun draw(c: Context, now: Long): Bitmap? = null

    /** When the picture next changes by itself, in milliseconds; [NEVER] if it does not. */
    fun nextChange(c: Context, now: Long): Long = NEVER

    /** The phone was unlocked. True if the picture is now another one, for the next lock. */
    fun onUnlock(c: Context): Boolean = false

    /** The user picked this kind, or another one in its place. */
    fun onSelected(c: Context, selected: Boolean) {}

    /** The "Update" row of the first tab: how often this kind changes. Null hides the row. */
    fun update(c: Context): Option.Value? = null

    /**
     * Shows the time, events and notifications: drawn before the first unlock (from what device
     * storage holds), again on every unlock, and when a notification it could show changes.
     */
    val live: Boolean get() = false

    /** Whether Fit and Fill apply: true for kinds that show photos ([Screens.fill]). */
    val sized: Boolean get() = false

    /** This kind's own rows, on the Settings tab. */
    fun settings(c: Context): List<Option> = emptyList()

    companion object {
        const val NEVER = Long.MAX_VALUE
    }
}

/** One row. The app draws it as the Kompakt app draws its rows. */
sealed class Option {
    /** A row that does something: Choose pictures. [value] at the right; "›" is the chevron. */
    class Action(val title: String, val note: String?, val icon: Int = 0, val value: String = "›",
                 val onClick: (SettingsHost) -> Unit) : Option()

    /** A row that opens a list to pick one of: Update, On unlock. [notes] go under the choices. */
    class Value(val title: String, val note: String?, val icon: Int = 0, val choices: List<String>,
                val selected: Int, val notes: List<String?>? = null,
                val onChosen: (SettingsHost, Int) -> Unit) : Option()

    /** A row that opens a sheet of more rows: Calendar. [value] at the right; [rows] are read when it opens. */
    class Group(val title: String, val note: String?, val icon: Int = 0, val value: String,
                val rows: () -> List<Option>) : Option()

    /** A row that opens a list to tick any of: Calendars. [items] are each a name and its note. */
    class Checks(val title: String, val note: String?, val icon: Int = 0, val value: String,
                 val items: List<Pair<String, String?>>, val checked: List<Boolean>, val empty: String,
                 val onToggle: (SettingsHost, Int, Boolean) -> Unit) : Option()

    /** A row whose number is set on a slider in a sheet: Text weight. */
    class Slider(val title: String, val note: String?, val icon: Int = 0, val min: Int, val max: Int,
                 val step: Int, val value: Int, val onSet: (SettingsHost, Int) -> Unit) : Option()

    /** A row with a switch. */
    class Toggle(val title: String, val note: String?, val icon: Int = 0, val on: Boolean,
                 val onChange: (SettingsHost, Boolean) -> Unit) : Option()
}

/** What a row can ask of the app. */
interface SettingsHost {
    val context: Context

    /** The system picture picker; the pictures come back as Uri strings that stay readable. */
    fun pickImages(multiple: Boolean, onPicked: (List<String>) -> Unit)

    /** Android's permission dialog; [onResult] gets whether it was granted. */
    fun requestPermission(permission: String, onResult: (Boolean) -> Unit)

    /** A setting changed: draw and send again. */
    fun changed()
}

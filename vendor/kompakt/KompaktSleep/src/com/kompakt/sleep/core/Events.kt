package com.kompakt.sleep.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.text.format.DateUtils
import com.kompakt.sleep.R
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The calendar on the sleep screens: the next events, and the Calendar sheet Kompakt AOD and
 * Polaroid share. Which calendars, all-day events and titles are set once for both; each kind
 * keeps its own switch. Declined events never show.
 */
object Events {
    class Event(val title: String, val time: String)

    /** Calendar ids left out, so a calendar added later shows. */
    private const val KEY_HIDDEN = "calendar_hidden_ids"
    private const val KEY_ALL_DAY = "calendar_all_day"
    private const val KEY_NO_TITLES = "calendar_hide_titles"

    private const val ALL_DAY_SHOW = 0
    private const val ALL_DAY_HIDE = 1
    private const val ALL_DAY_FREE = 2
    private val ALL_DAY = listOf("Show", "Hide", "Free days only")
    private val ALL_DAY_NOTES = listOf("With the other events", "Timed events only",
        "When nothing else is left that day")

    fun allowed(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun hidden(c: Context): Set<String> = Screens.prefs(c).getStringSet(KEY_HIDDEN, null) ?: emptySet()
    private fun allDay(c: Context) = Screens.prefs(c).getInt(KEY_ALL_DAY, ALL_DAY_SHOW).coerceIn(ALL_DAY.indices)
    private fun noTitles(c: Context) = Screens.prefs(c).getBoolean(KEY_NO_TITLES, false)

    /** The next [count] that have not ended, from the calendars chosen. */
    fun next(c: Context, now: Long, count: Int): List<Event> {
        if (!allowed(c)) return emptyList()
        // Before the first unlock the calendar is locked: the events read last stand in.
        val rows = (if (Screens.unlocked(c)) read(c, now)?.also { save(c, it) } else saved(c))
            .orEmpty().filter { it.end > now }
        val mode = allDay(c)
        val kept = rows.filter {
            when {
                !it.allDay -> true
                mode == ALL_DAY_HIDE -> false
                mode == ALL_DAY_FREE -> !busy(rows, it, now)
                else -> true
            }
        }
        val busy = noTitles(c)
        return kept.take(count).map {
            Event(if (busy) "Busy" else it.title.ifEmpty { "(No title)" }, whenText(c, now, it.begin, it.end, it.allDay))
        }
    }

    /** An all-day event's day (today, if it began before) has a timed event still to come. */
    private fun busy(rows: List<Row>, day: Row, now: Long): Boolean {
        val start = maxOf(day.begin, startOfDay(now))
        val end = minOf(day.end, startOfDay(start, 1))
        return rows.any { !it.allDay && it.end > now && it.begin < end && it.end > start }
    }

    private fun startOfDay(t: Long, plusDays: Int = 0) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, plusDays)
    }.timeInMillis

    private class Row(val title: String, val begin: Long, val end: Long, val allDay: Boolean)

    /** Not yet ended, soonest first, from the calendars chosen; null without a calendar provider. */
    private fun read(c: Context, now: Long): List<Row>? = try {
        val hidden = hidden(c)
        val hideAllDay = allDay(c) == ALL_DAY_HIDE
        val rows = ArrayList<Row>()
        CalendarContract.Instances.query(c.contentResolver,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.VISIBLE, CalendarContract.Instances.CALENDAR_ID,
                CalendarContract.Instances.SELF_ATTENDEE_STATUS),
            now - DateUtils.DAY_IN_MILLIS, now + 30 * DateUtils.DAY_IN_MILLIS)?.use { cur ->
            while (cur.moveToNext()) {
                if (cur.getInt(4) == 0) continue
                if (cur.getLong(5).toString() in hidden) continue
                if (cur.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val allDay = cur.getInt(3) != 0
                if (allDay && hideAllDay) continue
                // All-day events are stored in UTC days: move them to the local day.
                val begin = if (allDay) localDay(cur.getLong(1)) else cur.getLong(1)
                val end = if (allDay) localDay(cur.getLong(2)) else cur.getLong(2)
                if (end <= now) continue
                rows.add(Row(cur.getString(0) ?: "", begin, end, allDay))
            }
        }
        rows.sortedBy { it.begin }
    } catch (e: RuntimeException) {
        null
    }

    /** Enough to fill the screen while events end before the unlock. */
    private const val SAVED_ROWS = 10
    private const val KEY_SAVED_ROWS = "calendar_last_events"

    private fun save(c: Context, rows: List<Row>) {
        val a = JSONArray()
        for (r in rows.take(SAVED_ROWS)) {
            a.put(JSONObject().put("t", r.title).put("b", r.begin).put("e", r.end).put("a", r.allDay))
        }
        Screens.prefs(c).edit().putString(KEY_SAVED_ROWS, a.toString()).apply()
    }

    private fun saved(c: Context): List<Row> = try {
        val a = JSONArray(Screens.prefs(c).getString(KEY_SAVED_ROWS, null) ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { Row(it.getString("t"), it.getLong("b"), it.getLong("e"), it.getBoolean("a")) }
    } catch (e: JSONException) {
        emptyList()
    }

    private fun localDay(utcMidnight: Long): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMidnight }
        return Calendar.getInstance().apply {
            clear()
            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    private fun whenText(c: Context, now: Long, begin: Long, end: Long, allDay: Boolean): String {
        val time = DateFormat.getTimeFormat(c)
        if (!allDay && begin <= now) return "Now, until ${time.format(Date(end))}"
        val day = when {
            DateUtils.isToday(begin) || (allDay && begin <= now) -> "Today"
            DateUtils.isToday(begin - DateUtils.DAY_IN_MILLIS) -> "Tomorrow"
            else -> DateFormat.format("EEE d MMM", Date(begin)).toString()
        }
        return if (allDay) "$day, all day" else "$day, ${time.format(Date(begin))}"
    }

    // ------------------------------------------------------------------ settings

    private class Cal(val id: String, val name: String, val account: String)

    /** The calendars the calendar app shows, by account; only they can have events here. */
    private fun calendars(c: Context): List<Cal> = try {
        val list = ArrayList<Cal>()
        c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME),
            "${CalendarContract.Calendars.VISIBLE} = 1", null,
            "${CalendarContract.Calendars.ACCOUNT_NAME}, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME}")?.use { cur ->
            while (cur.moveToNext()) {
                list.add(Cal(cur.getLong(0).toString(), cur.getString(1) ?: "Calendar", cur.getString(2) ?: ""))
            }
        }
        list
    } catch (e: RuntimeException) {
        emptyList()
    }

    /**
     * A kind's Calendar row: On or Off at the right, and the sheet with its switch ([showKey],
     * [what] under it) and the shared choices.
     */
    fun option(c: Context, showKey: String, what: String): Option.Group {
        val on = Screens.prefs(c).getBoolean(showKey, true) && allowed(c)
        return Option.Group("Calendar", if (allowed(c)) what else "Needs calendar access", R.drawable.ic_calendar,
            if (on) "On" else "Off") { rows(c, showKey, what) }
    }

    private fun rows(c: Context, showKey: String, what: String): List<Option> {
        val prefs = Screens.prefs(c)
        val allowed = allowed(c)
        val cals = if (allowed) calendars(c) else emptyList()
        val hidden = hidden(c)
        val shown = cals.count { it.id !in hidden }
        val calendarsValue = when {
            !allowed -> "All"
            shown == 0 -> "None"
            shown == cals.size -> "All"
            else -> "$shown of ${cals.size}"
        }
        return listOf(
            // A switch is on only with its access: without it nothing would be shown.
            Option.Toggle("Show events", if (allowed) what else "Needs calendar access", 0,
                prefs.getBoolean(showKey, true) && allowed) { host, on ->
                prefs.edit().putBoolean(showKey, on).apply()
                if (on && !allowed(c)) {
                    host.requestPermission(Manifest.permission.READ_CALENDAR) { host.changed() }
                } else {
                    host.changed()
                }
            },
            Option.Checks("Calendars", "Which ones the events come from", 0, calendarsValue,
                cals.map { it.name to it.account.takeIf { a -> a.isNotEmpty() && a != it.name } },
                cals.map { it.id !in hidden },
                if (allowed) "The calendar app shows no calendars" else "Needs calendar access") { host, i, on ->
                val set = hidden(c).toMutableSet()
                if (on) set.remove(cals[i].id) else set.add(cals[i].id)
                prefs.edit().putStringSet(KEY_HIDDEN, set).apply()
                host.changed()
            },
            Option.Value("All-day events", "Birthdays, holidays, days off", 0, ALL_DAY, allDay(c),
                ALL_DAY_NOTES) { host, picked ->
                prefs.edit().putInt(KEY_ALL_DAY, picked).apply()
                host.changed()
            },
            Option.Toggle("Hide titles", "Shows \"Busy\" instead of each event's name", 0, noTitles(c)) { host, on ->
                prefs.edit().putBoolean(KEY_NO_TITLES, on).apply()
                host.changed()
            })
    }
}

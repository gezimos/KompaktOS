package com.kompakt.sleep.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.provider.CalendarContract
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Notifications
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SleepScreen
import com.kompakt.sleep.core.SleepScreenApi
import com.kompakt.sleep.core.Weather
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

/**
 * Drawn by this app: the clock, the date, the next two calendar events and the newest
 * three notifications, each with its app's icon.
 */
object Aod2Screen : SleepScreen {
    override val id = "aod2"
    override val title = "Kompakt AOD"
    override val description = "Clock, weather, events and notifications"
    override val dynamic = true

    private const val KEY_MINUTES = "aod2_minutes"
    private const val KEY_CLOCK = "aod2_clock"
    private const val KEY_WEATHER = "aod2_weather"
    private const val KEY_CALENDAR = "aod2_calendar"
    private const val KEY_NOTIFICATIONS = "aod2_notifications"
    // SystemUI's clock face (DefaultClockProvider): its family, and the lock screen's axes, which
    // Kompakt's AOD draws too (FlexClockTextView); sizes are its 150 dp and 86 dp at 213 dpi.
    // The large one is a grid (FlexClockViewGroup): the hour's digits over the minute's, 8 dp apart.
    private const val CLOCK_FAMILY = "google-sans-flex-clock"
    private const val CLOCK_AXES = "'wght' 400, 'wdth' 85, 'ROND' 0"
    /** Axes of the saved clock face that this clock takes; Round stays 0 as on the lock screen (0091). */
    private val FACE_AXES = setOf("wght", "wdth", "slnt")
    private const val CLOCK_LARGE = 200f
    private const val CLOCK_SMALL = 112f
    private const val CLOCK_ROW_GAP = 11f
    // Where Android AOD and the lock screen put the clock: its digits start 95 px down.
    private const val TOP = 69f
    /** The bar beside an event, in place of an icon. */
    private const val BAR = 4f
    private const val BOTTOM = 28f
    private val UPDATES = listOf(1 to "1 min", 5 to "5 min", 15 to "15 min")

    private const val W = SleepScreenApi.WIDTH
    private const val H = SleepScreenApi.HEIGHT
    private const val MARGIN = 32f
    private const val EVENTS = 2
    private const val NOTIFICATIONS = 3

    private fun minutes(c: Context) = Screens.prefs(c).getInt(KEY_MINUTES, 1)

    fun calendarAllowed(c: Context) =
        c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    override fun draw(c: Context, now: Long): Bitmap {
        val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val ink = if (night) Color.WHITE else Color.BLACK
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (night) Color.BLACK else Color.WHITE)

        fun paint(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.LEFT
        }
        fun fit(text: CharSequence, p: TextPaint, width: Float) =
            TextUtils.ellipsize(text.toString().replace('\n', ' '), p, width, TextUtils.TruncateAt.END).toString()
        val full = W - 2 * MARGIN

        /**
         * Lines of text, each with its paint, as one block against the left margin; [top] is the
         * first baseline. [icon] leads the lines, centred on them, or a [bar] runs down beside
         * them; returns the block's bottom edge.
         */
        fun block(lines: List<Pair<String, TextPaint>>, top: Float, step: Float,
                  icon: Drawable? = null, iconSize: Int = 0, bar: Boolean = false): Float {
            val lead = when {
                icon != null -> iconSize + 14f
                bar -> BAR + 12f
                else -> 0f
            }
            val texts = lines.map { (t, p) -> fit(t, p, full - lead) to p }
            val textLeft = MARGIN + lead
            val firstTop = top + texts.first().second.fontMetrics.ascent
            val bottom = top + (texts.size - 1) * step + texts.last().second.fontMetrics.descent
            if (bar) canvas.drawRect(MARGIN, firstTop + 4f, MARGIN + BAR, bottom - 2f, Paint().apply { color = ink })
            icon?.let {
                val iconLeft = MARGIN.toInt()
                val iconTop = ((firstTop + bottom) / 2f - iconSize / 2f).toInt()
                it.mutate()
                it.setTint(ink)
                it.setBounds(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
                it.draw(canvas)
            }
            texts.forEachIndexed { i, (t, p) -> canvas.drawText(t, textLeft, top + i * step, p) }
            return bottom
        }

        val shown = if (show(c, KEY_NOTIFICATIONS)) Notifications.top(c, NOTIFICATIONS) else emptyList()

        // The clock as SystemUI's AOD draws it: its clock family at the lock screen's axes,
        // large without notifications and small with them.
        val large = shown.isEmpty()
        val clockPaint = paint(if (large) CLOCK_LARGE else CLOCK_SMALL, false).apply {
            typeface = Typeface.create(CLOCK_FAMILY, Typeface.NORMAL)
            fontVariationSettings = clockAxes(c)
        }
        val date = Date(now)
        val h24 = DateFormat.is24HourFormat(c)
        // Without the clock the date takes its place at the top.
        var y = TOP - 8f
        if (show(c, KEY_CLOCK)) y = TOP - clockPaint.fontMetrics.ascent
        if (show(c, KEY_CLOCK)) y = if (large) {
            // Two digits a row, each centred in a cell as wide as the widest digit.
            val digits = DateFormat.format(if (h24) "HHmm" else "hhmm", date).toString()
            val cell = "0123456789".maxOf { clockPaint.measureText(it.toString()) }
            val bounds = Rect().also { clockPaint.getTextBounds("0123456789", 0, 10, it) }
            val left = MARGIN
            val second = y + CLOCK_ROW_GAP - bounds.top
            digits.forEachIndexed { i, d ->
                val x = left + (i % 2) * cell + (cell - clockPaint.measureText(d.toString())) / 2f
                canvas.drawText(d.toString(), x, if (i < 2) y else second, clockPaint)
            }
            second + clockPaint.fontMetrics.descent
        } else {
            val clock = DateFormat.format(if (h24) "H:mm" else "h:mm", date).toString()
            block(listOf(clock to clockPaint), y, 0f)
        }
        val datePaint = paint(30f, false)
        y = block(listOf(DateFormat.format("EEEE, d MMMM", date).toString() to datePaint), y + 8f - datePaint.fontMetrics.ascent, 0f)

        // The weather under the date: the condition's icon beside the temperature, none if unknown.
        if (show(c, KEY_WEATHER)) Weather.now(c)?.let { w ->
            val p = paint(30f, true)
            val icon = Weather.icon(w)
            y = block(listOf("${w.temperature}°${w.unit}" to p), y + 14f - p.fontMetrics.ascent, 0f,
                if (icon != 0) c.getDrawable(icon) else null, 36)
        }

        // The next events, each with a bar down its side: title, then when.
        if (show(c, KEY_CALENDAR)) {
            val title = paint(23f, true)
            val time = paint(20f, false)
            for (e in events(c, now)) {
                y = block(listOf(e.title to title, e.time to time), y + 18f - title.fontMetrics.ascent, 25f,
                    bar = true)
            }
        }

        // The newest notifications, at the bottom: the app's icon beside its title over its message.
        // As many as fit under the rest; the newest last, nearest the bottom edge.
        val title = paint(23f, true)
        val text = paint(20f, false)
        val step = 25f
        val rowH = 70f
        val fits = ((H - BOTTOM - y - 16f) / rowH).toInt().coerceIn(0, shown.size)
        var row = H - BOTTOM - (fits - 1) * rowH - (step + text.fontMetrics.descent)
        for (n in shown.take(fits).reversed()) {
            val lines = listOf(n.title to title) +
                (if (n.text.isNotEmpty()) listOf(n.text to text) else emptyList())
            block(lines, row, step, n.icon, 34)
            row += rowH
        }
        return bitmap
    }

    /** On the clock: the start of the next step, so the time is right when it is painted. */
    override fun nextChange(c: Context, now: Long): Long {
        val step = minutes(c) * 60_000L
        return (now / step + 1) * step
    }

    override fun update(c: Context): Option.Value {
        val now = UPDATES.indexOfFirst { it.first == minutes(c) }.coerceAtLeast(0)
        return Option.Value("Update interval", "How often the clock updates", R.drawable.ic_update,
            UPDATES.map { it.second }, now) { host, picked ->
            Screens.prefs(c).edit().putInt(KEY_MINUTES, UPDATES[picked].first).apply()
            host.changed()
        }
    }

    override fun settings(c: Context): List<Option> = listOf(
        Option.Toggle("Clock", "The time, where Android AOD shows it", R.drawable.ic_clock, show(c, KEY_CLOCK)) { host, on ->
            setShow(c, KEY_CLOCK, on)
            host.changed()
        },
        Option.Toggle("Weather", weatherNote(c), R.drawable.ic_thermostat, show(c, KEY_WEATHER)) { host, on ->
            setShow(c, KEY_WEATHER, on)
            // At a Glance is a widget: Android asks once whether this app may host it. Not for Mudita Weather.
            if (on && !Weather.muditaInstalled(c)) {
                Weather.glanceBindIntent(c)?.let { runCatching { host.context.startActivity(it) } }
            }
            host.changed()
        },
        // A switch is on only with its access: without it nothing would be shown.
        Option.Toggle("Calendar", if (calendarAllowed(c)) "The next two events" else "Needs calendar access",
            R.drawable.ic_calendar, show(c, KEY_CALENDAR) && calendarAllowed(c)) { host, on ->
            setShow(c, KEY_CALENDAR, on)
            if (on && !calendarAllowed(c)) {
                host.requestPermission(Manifest.permission.READ_CALENDAR) { host.changed() }
            } else {
                host.changed()
            }
        },
        Option.Toggle("Notifications",
            if (Notifications.allowed(c)) "The newest three" else "Needs notification access",
            R.drawable.ic_notifications, show(c, KEY_NOTIFICATIONS) && Notifications.allowed(c)) { host, on ->
            setShow(c, KEY_NOTIFICATIONS, on)
            if (on && !Notifications.allowed(c)) Notifications.openAccess(host.context)
            host.changed()
        })

    private fun weatherNote(c: Context) = when (Weather.source(c)) {
        "Mudita Weather" -> "From Mudita Weather"
        "At a Glance" -> "From At a Glance"
        "Allow" -> "Needs At a Glance: turn on to allow"
        else -> "Needs Mudita Weather or At a Glance"
    }

    /** The weight and width picked for the lock screen clock, so this clock matches Android AOD's. */
    private fun clockAxes(c: Context): String = try {
        val axes = org.json.JSONObject(SleepScreenApi.state(c).clockFace ?: "").getJSONArray("axes")
        val picked = (0 until axes.length()).map { axes.getJSONObject(it) }
            .filter { it.getString("key") in FACE_AXES }
            .joinToString(", ") { "'${it.getString("key")}' ${it.getDouble("value")}" }
        if (picked.isEmpty()) CLOCK_AXES else "$picked, 'ROND' 0"
    } catch (e: Exception) {
        CLOCK_AXES
    }

    private fun show(c: Context, key: String) = Screens.prefs(c).getBoolean(key, true)
    private fun setShow(c: Context, key: String, on: Boolean) = Screens.prefs(c).edit().putBoolean(key, on).apply()

    // ------------------------------------------------------------------ events

    private class Event(val title: String, val time: String)

    /** The next [EVENTS] that have not ended, from the calendars shown in the calendar app. */
    private fun events(c: Context, now: Long): List<Event> {
        if (!calendarAllowed(c)) return emptyList()
        val out = ArrayList<Event>()
        try {
            CalendarContract.Instances.query(c.contentResolver,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
                    CalendarContract.Instances.VISIBLE),
                now - DateUtils.DAY_IN_MILLIS, now + 30 * DateUtils.DAY_IN_MILLIS)?.use { cur ->
                val rows = ArrayList<Triple<String, Long, Pair<Long, Boolean>>>()
                while (cur.moveToNext()) {
                    if (cur.getInt(4) == 0) continue
                    val allDay = cur.getInt(3) != 0
                    // All-day events are stored in UTC days: move them to the local day.
                    val begin = if (allDay) localDay(cur.getLong(1)) else cur.getLong(1)
                    val end = if (allDay) localDay(cur.getLong(2)) else cur.getLong(2)
                    if (end <= now) continue
                    rows.add(Triple(cur.getString(0) ?: "", begin, end to allDay))
                }
                rows.sortedBy { it.second }.take(EVENTS).forEach { (t, begin, rest) ->
                    out.add(Event(t.ifEmpty { "(No title)" }, whenText(c, now, begin, rest.first, rest.second)))
                }
            }
        } catch (e: RuntimeException) {
            // no calendar provider
        }
        return out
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
}

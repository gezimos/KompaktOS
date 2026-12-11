package com.kompakt.sleep.screens

import android.Manifest
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Notifications
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Pictures
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SleepScreen
import com.kompakt.sleep.core.SleepScreenApi
import java.io.File
import java.util.Date
import kotlin.math.roundToInt

/**
 * One picture in a white frame, as a Polaroid: the date and the battery above it; under it the
 * clock beside the next event, then a dashed line and the newest notification. Text is in the
 * system font at its weights, the clock in the lock screen's face, as Kompakt AOD draws it.
 * Size and weight apply to all of it.
 *
 * The idea is eckelhesten's (https://github.com/eckelhesten).
 */
object PolaroidScreen : SleepScreen {
    override val id = "polaroid"
    override val title = "Polaroid"
    override val description = "One picture with the time, an event and a notification"
    override val dynamic = true
    override val live = true

    private const val KEY_PICTURE = "polaroid_picture"
    private const val KEY_SHAPE = "polaroid_shape"
    private const val KEY_MINUTES = "polaroid_minutes"
    private const val KEY_CALENDAR = "polaroid_calendar"
    private const val KEY_NOTIFICATIONS = "polaroid_notifications"
    private const val KEY_SIZE = "polaroid_size"
    private const val KEY_WEIGHT = "polaroid_text_weight"
    private const val KEY_OUTLINE = "polaroid_outline"
    /** What the saved crop was made from: the picture and its height. */
    private const val KEY_CUT = "polaroid_cut"
    private const val CUT_FILE = "polaroid.png"

    private const val W = SleepScreenApi.WIDTH
    private const val H = SleepScreenApi.HEIGHT
    /** The frame: equal sides, room for the date and the battery on top; the bottom band takes the rest. */
    private const val SIDE = 24
    private const val TOP = 56
    private const val PHOTO_W = W - 2 * SIDE

    /** The picture's shape: its height at the full width of 432. */
    private val SHAPES = listOf("4:5" to 540, "3:4, taller" to 576)
    /** All text and the clock, by size and by weight (added to each one's own). */
    private val SIZES = listOf("Normal" to 1f, "Large" to 1.15f)
    /** The body text's weight; everything else keeps its difference from it, as 700 titles to 400 text. */
    private const val WEIGHT_BODY = 400
    private const val WEIGHT_DEFAULT = 430
    private val UPDATES = listOf(1 to "1 min", 5 to "5 min", 15 to "15 min")

    private const val CLOCK = 68f
    private const val SMALL = 18f
    private const val NOTE = 20f
    /** Added to the lock screen clock's weight. */
    private const val CLOCK_BOLDER = 150f
    private const val EVENT_TITLE = 22f
    /** The event's title baseline under its time's. */
    private const val EVENT_STEP = 30f
    private const val GAP_CLOCK = 22f
    private const val LINE = 2f
    /** Space from the line to the notification's cap top, and from its baseline to the edge. */
    private const val NOTE_ABOVE = 22f
    private const val NOTE_BELOW = 32f

    private fun prefs(c: Context) = Screens.prefs(c)
    private fun show(c: Context, key: String) = prefs(c).getBoolean(key, true)
    private fun minutes(c: Context) = prefs(c).getInt(KEY_MINUTES, 1)
    /** A shape no longer offered (5:6) falls back to 4:5. */
    private fun shape(c: Context) = prefs(c).getInt(KEY_SHAPE, 0).takeIf { it in SHAPES.indices } ?: 0
    private fun size(c: Context) = prefs(c).getInt(KEY_SIZE, 0).coerceIn(SIZES.indices)
    private fun weight(c: Context) = prefs(c).getInt(KEY_WEIGHT, WEIGHT_DEFAULT).coerceIn(100, 1000)
    private fun picture(c: Context): Uri? = prefs(c).getString(KEY_PICTURE, null)?.let(Uri::parse)

    override fun draw(c: Context, now: Long): Bitmap {
        val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val ink = if (night) Color.WHITE else Color.BLACK
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(if (night) Color.BLACK else Color.WHITE)
        val fill = Paint().apply { color = ink }

        // The system font at a weight, normal width.
        val base = Typeface.DEFAULT
        val scale = SIZES[size(c)].second
        val heavier = weight(c) - WEIGHT_BODY
        fun paint(size: Float, weight: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            val w = (weight + heavier).coerceIn(100, 1000)
            color = ink
            textSize = size * scale
            typeface = Typeface.create(base, w, false)
            fontVariationSettings = "'wght' $w"
        }
        fun fit(text: String, p: TextPaint, width: Float) =
            TextUtils.ellipsize(text.replace('\n', ' '), p, width, TextUtils.TruncateAt.END).toString()
        fun capHeight(p: Paint, s: String = "H") = Rect().also { p.getTextBounds(s, 0, s.length, it) }.let { -it.top.toFloat() }

        // The picture, cropped to the window; without one (or before it is saved) an empty outlined window.
        val photoH = SHAPES[shape(c)].second
        val bottom = H - TOP - photoH
        val photo = cut(c, photoH)
        photo?.let {
            canvas.drawBitmap(it, SIDE.toFloat(), TOP.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
            it.recycle()
        }
        if (photo == null || prefs(c).getBoolean(KEY_OUTLINE, false)) {
            canvas.drawRect(SIDE - 2f, TOP - 2f, SIDE + PHOTO_W + 2f, TOP + photoH + 2f,
                Paint().apply { color = ink; style = Paint.Style.STROKE; strokeWidth = 2f })
        }

        // Above it: the date on the left, the battery on the right.
        val top = paint(SMALL, 500)
        val topBase = TOP / 2f + 6f
        val battery = c.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        var dateWidth = PHOTO_W.toFloat()
        battery?.let {
            val text = "$it%"
            val w = top.measureText(text)
            canvas.drawText(text, W - SIDE - w, topBase, top)
            dateWidth -= w + 16f
        }
        val date = Date(now)
        canvas.drawText(fit(DateFormat.format("EEEE, d MMMM", date).toString(), top, dateWidth),
            SIDE.toFloat(), topBase, top)

        // Under it: the clock beside the next event; a line, then the newest notification.
        // The lock screen face at its own width, only heavier.
        val clockPaint = Aod2Screen.clockPaint(c, CLOCK * scale, ink, bolder = CLOCK_BOLDER + heavier)
        val time = DateFormat.format(if (DateFormat.is24HourFormat(c)) "H:mm" else "h:mm", date).toString()
        val timeBounds = Rect().also { clockPaint.getTextBounds(time, 0, time.length, it) }
        val digitH = capHeight(clockPaint, "0")
        val small = paint(SMALL, 400)
        val capH = capHeight(small)
        val noteText = paint(NOTE, 400)
        val noteBold = paint(NOTE, 600)
        val noteCap = capHeight(noteText)

        val event = if (show(c, KEY_CALENDAR)) Aod2Screen.events(c, now).firstOrNull() else null
        val note = if (show(c, KEY_NOTIFICATIONS)) Notifications.top(c, 1).firstOrNull() else null

        // The event: its time over its title; its height is the time's cap top to the title's baseline.
        val eventStep = EVENT_STEP * scale
        val eventH = if (event != null) capH + eventStep else 0f
        val contentH = maxOf(digitH, eventH)
        val band = (TOP + photoH).toFloat()

        // The notification sits close under the line, with a little more room under it; the clock
        // row takes the rest, with equal space above and below it.
        val contentTop = if (note != null) {
            val gap = (bottom - contentH - (LINE + NOTE_ABOVE + noteCap + NOTE_BELOW)) / 2f
            val lineY = (band + gap + contentH + gap).roundToInt().toFloat()
            line(canvas, lineY, fill)
            val base = (lineY + LINE + NOTE_ABOVE + noteCap).roundToInt().toFloat()
            val title = fit(note.title, noteBold, PHOTO_W.toFloat())
            canvas.drawText(title, SIDE.toFloat(), base, noteBold)
            val used = noteBold.measureText(title)
            val room = PHOTO_W - used - noteText.measureText("  ")
            if (title == note.title && note.text.isNotEmpty() && room > 20f) {
                canvas.drawText(fit(note.text, noteText, room), SIDE + used + noteText.measureText("  "), base, noteText)
            }
            band + gap
        } else {
            band + (bottom - contentH) / 2f
        }
        val mid = contentTop + contentH / 2f

        canvas.drawText(time, SIDE - timeBounds.left.toFloat(), (mid + digitH / 2f).roundToInt().toFloat(), clockPaint)

        if (event != null) {
            val x = maxOf(SIDE + timeBounds.width() + GAP_CLOCK, 190f)
            val width = W - SIDE - x
            val eventTop = mid - eventH / 2f
            canvas.drawText(fit(event.time, small, width), x, (eventTop + capH).roundToInt().toFloat(), small)
            val titlePaint = paint(EVENT_TITLE, 600)
            canvas.drawText(fit(event.title, titlePaint, width), x,
                (eventTop + capH + eventStep).roundToInt().toFloat(), titlePaint)
        }
        return bitmap
    }

    /** Dashes 8 on and 6 off, ending flush on both sides. */
    private fun line(canvas: Canvas, y: Float, fill: Paint) {
        val on = 8f
        val step = 14f
        val length = PHOTO_W.toFloat()
        val count = ((length - on) / step).toInt() + 1
        val spread = (length - on) / (count - 1)
        for (i in 0 until count) {
            val x = (SIDE + i * spread).roundToInt().toFloat()
            canvas.drawRect(x, y, x + on, y + LINE, fill)
        }
    }

    /**
     * The picture cropped to the window, kept in device storage: the clock is drawn every minute
     * and before the first unlock, when the photo itself cannot be read. Made again when the
     * picture or the shape changes.
     */
    private fun cut(c: Context, height: Int): Bitmap? {
        val uri = picture(c) ?: return null
        val key = "$uri|$height"
        val file = File(c.createDeviceProtectedStorageContext().filesDir, CUT_FILE)
        if (prefs(c).getString(KEY_CUT, null) == key && file.exists()) {
            BitmapFactory.decodeFile(file.path)?.let { return it }
        }
        if (!Screens.unlocked(c)) return null
        val made = Pictures.filled(c, uri, PHOTO_W, height) ?: return null
        try {
            file.outputStream().use { made.compress(Bitmap.CompressFormat.PNG, 100, it) }
            prefs(c).edit().putString(KEY_CUT, key).apply()
        } catch (e: Exception) {
            // Drawn from the photo again next time.
        }
        return made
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
            prefs(c).edit().putInt(KEY_MINUTES, UPDATES[picked].first).apply()
            host.changed()
        }
    }

    override fun settings(c: Context): List<Option> = listOf(
        Option.Action("Choose picture", if (picture(c) != null) "Yours is in use" else "None chosen yet",
            R.drawable.ic_picture) { host ->
            host.pickImages(multiple = false) { picked ->
                prefs(c).edit().putString(KEY_PICTURE, picked.first()).remove(KEY_CUT).apply()
                host.changed()
            }
        },
        Option.Value("Picture shape", "Width to height", R.drawable.ic_crop,
            SHAPES.map { it.first }, shape(c)) { host, picked ->
            prefs(c).edit().putInt(KEY_SHAPE, picked).apply()
            host.changed()
        },
        Option.Toggle("Picture outline", "A line around it, for photos with white edges",
            R.drawable.ic_brush, prefs(c).getBoolean(KEY_OUTLINE, false)) { host, on ->
            prefs(c).edit().putBoolean(KEY_OUTLINE, on).apply()
            host.changed()
        },
        // A switch is on only with its access: without it nothing would be shown.
        Option.Toggle("Calendar", if (Aod2Screen.calendarAllowed(c)) "The next event, beside the clock" else "Needs calendar access",
            R.drawable.ic_calendar, show(c, KEY_CALENDAR) && Aod2Screen.calendarAllowed(c)) { host, on ->
            prefs(c).edit().putBoolean(KEY_CALENDAR, on).apply()
            if (on && !Aod2Screen.calendarAllowed(c)) {
                host.requestPermission(Manifest.permission.READ_CALENDAR) { host.changed() }
            } else {
                host.changed()
            }
        },
        Option.Toggle("Notifications",
            if (Notifications.allowed(c)) "The newest one, under a line" else "Needs notification access",
            R.drawable.ic_notifications, show(c, KEY_NOTIFICATIONS) && Notifications.allowed(c)) { host, on ->
            prefs(c).edit().putBoolean(KEY_NOTIFICATIONS, on).apply()
            if (on && !Notifications.allowed(c)) Notifications.openAccess(host.context)
            host.changed()
        },
        Option.Value("Text size", "All text and the clock", R.drawable.ic_text_size,
            SIZES.map { it.first }, size(c)) { host, picked ->
            prefs(c).edit().putInt(KEY_SIZE, picked).apply()
            host.changed()
        },
        Option.Slider("Text weight", "All text and the clock",
            R.drawable.ic_text_weight, 100, 1000, 10, weight(c)) { host, w ->
            prefs(c).edit().putInt(KEY_WEIGHT, w).apply()
            host.changed()
        })
}

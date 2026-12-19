package com.kompakt.service.switcher

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kompakt.service.AppLook
import com.kompakt.service.EinkAppWatcher
import com.kompakt.service.KompaktActivity
import com.kompakt.service.PanelScreen
import com.kompakt.service.Prefs
import com.kompakt.service.R
import com.kompakt.service.Sysfs
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Kompakt Switcher, what the Recents key opens: the open apps, with Android's Settings at the end of
 * the footer. The e-ink controls are Kompakt Control's (controls/). It closes whenever it leaves the
 * screen, so it opens fresh every time.
 */
class SwitcherActivity : PanelScreen() {

    private val handler = Handler(Looper.getMainLooper())
    /** The footer's Clear all, shown while there are apps to close. */
    private var clearAll: View? = null

    private var recents: RecentsList? = null
    /** Page 0 holds the newest apps. */
    private var page = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askedAt = 0L
        // A second press came before it was up, and switched apps: it is not wanted.
        if (dropped) {
            dropped = false
            finish()
            return
        }
        shown = this
        panelContent()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
        ) { close() }
        showRecents()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        askedAt = 0L
        page = 0
        showRecents()
    }

    override fun onDestroy() {
        if (shown === this) shown = null
        super.onDestroy()
    }

    // ----------------------------------------------------------------- page

    private fun showRecents() {
        body.removeAllViews()
        recents = null
        clearAll = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val list = RecentsList()
            recents = list
            addView(header(R.string.tab_recents) { recentsMenu() })
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            val clear = footerButton(R.string.switcher_clear_all, 0, R.string.switcher_clear_all) {
                list.closeAll()
            }
            clearAll = clear
            addView(footer(
                footerButton(0, R.drawable.ic_kompakt, R.string.app_name) { start(kompakt()) },
                clear,
                settingsButton(),
            ))
        }
        body.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /**
     * The page's name, as the Kompakt and Sleep apps head theirs (titleBar): plain and large, and
     * at the right the Kompakt app's ⋮, which opens a sheet of shortcuts.
     */
    private fun header(title: Int, menu: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The right gutter gives up the 8 dp the 40 dp button adds around its 24 dp glyph.
            setPadding(dp(GUTTER), dp(4), dp(GUTTER) - dp(8), 0)
        }
        row.addView(TextView(this).apply {
            text = getString(title)
            textSize = 26f
            setTextColor(INK)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_more_vert)
            imageTintList = ColorStateList.valueOf(INK)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = getString(R.string.more_options)
            setOnClickListener { menu() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        return row
    }

    private class Shortcut(val title: String, val note: String, val icon: Int, val intent: Intent)

    /** The ⋮ sheet, as the Kompakt app's: one row per shortcut, each with its chevron. */
    private fun menuSheet(items: List<Shortcut>): LinearLayout {
        val column = sheetColumn(getString(R.string.more_options), "")
        val dialog = showSheet(column)
        items.forEach { item ->
            column.addView(valueRow(item.title, "›", item.note, item.icon) {
                dialog.dismiss()
                start(item.intent)
            })
        }
        return column
    }

    private fun recentsMenu() {
        val column = menuSheet(listOf(
            Shortcut(getString(R.string.switcher_all_apps), getString(R.string.switcher_all_apps_short),
                R.drawable.ic_apps, Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS)),
            Shortcut(getString(R.string.switcher_battery), getString(R.string.switcher_battery_short),
                R.drawable.ic_battery, Intent(Intent.ACTION_POWER_USAGE_SUMMARY)),
            Shortcut(getString(R.string.bg_section), getString(R.string.switcher_speedguard_short),
                R.drawable.ic_speed, kompakt(KompaktActivity.TAB_NAME_SPEED)),
            Shortcut(getString(R.string.switcher_running), getString(R.string.switcher_running_short),
                R.drawable.ic_memory, runningServices()),
        ))
        // The list's own order, last so the shortcuts keep their places; the list behind follows at once.
        column.addView(switchRow(getString(R.string.switcher_newest_top), Prefs.recentsNewestTop(this), { on ->
            Prefs.setRecentsNewestTop(this, on)
            page = 0
            recents?.fill()
        }, getString(R.string.switcher_newest_top_short), R.drawable.ic_swap))
    }

    /**
     * Android's Settings, at the end of the open apps' footer. On its main page: without CLEAR_TASK a
     * Settings left open on a sub-page comes back on that page.
     */
    private fun settingsButton() = footerButton(0, R.drawable.ic_settings, R.string.tab_settings) {
        start(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    // --------------------------------------------------------------- recents

    /**
     * The open apps in pages that fill the list exactly (Paging), the newest at the bottom, or at the
     * top with Newest at the top (Prefs.recentsNewestTop); a spark marks it either way. The
     * rows are one outlined stack, as the notifications are, and the footer's Clear all closes them all.
     * Tap opens, the X or a sideways swipe closes. Tap opens, a sideways swipe closes (the outline turns to dashes as it
     * goes, as a swiped notification's does), a hold opens App info, a vertical drag turns the page.
     */
    private inner class RecentsList : LinearLayout(this@SwitcherActivity) {

        private var tasks: List<Tasks.Task> = emptyList()
        private var perPage = 1
        private val rows = ArrayList<View>()

        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var row: View? = null
        /** The touched row's task. */
        private var item: Tasks.Task? = null
        /** The touch began on the row's X. */
        private var crossDown = false
        /** 0 undecided, 1 sideways (close), 2 up or down (page). */
        private var mode = 0
        private var held = false
        private var velocity: VelocityTracker? = null
        private val hold = Runnable {
            held = true
            item?.let { appDetails(it.pkg) }
        }

        // The notification outline: 2 px of ink, 12 dp outer corners, dashes of 10 on 8 px.
        private val stroke = 2f
        private val radius = dp(12).toFloat()
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dashes = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        /** The row being swiped and how far, in eighths of the way to closing it. */
        private var swiped: View? = null
        private var swipeStep = 0
        private var swipeRight = true

        init {
            orientation = VERTICAL
            gravity = Gravity.BOTTOM
            // As the notification shade: 16 dp in at the sides and 16 dp under the status bar
            // (NotificationsShadeOverlay, notification_side_paddings); the footer is below.
            setPadding(dp(16), dp(16), dp(16), 0)
        }

        /** The height changed: the rows go in before the next frame, so it never shows without them. */
        private var refill = false
        private val beforeDraw = ViewTreeObserver.OnPreDrawListener {
            if (!refill) return@OnPreDrawListener true
            refill = false
            fill()
            // This frame was laid out without the rows: skip it, the next one has them.
            false
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnPreDrawListener(beforeDraw)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(beforeDraw)
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (h != oldh) refill = true
        }

        fun fill() {
            if (recents !== this || height <= 0) return
            tasks = Tasks.list(taskId)
            swiped = null
            swipeStep = 0
            clearAll?.visibility = if (tasks.isEmpty()) View.INVISIBLE else View.VISIBLE
            if (tasks.isEmpty()) {
                removeAllViews()
                rows.clear()
                addView(TextView(context).apply {
                    setText(R.string.switcher_empty)
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTextColor(INK)
                }, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                return
            }
            // The page shows once, complete: the ink icons first.
            val infos = tasks.mapNotNull { appInfo(it.pkg) } + applicationInfo
            if (!AppLook.ready(infos, INK)) {
                AppLook.load(packageManager, infos, INK, { appIconBitmap(it) }) {
                    this@SwitcherActivity.handler.post { fill() }
                }
                return
            }
            // Newest at the top: newest first, page 0 starts with it and the rows start at the top.
            // Otherwise oldest first: page 0 ends with the newest and the rows end at the bottom.
            val top = Prefs.recentsNewestTop(context)
            gravity = if (top) Gravity.TOP else Gravity.BOTTOM
            val items = if (top) tasks else tasks.reversed()
            val inner = height - paddingTop - paddingBottom
            perPage = Paging.perPage(inner, minRow())
            val slots = Paging.slots(inner, perPage)
            page = page.coerceIn(0, Paging.pages(items.size, perPage) - 1)
            val range = if (top) Paging.rangeFromTop(items.size, perPage, page)
                else Paging.range(items.size, perPage, page)
            val showing = range.map { items[it] }
            val newest = tasks.first()
            removeAllViews()
            rows.clear()
            // Rows share one line, as stacked notifications do: each after the first starts on the
            // bottom edge of the one above. A row's height goes by its place on a full page, so a
            // short page's rows match the full ones.
            val seam = stroke.toInt()
            showing.forEachIndexed { i, t ->
                val slot = if (top) slots[perPage - 1 - i] else slots[showing.size - 1 - i]
                val h = slot + if (i > 0) seam else 0
                val v = appRow(t, t === newest)
                rows.add(v)
                addView(v, LayoutParams(MATCH_PARENT, h).apply { if (i > 0) topMargin = -seam })
            }
        }

        fun turn(by: Int) {
            val pages = Paging.pages(tasks.size, perPage)
            val next = (page + by).coerceIn(0, pages - 1)
            if (next == page) return
            page = next
            fill()
        }

        /** The smallest row that holds two lines of text, and never under 64 dp. */
        private fun minRow(): Int {
            val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            val title = nameView("Ag").apply { measure(any, any) }
            val note = noteView("Ag").apply { measure(any, any) }
            return maxOf(dp(64), title.measuredHeight + note.measuredHeight + dp(16))
        }

        private fun appRow(t: Tasks.Task, newest: Boolean): View {
            val look = appInfo(t.pkg)?.let { AppLook.get(it, INK) }
            val name = look?.label ?: t.pkg
            return line(name, whenText(t.lastActive), look?.icon, getString(R.string.switcher_close, name), newest)
                .apply { tag = t }
        }

        /** Whether [x] falls on [row]'s X, its last child. */
        private fun onCross(row: View?, x: Float): Boolean {
            val r = row as? LinearLayout ?: return false
            val cross = r.getChildAt(r.childCount - 1) ?: return false
            return x >= r.left + cross.left && x < r.left + cross.right
        }

        private fun close(t: Tasks.Task) {
            Tasks.close(t)
            fill()
        }

        fun closeAll() {
            tasks.forEach { Tasks.close(it) }
            Log.i(Sysfs.TAG, "kompakt-switcher: closed all ${tasks.size}")
            page = 0
            fill()
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (rows.isEmpty()) return
            pen.pathEffect = null
            pen.strokeWidth = stroke
            pen.color = INK
            rows.forEachIndexed { i, v -> canvas.drawPath(edge(i, v), pen) }
            // The swiped row last, over the lines it shares: paper over its outline, then dashes,
            // that far across from the side the swipe leaves.
            val s = swiped ?: return
            val i = rows.indexOf(s)
            if (swipeStep == 0 || i < 0) return
            val path = edge(i, s)
            val reach = s.width * swipeStep / SWIPE_STEPS
            canvas.save()
            if (swipeRight) canvas.clipRect(s.left, s.top - 2, s.left + reach, s.bottom + 2)
            else canvas.clipRect(s.right - reach, s.top - 2, s.right, s.bottom + 2)
            pen.strokeWidth = stroke + 2f
            pen.color = PAPER
            canvas.drawPath(path, pen)
            pen.pathEffect = dashes
            pen.strokeWidth = stroke
            pen.color = INK
            canvas.drawPath(path, pen)
            canvas.restore()
        }

        /** Row [i]'s outline, with the round corners at the top and the bottom of the stack. */
        private fun edge(i: Int, v: View): Path {
            val top = if (i == 0) radius else 0f
            val bottom = if (i == rows.size - 1) radius else 0f
            val half = stroke / 2f
            return Path().apply {
                addRoundRect(RectF(v.left + half, v.top + half, v.right - half, v.bottom - half),
                    floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom), Path.Direction.CW)
            }
        }

        /** Dashes [v]'s outline as far as the swipe has gone, in eighths; null puts it back. */
        private fun swipe(v: View?, dx: Float) {
            val step = if (v == null || v.width <= 0) 0
                else (minOf(1f, abs(dx) / (v.width * SWIPE_FAR)) * SWIPE_STEPS).roundToInt()
            val right = dx >= 0
            if (v === swiped && step == swipeStep && (step == 0 || right == swipeRight)) return
            swiped = v
            swipeStep = step
            swipeRight = right
            invalidate()
        }

        /** As a notification: past 60% of the row, or flung the same way faster than 500 dp a second. */
        private fun gone(dx: Float, vx: Float, w: Int) =
            abs(dx) > SWIPE_FAR * w || (abs(vx) > dp(500) && (vx > 0) == (dx > 0))

        private fun rowAt(y: Float): View? = rows.firstOrNull { y >= it.top && y < it.bottom }

        // The rows have nothing to tap of their own: every touch is a gesture of the list.
        override fun onInterceptTouchEvent(ev: MotionEvent) = true

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
            tracker.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    row = rowAt(ev.y)
                    item = row?.tag as? Tasks.Task
                    crossDown = onCross(row, ev.x)
                    mode = 0
                    held = false
                    if (item != null && !crossDown) postDelayed(hold, HOLD_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (mode == 0 && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                        removeCallbacks(hold)
                        mode = if (abs(dx) > abs(dy) && item != null) 1 else 2
                    }
                    if (mode == 1) swipe(row, dx)
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(hold)
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    tracker.computeCurrentVelocity(1000)
                    val t = item
                    val r = row
                    when {
                        mode == 1 && r != null && t != null && gone(dx, tracker.xVelocity, r.width) -> close(t)
                        mode == 1 -> swipe(null, 0f)
                        // A swipe toward the older apps shows them: up with the newest at the
                        // bottom, down with Newest at the top.
                        mode == 2 && abs(dy) > dp(40) ->
                            turn(if ((dy < 0) != Prefs.recentsNewestTop(context)) +1 else -1)
                        mode == 0 && !held && t != null && crossDown -> close(t)
                        mode == 0 && !held && t != null -> open(t)
                    }
                    end()
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    swipe(null, 0f)
                    end()
                }
            }
            return true
        }

        private fun end() {
            row = null
            item = null
            velocity?.recycle()
            velocity = null
        }
    }

    /**
     * One row of the list: the ink icon, the name over its note, the X. The list adds the outline.
     * The newest app's note ends with the spark.
     */
    private fun line(title: String, note: String, icon: android.graphics.Bitmap?, closeLabel: String,
                     newest: Boolean): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The notifications' inner margin; the X's target brings its cross 16 dp in at the end.
            setPadding(dp(16), 0, dp(2), 0)
        }
        row.addView(ImageView(this).apply {
            icon?.let { setImageBitmap(it) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(16) })
        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(nameView(title))
        if (newest) {
            val noteLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (note.isNotEmpty()) noteLine.addView(noteView(note))
            noteLine.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_spark)
                imageTintList = ColorStateList.valueOf(INK)
                contentDescription = getString(R.string.switcher_most_recent)
            }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { if (note.isNotEmpty()) marginStart = dp(4) })
            lines.addView(noteLine)
        } else if (note.isNotEmpty()) {
            lines.addView(noteView(note))
        }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        // A 20 dp cross in a 48 dp target. The list takes the taps (RecentsList.onCross).
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(INK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(14)
            setPadding(pad, pad, pad, pad)
            contentDescription = closeLabel
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        return row
    }

    /** An app's name: a notification title's font and weight, at the Kompakt app's size. */
    private fun nameView(text: String) = TextView(this).apply {
        setTextAppearance(com.android.internal.R.style.TextAppearance_DeviceDefault_Notification_Title)
        textSize = 16f
        setTextColor(INK)
        this.text = text
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    /** How long ago the app was used: "Now", then "5 min. ago" in the phone's language. */
    private fun whenText(lastActive: Long): String {
        val ago = SystemClock.elapsedRealtime() - lastActive
        // From before this boot, or never set: no time worth showing.
        if (lastActive <= 0 || ago < 0) return ""
        if (ago < DateUtils.MINUTE_IN_MILLIS) return getString(R.string.switcher_now)
        val now = System.currentTimeMillis()
        return DateUtils.getRelativeTimeSpanString(now - ago, now, DateUtils.MINUTE_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    }

    private fun open(t: Tasks.Task) {
        Log.i(Sysfs.TAG, "kompakt-switcher: open ${t.pkg}")
        if (Tasks.open(this, t)) return
        // Its task is gone: start the app instead.
        packageManager.getLaunchIntentForPackage(t.pkg)?.let { start(it) }
    }

    private fun appDetails(pkg: String) =
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)))

    companion object {
        /** Opens it over [over], or the app in front: the Recents key, and Kompakt Control's Recents. Main thread only. */
        fun open(c: Context, over: String? = null) {
            // Recents before the first unlock is the lock screen's; our settings are not readable yet.
            if (c.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
            // BOOT_COMPLETED starts the watcher, up to 15 s after the unlock; until then it knows no app.
            EinkAppWatcher.start(c)
            val from = over ?: EinkAppWatcher.topNow()
            openedOver = from
            Log.i(Sysfs.TAG, "kompakt-switcher: open, from $from")
            val intent = Intent(c, SwitcherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            asked()
            c.startActivity(intent, PanelScreen.noSplash(c))
        }

        /** The app it was last opened over, for a second Recents press. */
        var openedOver: String? = null
            private set

        /** The switcher on screen, for a second Recents press. Main thread only. */
        var shown: SwitcherActivity? = null
            private set

        /** When the service last started it, until it is up; 0 when nothing is on its way. */
        private var askedAt = 0L
        private var dropped = false

        /** The service is starting it. Main thread only, as the rest. */
        fun asked() {
            askedAt = SystemClock.elapsedRealtime()
            dropped = false
        }

        /** Started and not up yet. A start that never comes stops counting after two seconds. */
        fun starting() = askedAt != 0L && SystemClock.elapsedRealtime() - askedAt < 2000

        /** A second press switched apps before it was up: it finishes as soon as it is created. */
        fun drop() {
            if (starting()) dropped = true
            askedAt = 0L
        }

        private const val HOLD_MS = 500L
        /** A swipe closes past this share of the row, and its outline is all dashes there (SystemUI's SwipeHelper). */
        private const val SWIPE_FAR = 0.6f
        private const val SWIPE_STEPS = 8
    }
}

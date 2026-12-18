package com.kompakt.service.controls

import android.app.ActivityManager
import android.app.StatusBarManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.os.UserManager
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ImageSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kompakt.service.AppInk
import com.kompakt.service.AppInvert
import com.kompakt.service.Eink
import com.kompakt.service.EinkAppWatcher
import com.kompakt.service.Flash
import com.kompakt.service.Ours
import com.kompakt.service.PagedColumn
import com.kompakt.service.PanelScreen
import com.kompakt.service.Prefs
import com.kompakt.service.R
import com.kompakt.service.StepSlider
import com.kompakt.service.Sysfs
import kotlin.math.roundToInt

/**
 * Kompakt Control: the e-ink controls for the app it was opened over, or the master ones, in
 * quick settings' parts. Quick settings' E-ink controls and the fingerprint sensor open it; it is
 * not part of Kompakt Switcher. It closes whenever it leaves the screen.
 */
class ControlsActivity : PanelScreen() {

    /** The app it was opened over. Null over no app: Master only. */
    private var from: String? = null
    private var fromLabel: String? = null
    /** Started by quick settings or the Recents key (no EXTRA_FROM); the shade may be open over it. */
    private var fromQs = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askedAt = 0L
        shown = this
        takeFrom(intent)
        panelContent()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
        ) { close() }
        refresh()
        if (fromQs) closeShadeAfterFrame()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Holding Recents again (0196) closes it.
        if (intent.getBooleanExtra(EXTRA_TOGGLE, false)) {
            close()
            return
        }
        askedAt = 0L
        takeFrom(intent)
        refresh()
        if (fromQs) closeShadeAfterFrame()
    }

    override fun onDestroy() {
        if (shown === this) shown = null
        super.onDestroy()
    }

    private fun takeFrom(intent: Intent?) {
        fromQs = intent?.hasExtra(EXTRA_FROM) != true
        from = if (!fromQs) intent?.getStringExtra(EXTRA_FROM) else underneath()
        fromLabel = from?.let { appInfo(it)?.loadLabel(packageManager)?.toString() }
    }

    /**
     * Quick settings stays open over the start (0194) and is closed here once this has a frame, so
     * the panel goes from quick settings to this with no frame of the app between.
     */
    private fun closeShadeAfterFrame() {
        val decor = window.decorView
        decor.post {
            decor.viewTreeObserver.registerFrameCommitCallback {
                try {
                    getSystemService(StatusBarManager::class.java)?.collapsePanels()
                } catch (t: Throwable) {
                    Log.w(Sysfs.TAG, "kompakt-control: cannot close quick settings, ${t.javaClass.simpleName}")
                }
            }
            decor.invalidate()
        }
    }

    /**
     * Quick settings' E-ink controls (0194) and the Recents key's hold (0196) start it with no app: the task it
     * opened over, Home too. The watcher must run for it to apply anything.
     */
    private fun underneath(): String? {
        EinkAppWatcher.start(this)
        val app = try {
            getSystemService(ActivityManager::class.java)?.getRunningTasks(2)
                ?.firstOrNull { it.taskId != taskId }?.topActivity?.packageName
        } catch (t: Throwable) {
            null
        }
        Log.i(Sysfs.TAG, "kompakt-control: open from quick settings or the Recents key, from $app")
        return app
    }

    /** The page, then the footer: quick settings, the mode the app runs in and the Kompakt app. */
    private fun refresh() {
        body.removeAllViews()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(controls(), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        column.addView(footer(
            footerButton(0, R.drawable.ic_quick_settings, R.string.controls_quick_settings) { quickSettings() },
            modeButton(),
            footerButton(0, R.drawable.ic_kompakt, R.string.app_name) { start(kompakt()) },
        ))
        body.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** Back to quick settings, where its button opened this; the panel covers the close. */
    private fun quickSettings() {
        try {
            getSystemService(StatusBarManager::class.java)?.expandSettingsPanel()
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "kompakt-control: quick settings failed, ${t.javaClass.simpleName}")
        }
        close()
    }

    /**
     * The mode the app underneath runs in, picked as the per-app watcher picks it, with its icon
     * before it. Only shown: it does nothing on a tap.
     */
    private fun modeButton(): View {
        val app = from
        // On Master, the master mode.
        val mode = (if (app != null && onAppTab() && Prefs.perAppEnabled(this)) Prefs.appMode(this, app)
                    else Prefs.mode(this))
            .let { if (Eink.usable(it)) it else "quality" }
        val label = Eink.label(mode)
        return footerButton(0, 0, R.string.tab_controls) {}.apply {
            isClickable = false
            isFocusable = false
            val glyph = getDrawable(Eink.icon(mode))?.mutate()?.apply {
                setBounds(0, 0, dp(20), dp(20))
                setTint(INK)
            }
            text = if (glyph == null) label else SpannableString("  $label").apply {
                setSpan(ImageSpan(glyph, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            contentDescription = getString(R.string.eink_section_named, label)
        }
    }

    /** It shows the app's tab, not Master: the one used last, and Master with no app. */
    private fun onAppTab(): Boolean = from != null &&
        !getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_MASTER, false)

    /** The app's tab or Master, opening on the one used last. */
    private fun controls(): View {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val app = from
        val onApp = onAppTab()
        val labels = listOfNotNull(app?.let { fromLabel ?: it }, getString(R.string.switcher_master))
        column.addView(sliderTabs(labels, if (onApp || app == null) 0 else 1) { i ->
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MASTER, app == null || i == 1).apply()
            refresh()
        })
        val page = PagedColumn(this)
        if (onApp && app != null) appControls(page, app) else master(page)
        column.addView(page, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return column
    }

    /** The master mode and its dither pattern. */
    private fun master(page: PagedColumn) {
        // A saved mode this phone cannot do runs as quality (Eink.setMode), so say that.
        val mode = Prefs.mode(this).let { if (Eink.usable(it)) it else "quality" }
        page.add(modeTiles(mode) { key ->
            Prefs.setMode(this, key)
            applyNow(flash = true)
            refresh()
        })
        // The Kompakt app's sheet. The app underneath may keep a pattern of its own, so each pick
        // is followed by the app's own steps.
        if (Ours.vendor()) page.add(tileRow(patternTile(Eink.PATTERNS[Prefs.pattern(this)] ?: "") {
            patternSheet(onPick = { applyNow(flash = false) }, onDismiss = { refresh() })
        }))
        page.add(speedTiles())
    }

    /**
     * The Kompakt app's two speed rows (Advanced) as wide tiles, the speed under the name; a tap
     * opens a sheet of the steps. They hold for every app, so they are on Master.
     */
    private fun speedTiles(): View {
        val fast = Prefs.fastSteps(this)
        val text = Prefs.textSteps(this)
        return tileRow(
            wideTile(getString(R.string.switcher_fast_speed), getString(R.string.switcher_pushes, fast),
                R.drawable.ic_speed, false) {
                speedSheet(getString(R.string.fast_speed_section), getString(R.string.fast_speed_short),
                    Eink.FAST_STEPS, fast) { Prefs.setFastSteps(this, it) }
            },
            wideTile(getString(R.string.switcher_text_speed), getString(R.string.switcher_pushes, text),
                R.drawable.ic_notes, false) {
                speedSheet(getString(R.string.text_speed_section), getString(R.string.text_speed_short),
                    Eink.TEXT_STEPS.keys.toList(), text) { Prefs.setTextSteps(this, it) }
            },
        )
    }

    /**
     * The Kompakt app's slider (Advanced) in a sheet; each pick applies both speeds as the app
     * does, and the tiles show the new values when the sheet closes.
     */
    private fun speedSheet(title: String, note: String, steps: List<Int>, now: Int,
                           save: (Int) -> Unit) {
        val column = sheetColumn(title, note)
        column.addView(StepSlider(this, steps.map { it.toString() },
            steps.indexOf(now).coerceAtLeast(0), INK, PAPER) { i ->
            save(steps[i])
            Eink.setSpeeds(Prefs.fastSteps(this), Prefs.textSteps(this))
            // As a mode change: flush what the old setting left.
            Flash.show(applicationContext)
        }.apply { setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8)) })
        showSheet(column).setOnDismissListener { refresh() }
    }

    /**
     * The app's own mode, its pattern while the mode dithers, invert and ink. With no mode of its
     * own it follows the master (the Master tab) and no tile is chosen; tapping the chosen
     * tile again goes back to that.
     */
    private fun appControls(page: PagedColumn, app: String) {
        val mode = Prefs.appMode(this, app)
        val own = Prefs.appModeIsOwn(this, app)
        page.add(modeTiles(if (own) mode else null) { key ->
            if (own && key == mode) {
                Prefs.setAppMode(this, app, null)
            } else {
                Prefs.setAppMode(this, app, key)
                // A mode of its own does nothing while per-app modes are off.
                if (!Prefs.perAppEnabled(this)) Prefs.setPerAppEnabled(this, true)
            }
            applyNow(flash = true)
            refresh()
        })
        if (Ours.vendor() && Eink.dithers(mode)) {
            page.add(tileRow(patternTile(Prefs.appPatternOwn(this, app)?.let { Eink.PATTERNS[it] }
                ?: getString(R.string.app_pattern_default)) {
                pickPattern(app) {
                    applyNow(flash = false)
                    refresh()
                }
            }))
        }
        // The two that are not panel modes.
        val invert = AppInvert.wanted(this, app)
        val ink = AppInk.wanted(this, app)
        page.add(tileRow(
            wideTile(getString(R.string.app_invert_row), null, R.drawable.ic_invert, invert) {
                AppInvert.setWanted(this, app, !invert)
                applyNow(flash = false)
                refresh()
            },
            wideTile(getString(R.string.switcher_ink_short), null, R.drawable.ic_bw, ink) {
                AppInk.setWanted(this, app, !ink)
                refresh()
            },
        ))
    }

    /** The dither pattern as a tile the width of the grid, its name under the label; a tap opens the sheet. */
    private fun patternTile(value: String, onClick: () -> Unit) =
        wideTile(getString(R.string.pattern_section), value, R.drawable.ic_grain, false, onClick)

    // ------------------------------------------------- quick settings' parts

    /**
     * The e-ink modes as quick settings' small tiles, four to a row, the chosen one in ink. Fast,
     * soft is left out here; a phone left on it shows no tile chosen.
     */
    private fun modeTiles(chosen: String?, onPick: (String) -> Unit): View =
        tileRow(*MODES.map { key ->
            val on = key == chosen
            val usable = Eink.usable(key)
            FrameLayout(this).apply {
                background = qsTile(on)
                contentDescription = Eink.label(key)
                setOnClickListener {
                    if (usable) onPick(key)
                    else needsSheet(Eink.label(key), einkNote(key), Eink.NEEDS.getValue(key))
                }
                addView(ImageView(this@ControlsActivity).apply {
                    setImageResource(Eink.icon(key))
                    imageTintList = ColorStateList.valueOf(if (on) PAPER else INK)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(qdp(32), qdp(32), Gravity.CENTER))
            }
        }.toTypedArray())

    /**
     * Quick settings' grid, one row: tiles 72 dp high, 8 dp apart and 8 dp between rows
     * (qs_tile_margin_horizontal and _vertical), 16 dp in from the sides. The tiles share the
     * width, so four small ones are one column each, two wide ones two and one alone all four.
     */
    private fun tileRow(vararg tiles: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(qdp(16), 0, qdp(16), qdp(8))
        tiles.forEachIndexed { i, tile ->
            addView(tile, LinearLayout.LayoutParams(0, qdp(72), 1f).apply { if (i > 0) marginStart = qdp(8) })
        }
    }

    /** dp as Compose rounds it (roundToPx), so these parts land on the same pixels as quick settings. */
    private fun qdp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    /**
     * Quick settings' large tile (LargeTileContent): 8 dp in, the icon at 28 dp in a 56 dp box,
     * 6 dp, the name in the title-small-emphasized font at 14 sp over an optional note in
     * label-medium at 12 sp, 12 dp at the end.
     */
    private fun wideTile(label: String, note: String?, icon: Int, on: Boolean, onClick: () -> Unit): View {
        val ink = if (on) PAPER else INK
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = qsTile(on)
            setPadding(qdp(8), 0, qdp(12), 0)
            contentDescription = label
            isSelected = on
            setOnClickListener { onClick() }
        }
        // The icon where a 56 dp box centres it, with 6 dp after it rather than 14: 12 dp to the text.
        tile.addView(FrameLayout(this).apply {
            addView(ImageView(this@ControlsActivity).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(ink)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(qdp(28), qdp(28), Gravity.START or Gravity.CENTER_VERTICAL)
                .apply { marginStart = qdp(14) })
        }, LinearLayout.LayoutParams(qdp(48), qdp(56)).apply { marginEnd = qdp(6) })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(TextView(this).apply {
            text = label
            typeface = Typeface.create("variable-title-small-emphasized", Typeface.NORMAL)
            textSize = 14f
            setTextColor(ink)
            // The marquee is off on e-ink, so a long name takes a second line rather than an ellipsis.
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        if (note != null) labels.addView(TextView(this).apply {
            text = note
            typeface = Typeface.create("variable-label-medium", Typeface.NORMAL)
            textSize = 12f
            setTextColor(ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        tile.addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return tile
    }

    /**
     * A quick settings tile's face (Tile.kt with 0014 and 0097): fully round ends and a 2 px
     * outline. Off is paper outlined in ink; on is ink, outlined in paper.
     */
    private fun qsTile(on: Boolean) = GradientDrawable().apply {
        // 50 dp, as InactiveCornerRadius; the drawable caps it at half the height.
        cornerRadius = dp(50).toFloat()
        setColor(if (on) INK else PAPER)
        setStroke(2, if (on) PAPER else INK)
    }

    /**
     * The app's tab and Master, drawn as quick settings' brightness slider: a 40 dp pill
     * with a 2 px ink outline, the chosen part filled with ink as the level is, its name in paper.
     */
    private fun sliderTabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val pill = object : View(this) {
            private val stroke = 2f
            private val radius = 20 * resources.displayMetrics.density
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            private val text = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("variable-title-small-emphasized", Typeface.NORMAL)
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
                textAlign = Paint.Align.CENTER
            }

            init {
                contentDescription = labels.getOrNull(selected)
            }

            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                val part = w / labels.size
                val shape = Path().apply {
                    addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
                }
                canvas.save()
                canvas.clipPath(shape)
                canvas.drawColor(PAPER)
                fill.style = Paint.Style.FILL
                fill.color = INK
                canvas.drawRect(part * selected, 0f, part * (selected + 1), h, fill)
                canvas.restore()
                fill.style = Paint.Style.STROKE
                fill.strokeWidth = stroke
                canvas.drawRoundRect(RectF(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2),
                    radius - stroke / 2, radius - stroke / 2, fill)
                val baseline = h / 2 - (text.ascent() + text.descent()) / 2
                labels.forEachIndexed { i, label ->
                    text.color = if (i == selected) PAPER else INK
                    // Letters that do not fit are dropped, with no ellipsis.
                    var n = label.length
                    while (n > 0 && text.measureText(label, 0, n) > part - dp(24)) n--
                    if (n < label.length) {
                        if (n > 0 && Character.isHighSurrogate(label[n - 1])) n--
                        while (n > 0 && Character.isWhitespace(label[n - 1])) n--
                    }
                    canvas.drawText(label, 0, n, part * i + part / 2, baseline, text)
                }
            }

            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_UP && width > 0) {
                    val i = (e.x / (width.toFloat() / labels.size)).toInt().coerceIn(0, labels.size - 1)
                    if (i != selected) onPick(i)
                }
                return true
            }
        }
        return FrameLayout(this).apply {
            // Where quick settings has the brightness bar: under the status bar 16 dp (Padding),
            // 2 dp (KompaktSliderVerticalPadding), then the 40 dp track centred in the slider's
            // 48 dp touch height; the same back down, and 16 dp (Padding) to the tiles.
            val above = qdp(16) + qdp(2) + ((qdp(48) - qdp(40)) / 2f).roundToInt()
            setPadding(qdp(16), above, qdp(16), above)
            addView(pill, FrameLayout.LayoutParams(MATCH_PARENT, qdp(40)))
        }
    }

    /** What the panel does for the app underneath, now, as the per-app watcher would on its return. */
    private fun applyNow(flash: Boolean) {
        val app = from
        if (app != null) {
            EinkAppWatcher.reapply(app, flash)
            return
        }
        val mode = Prefs.mode(this)
        if (mode == Eink.applied) return
        Eink.setMode(mode)
        if (flash) Flash.show(applicationContext)
    }

    companion object {
        const val EXTRA_FROM = "com.kompakt.service.extra.CONTROL_FROM"
        /** Set by the Recents key's hold (frameworks_base 0196): started again, it closes. */
        const val EXTRA_TOGGLE = "com.kompakt.service.extra.CONTROL_TOGGLE"

        /** Opens it over [from], or the app in front. Main thread only. */
        fun open(c: Context, from: String? = null) {
            // Before the first unlock our settings are not readable yet.
            if (c.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
            // BOOT_COMPLETED starts the watcher, up to 15 s after the unlock; until then it knows no app.
            EinkAppWatcher.start(c)
            val app = from ?: EinkAppWatcher.topNow()
            Log.i(Sysfs.TAG, "kompakt-control: open, from $app")
            askedAt = SystemClock.elapsedRealtime()
            c.startActivity(Intent(c, ControlsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(EXTRA_FROM, app), PanelScreen.noSplash(c))
        }

        /** The fingerprint sensor's E-ink controls: opens it, and the same gesture on it closes it. */
        fun toggle(c: Context) {
            val now = shown
            if (now != null) now.close() else if (!starting()) open(c)
        }

        /** Kompakt Control on screen. Main thread only. */
        var shown: ControlsActivity? = null
            private set

        /** When it was last started, until it is up; 0 when nothing is on its way. */
        private var askedAt = 0L

        /** Started and not up yet. A start that never comes stops counting after two seconds. */
        private fun starting() = askedAt != 0L && SystemClock.elapsedRealtime() - askedAt < 2000

        /** The modes it offers, as quick settings' four small tiles: Fast, soft is left out. */
        private val MODES = listOf("fast", "fastdither", "text", "quality")

        // The switcher's file and the tab's old name, so the choice already saved holds.
        private const val PREFS = "switcher"
        private const val KEY_MASTER = "controls_everywhere"
    }
}

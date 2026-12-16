package com.kompakt.sleep.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.kompakt.sleep.R

/**
 * The Kompakt app's parts, so this app reads as one with it: two inks, a row for every
 * setting, dashed section headings, outlined chips, sheets from the bottom.
 */
class Kit(private val a: Activity) {
    companion object {
        /** In dp. */
        const val GUTTER = 20
        const val ROW_HEIGHT = 48
        const val BOX_RADIUS = 8
        const val BUTTON_RADIUS = 24
        const val SHEET_RADIUS = 28
        /** The preview, in dp: the panel's own 3:5. */
        const val PREVIEW_W = 228
        const val PREVIEW_H = 380
        /** A row's small picture of the sleep screen, in dp: the panel's own 3:5. */
        const val THUMB_W = 27
        const val THUMB_H = 45
    }

    // Two inks, swapped in dark mode. No greys: this panel dithers anything between them.
    private val night = (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val ink = if (night) Color.WHITE else Color.BLACK
    val paper = if (night) Color.BLACK else Color.WHITE

    fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** Paper fill, ink border, rounded: a chip, a button, the picture's frame. */
    fun outline(strokeDp: Int = 2, radiusDp: Int = BUTTON_RADIUS) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(paper)
        setStroke(dp(strokeDp), ink)
        cornerRadius = dp(radiusDp).toFloat()
    }

    /** A section heading: small capitals in bold, then dashes to the right edge. */
    fun section(text: String, onInfo: (() -> Unit)? = null): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // With an info button, its 40 dp holds the 24 dp glyph 8 dp in from the gutter.
            setPadding(dp(GUTTER), if (onInfo != null) dp(4) else dp(16),
                if (onInfo != null) dp(GUTTER) - dp(8) else dp(GUTTER), if (onInfo != null) dp(4) else dp(16))
        }
        row.addView(TextView(a).apply {
            this.text = text.uppercase()
            textSize = 13f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        })
        row.addView(View(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.LINE
                setStroke(dp(1), ink, dp(3).toFloat(), dp(3).toFloat())
            }
        }, LinearLayout.LayoutParams(0, dp(3), 1f).apply { marginStart = dp(16) })
        if (onInfo != null) {
            row.addView(ImageView(a).apply {
                setImageResource(R.drawable.ic_info)
                imageTintList = ColorStateList.valueOf(ink)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "About"
                setOnClickListener { onInfo() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) })
        }
        return row
    }

    private fun titleView(text: String) = TextView(a).apply {
        this.text = text
        textSize = 16f
        setTextColor(ink)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun noteView(text: String) = TextView(a).apply {
        this.text = text
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(ink)
        setPadding(0, dp(2), 0, 0)
    }

    private fun valueView(text: String) = TextView(a).apply {
        this.text = text
        textSize = 14f
        maxLines = 1
        setTextColor(ink)
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun chevron() = ImageView(a).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(ink)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
    }

    /** Words at the end of a page; the one place text may wrap. */
    fun note(text: String) = TextView(a).apply {
        this.text = text
        textSize = 13f
        setTextColor(ink)
        setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8))
    }

    /** The one row every setting is drawn as: an icon, the name over its note, a control at the right. */
    fun row(title: String, note: String?, control: View?, icon: Int = 0, onClick: (() -> Unit)? = null): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            if (onClick != null) setOnClickListener { onClick() }
        }
        if (icon != 0) {
            row.addView(ImageView(a).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(ink)
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(16) })
        }
        val lines = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(title))
        note?.let { lines.addView(noteView(it)) }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            if (control != null) marginEnd = dp(16)
        })
        if (control != null) row.addView(control)
        return row
    }

    /** A name at the left and its value at the right; "›" draws the chevron. */
    fun valueRow(title: String, value: String, note: String?, icon: Int = 0, onClick: () -> Unit): View =
        row(title, note, if (value == "›") chevron() else valueView(value), icon, onClick)

    /** A row with the switch at the right; the whole row is the target. */
    fun switchRow(title: String, on: Boolean, note: String?, icon: Int = 0, onChange: (Boolean) -> Unit): View {
        val switch = InkToggle(a, ink).apply {
            preset(on)
            this.onChange = onChange
        }
        return row(title, note, switch, icon) { switch.toggle() }
    }

    /** One choice in a sheet: radio ring, label over its note, the whole row the target. */
    fun choiceRow(label: String, selected: Boolean, note: String? = null, onClick: () -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            setOnClickListener { onClick() }
        }
        row.addView(RadioMark(a, ink, selected))
        val lines = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(label))
        note?.takeIf { it.isNotEmpty() }?.let { lines.addView(noteView(it)) }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = dp(16)
        })
        return row
    }

    /** Chips across the page: every one outlined, the picked one bold with a thicker border. */
    /**
     * Tabs inside a page: plain labels across the width, the current one bold over a thick ink bar,
     * and a thin ink line under them all. No boxes, so they read as tabs and not as buttons.
     */
    fun underlineTabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val frame = FrameLayout(a).apply { setPadding(0, dp(16), 0, dp(8)) }
        // Thin lines above and below the tabs; the current tab's bar is drawn over the lower one.
        frame.addView(View(a).apply { setBackgroundColor(ink) },
            FrameLayout.LayoutParams(MATCH_PARENT, dp(2), Gravity.TOP))
        frame.addView(View(a).apply { setBackgroundColor(ink) },
            FrameLayout.LayoutParams(MATCH_PARENT, dp(2), Gravity.BOTTOM))
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener { if (!on) onPick(i) }
            }
            cell.addView(TextView(a).apply {
                text = label
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(ink)
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(0, dp(10), 0, dp(10))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            cell.addView(View(a).apply { if (on) setBackgroundColor(ink) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(5)))
            row.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        frame.addView(row, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return frame
    }

    fun chipRow(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            // Baselines would drop the regular chips 1 px below the bold one.
            isBaselineAligned = false
            setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8))
        }
        labels.forEachIndexed { i, label ->
            val on = i == selected
            row.addView(TextView(a).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(ink)
                typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                background = outline(if (on) 3 else 2)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener { if (!on) onPick(i) }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (i < labels.size - 1) marginEnd = dp(10)
            })
        }
        return row
    }

    /**
     * A sheet from the bottom: its title in capitals, then one choice a row, each with its
     * note under it if [notes] has one. [onInfo] puts an info button at the title's right.
     */
    fun sheet(title: String, labels: List<String>, selected: Int, notes: List<String?>? = null,
              onInfo: (() -> Unit)? = null, onChosen: (Int) -> Unit) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, onInfo?.let { { dialog.dismiss(); it() } })
        labels.forEachIndexed { i, label ->
            column.addView(choiceRow(label, i == selected, notes?.getOrNull(i)) {
                dialog.dismiss()
                if (i != selected) onChosen(i)
            })
        }
        showSheet(dialog, column)
    }

    /**
     * A sheet of rows that stays open, as Calendar's: [fill] adds them. Returns what fills it again
     * after a change, so its values stay right.
     */
    fun rowsSheet(title: String, fill: (LinearLayout) -> Unit): () -> Unit {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        column.addView(rows)
        val refill = {
            rows.removeAllViews()
            fill(rows)
        }
        refill()
        showSheet(dialog, column)
        return { if (dialog.isShowing) refill() }
    }

    /** Check boxes, any number ticked; the sheet stays open, every tap is [onToggle]. [empty] when there are none. */
    fun checkSheet(title: String, items: List<Pair<String, String?>>, checked: List<Boolean>, empty: String,
                   onToggle: (Int, Boolean) -> Unit) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        if (items.isEmpty()) column.addView(note(empty))
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        items.forEachIndexed { i, (label, n) ->
            list.addView(checkRow(label, n, checked.getOrElse(i) { false }) { on -> onToggle(i, on) })
        }
        // A long list scrolls inside the sheet.
        column.addView(ScrollView(a).apply { addView(list) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        showSheet(dialog, column)
    }

    /** A slider and its number; every release sets the value, and the sheet stays open for another. */
    fun sliderSheet(title: String, min: Int, max: Int, step: Int, value: Int, onSet: (Int) -> Unit) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        column.addView(InkSlider(a, min, max, step, value, ink, paper, onSet).apply {
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        showSheet(dialog, column)
    }

    /** A check box, the label over its note; the whole row toggles it and [onToggle] gets the new state. */
    fun checkRow(label: String, note: String?, checked: Boolean, onToggle: (Boolean) -> Unit): View {
        val mark = CheckMark(a, ink, paper).apply { this.checked = checked }
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            // The mark changes in place: one small repaint, no page rebuilt.
            setOnClickListener {
                mark.checked = !mark.checked
                onToggle(mark.checked)
            }
        }
        row.addView(mark)
        val lines = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(label))
        note?.takeIf { it.isNotEmpty() }?.let { lines.addView(noteView(it)) }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
        return row
    }

    /** Outlined buttons sharing the width, as the Kompakt app's Reset to default. */
    fun buttonRow(vararg items: Pair<String, () -> Unit>): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
        }
        items.forEachIndexed { i, (label, action) ->
            val b = TextView(a).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(ink)
                typeface = Typeface.DEFAULT_BOLD
                background = outline(2, BUTTON_RADIUS)
                setPadding(dp(8), dp(12), dp(8), dp(12))
                setOnClickListener { action() }
            }
            val lp = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            if (i < items.size - 1) lp.marginEnd = dp(8)
            row.addView(b, lp)
        }
        return row
    }

    /** A sheet of text: its title, the paragraphs, and an optional button at the end. */
    fun textSheet(title: String, paragraphs: List<String>, action: String? = null, onAction: () -> Unit = {}) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        paragraphs.forEach { column.addView(note(it)) }
        action?.let { column.addView(buttonRow(it to { dialog.dismiss(); onAction() })) }
        showSheet(dialog, column)
    }

    /** A sheet that asks: its title, the paragraphs, and two buttons; [cancel] only closes it. */
    fun askSheet(title: String, paragraphs: List<String>, confirm: String, cancel: String, onConfirm: () -> Unit) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        paragraphs.forEach { column.addView(note(it)) }
        column.addView(buttonRow(cancel to { dialog.dismiss() }, confirm to { dialog.dismiss(); onConfirm() }))
        showSheet(dialog, column)
    }

    /** A small picture of the sleep screen at the panel's 3:5, for a row's right side; outlined, empty until loaded. */
    fun thumbnail(picture: android.graphics.Bitmap?): View = FrameLayout(a).apply {
        background = outline(2, 2)
        setPadding(dp(2), dp(2), dp(2), dp(2))
        layoutParams = LinearLayout.LayoutParams(dp(THUMB_W), dp(THUMB_H))
        if (picture != null) addView(ImageView(a).apply {
            setImageBitmap(picture)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** A picture of the sleep screen, framed at the panel's 3:5 and centred; [empty] when there is none. */
    fun previewView(picture: android.graphics.Bitmap?, empty: String, heightPx: Int? = null): View {
        val frame = FrameLayout(a).apply {
            background = outline(2, BOX_RADIUS)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        if (picture != null) {
            frame.addView(ImageView(a).apply {
                setImageBitmap(picture)
                scaleType = ImageView.ScaleType.FIT_XY
                contentDescription = "Preview"
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        } else {
            frame.addView(TextView(a).apply {
                text = empty
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(ink)
                setPadding(dp(16), 0, dp(16), 0)
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        return FrameLayout(a).apply {
            setPadding(0, dp(4), 0, dp(4))
            // A given height (to fit a page) keeps the panel's 3:5.
            val h = heightPx ?: dp(PREVIEW_H)
            val w = if (heightPx != null) heightPx * 3 / 5 else dp(PREVIEW_W)
            addView(frame, FrameLayout.LayoutParams(w, h, Gravity.CENTER_HORIZONTAL))
        }
    }

    /** A sheet with a picture of the sleep screen, framed at the panel's 3:5; [empty] when there is none. */
    fun previewSheet(title: String, picture: android.graphics.Bitmap?, empty: String,
                     onPicture: (() -> Unit)? = null) {
        val dialog = Dialog(a)
        val column = sheetColumn(title, null)
        column.addView(previewView(picture, empty).apply {
            // Tapping the picture closes the sheet and hands over, e.g. to choose another picture.
            if (onPicture != null) setOnClickListener { dialog.dismiss(); onPicture() }
        })
        showSheet(dialog, column)
    }

    private fun sheetColumn(title: String, onInfo: (() -> Unit)?): LinearLayout {
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = SheetFrame(paper, ink, dp(SHEET_RADIUS).toFloat(), dp(2).toFloat())
            setPadding(0, 0, 0, dp(16))
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The info button's 40 dp holds its 24 dp glyph 8 dp in from the gutter.
            setPadding(dp(GUTTER), dp(16), if (onInfo != null) dp(GUTTER) - dp(8) else dp(GUTTER), 0)
            minimumHeight = dp(56)
        }
        head.addView(TextView(a).apply {
            text = title.uppercase()
            textSize = 15f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (onInfo != null) {
            head.addView(ImageView(a).apply {
                setImageResource(R.drawable.ic_info)
                imageTintList = ColorStateList.valueOf(ink)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "About"
                setOnClickListener { onInfo() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        column.addView(head)
        return column
    }

    private fun showSheet(dialog: Dialog, column: View) {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(column)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            // No slide-in: an animated sheet is a partial-refresh storm on this panel.
            setWindowAnimations(0)
        }
        dialog.show()
    }
}

/** A switch in ink: a ring and a line when off, the line and a dot when on. */
class InkToggle(context: Context, private val ink: Int) : View(context) {
    private val d = context.resources.displayMetrics.density

    var isChecked = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            onChange?.invoke(value)
        }

    var onChange: ((Boolean) -> Unit)? = null

    fun toggle() { isChecked = !isChecked }

    /** Set without telling the listener, for the first state. */
    fun preset(on: Boolean) {
        val listener = onChange
        onChange = null
        isChecked = on
        onChange = listener
    }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * d
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** A little room round the 24 x 12 dp drawing, so neither circle is cut flat. */
    private val margin = 2 * d

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(
        Math.ceil((24 * d + 2 * margin).toDouble()).toInt(),
        Math.ceil((12 * d + 2 * margin).toDouble()).toInt())

    override fun onDraw(canvas: Canvas) {
        ring.color = ink
        solid.color = ink
        val r = 6 * d
        val cy = height / 2f
        val x0 = margin
        val line = 2.5f * d
        if (isChecked) {
            canvas.drawRect(x0, cy - line / 2, x0 + 2 * r, cy + line / 2, solid)
            canvas.drawCircle(x0 + 3 * r, cy, r, solid)
        } else {
            canvas.drawCircle(x0 + r, cy, r - ring.strokeWidth / 2, ring)
            canvas.drawRect(x0 + 2 * r, cy - line / 2, x0 + 4 * r, cy + line / 2, solid)
        }
    }
}

/**
 * A slider over [min]..[max] in [step]s: an ink line, the thumb an outlined paper circle, its
 * number above it and the ends under the line. [onSet] gets the value when the finger lifts.
 */
@android.annotation.SuppressLint("ViewConstructor")
class InkSlider(context: Context, private val min: Int, private val max: Int, private val step: Int,
                private var value: Int, ink: Int, paper: Int, private val onSet: (Int) -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        strokeWidth = 2 * d
        style = Paint.Style.STROKE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paper
        style = Paint.Style.FILL
    }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = 16 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val end = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = 13 * resources.displayMetrics.scaledDensity
    }
    private val thumb = 12 * d
    private val set = value

    init {
        isClickable = true
        contentDescription = value.toString()
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize((96 * d).toInt() + paddingTop + paddingBottom, heightSpec))

    private val left get() = paddingLeft + thumb + 2 * d
    private val right get() = width - paddingRight - thumb - 2 * d

    private fun x(v: Int) = left + (right - left) * (v - min) / (max - min).toFloat()

    private fun at(x: Float): Int {
        val raw = min + (x - left) / (right - left) * (max - min)
        return ((raw / step).toInt() * step + if (raw % step >= step / 2f) step else 0).coerceIn(min, max)
    }

    override fun onDraw(c: Canvas) {
        val y = paddingTop + 52 * d
        c.drawLine(left, y, right, y, line)
        c.drawLine(left, y - 4 * d, left, y + 4 * d, line)
        c.drawLine(right, y - 4 * d, right, y + 4 * d, line)
        val tx = x(value)
        c.drawText(value.toString(), tx.coerceIn(left + 16 * d, right - 16 * d), y - thumb - 12 * d, number)
        c.drawCircle(tx, y, thumb, fill)
        c.drawCircle(tx, y, thumb, line)
        end.textAlign = Paint.Align.LEFT
        c.drawText(min.toString(), left - thumb, y + thumb + 22 * d, end)
        end.textAlign = Paint.Align.RIGHT
        c.drawText(max.toString(), right + thumb, y + thumb + 22 * d, end)
    }

    private var sent = set

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val v = at(e.x)
                if (v != value) {
                    value = v
                    invalidate()
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                value = at(e.x)
                contentDescription = value.toString()
                invalidate()
                if (value != sent) {
                    sent = value
                    onSet(value)
                }
            }
        }
        return true
    }
}

/** A radio ring, with its dot when picked. */
class RadioMark(context: Context, ink: Int, private val selected: Boolean) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = ink
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ink
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val size = (20 * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r - ring.strokeWidth / 2, ring)
        if (selected) canvas.drawCircle(r, r, 5 * density, dot)
    }
}

/** A check box in ink: an outline when off, filled with a paper tick when on. */
class CheckMark(context: Context, private val ink: Int, private val paper: Int) : View(context) {
    private val density = context.resources.displayMetrics.density
    var checked = false
        set(value) {
            field = value
            invalidate()
        }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2 * density }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val size = (20 * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val half = box.strokeWidth / 2
        val rect = RectF(half, half, s - half, s - half)
        box.color = ink
        box.style = if (checked) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        canvas.drawRoundRect(rect, 3 * density, 3 * density, box)
        if (checked) {
            tick.color = paper
            canvas.drawPath(Path().apply {
                moveTo(s * 0.24f, s * 0.52f)
                lineTo(s * 0.43f, s * 0.70f)
                lineTo(s * 0.77f, s * 0.32f)
            }, tick)
        }
    }
}

/** A sheet's paper: rounded top, ink on top and sides, open at the bottom. */
class SheetFrame(paper: Int, ink: Int, private val radius: Float, stroke: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = paper
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = ink
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val h = line.strokeWidth / 2
        val l = b.left + h
        val t = b.top + h
        val r = b.right - h
        val bottom = b.bottom.toFloat()
        val shape = Path().apply {
            moveTo(l, bottom)
            lineTo(l, t + radius)
            arcTo(RectF(l, t, l + 2 * radius, t + 2 * radius), 180f, 90f, false)
            lineTo(r - radius, t)
            arcTo(RectF(r - 2 * radius, t, r, t + 2 * radius), 270f, 90f, false)
            lineTo(r, bottom)
        }
        canvas.drawPath(Path(shape).apply { close() }, fill)
        canvas.drawPath(shape, line)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

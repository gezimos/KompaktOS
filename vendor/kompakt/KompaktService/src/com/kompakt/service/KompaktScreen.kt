package com.kompakt.service

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Kompakt: the parts every Kompakt screen is built from: the two inks, rows, headings, chips, tabs,
 * mode circles and sheets. The Kompakt app and the Recents switcher draw with the same ones.
 */
abstract class KompaktScreen : Activity() {

    // Two inks, swapped in dark mode. No greys: this panel dithers anything between them.
    protected val night by lazy {
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    protected val INK by lazy { if (night) Color.WHITE else Color.BLACK }
    protected val PAPER by lazy { if (night) Color.BLACK else Color.WHITE }
    /** App icons in the two inks: greys pushed to black or white, and the inks swapped at night. */
    protected val MONO by lazy {
        val m = android.graphics.ColorMatrix().apply { setSaturation(0f) }
        val c = 3f
        m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, 128f * (1 - c),
            0f, c, 0f, 0f, 128f * (1 - c),
            0f, 0f, c, 0f, 128f * (1 - c),
            0f, 0f, 0f, 1f, 0f)))
        if (night) m.postConcat(android.graphics.ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f)))
        android.graphics.ColorMatrixColorFilter(m)
    }

    /** The modes as a row of icon circles, the whole picker; the heading names the choice. */
    protected fun modeCircles(keys: List<String>, chosen: String?, onPick: (String) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8))
        }
        // Circles of one size, the first and last on the gutters; they only shrink when the row cannot hold them.
        val content = resources.displayMetrics.widthPixels - 2 * dp(GUTTER)
        val gap = maxOf(dp(8), (content - keys.size * dp(CIRCLE)) / (keys.size - 1).coerceAtLeast(1))
        keys.forEachIndexed { i, key ->
            val on = key == chosen
            // A mode this phone cannot do is dashed, and explains itself instead of being picked.
            val usable = Eink.usable(key)
            val cell = SquareCell(this).apply {
                background = circle(if (on) 4 else 2, dashed = !usable)
                setOnClickListener {
                    if (usable) onPick(key)
                    else needsSheet(Eink.label(key), einkNote(key), Eink.NEEDS.getValue(key))
                }
            }
            cell.addView(ImageView(this).apply {
                setImageResource(Eink.icon(key))
                imageTintList = ColorStateList.valueOf(INK)
                contentDescription = Eink.label(key)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            val lp = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            if (i < keys.size - 1) lp.marginEnd = gap
            row.addView(cell, lp)
        }
        return row
    }

    /** What the modes are: an explanation sheet, not a second picker. */
    protected fun einkInfo(keys: List<String> = Eink.ORDER) {
        val column = sheetColumn(getString(R.string.eink_section), getString(R.string.eink_note))
        keys.forEach { key ->
            val lines = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            }
            lines.addView(titleView(Eink.label(key)))
            lines.addView(TextView(this).apply {
                text = einkNote(key)
                textSize = 13f
                setTextColor(INK)
            })
            // Said whether or not it is installed, so the dependency is never a surprise.
            if (Eink.NEEDS.containsKey(key)) {
                lines.addView(TextView(this).apply {
                    text = getString(if (Eink.usable(key)) R.string.needs_line_vendor_ok
                                     else R.string.needs_line_vendor_missing)
                    textSize = 13f
                    setTextColor(INK)
                    setTypeface(Typeface.DEFAULT_BOLD)
                })
            }
            column.addView(lines)
        }
        showSheet(column)
    }

    /** What each mode is for, in a few words. */
    protected fun einkNote(key: String): String = getString(when (key) {
        "fast" -> R.string.eink_note_fast
        "soft" -> R.string.eink_note_soft
        "fastdither" -> R.string.eink_note_dither
        "text" -> R.string.eink_note_text
        else -> R.string.eink_note_quality
    })

    /** A sheet against the bottom edge: a heading, a note, then one choice row per item. */
    protected fun sheet(title: String, note: String, items: List<SheetItem>) {
        val column = sheetColumn(title, note)
        val dialog = showSheet(column)
        items.forEach { item ->
            column.addView(choiceRow(item.label, item.sub, item.selected, item.typeface) {
                item.action()
                dialog.dismiss()
            })
        }
    }

    /** A sheet's paper, heading and note; onInfo adds the info glyph to the heading. */
    protected fun sheetColumn(title: String, note: String,
                            onInfo: (() -> Unit)? = null): LinearLayout =
        sheetColumnOf(sheetLabel(title), onInfo, note)

    /** A sheet's title, as inkOS's SheetTitle: the words in capitals, bold, nothing else. */
    protected fun sheetLabel(text: String) = TextView(this).apply {
        this.text = text.uppercase()
        textSize = 15f
        setTextColor(INK)
        setTypeface(Typeface.DEFAULT_BOLD)
    }

    /** The same with a caller-kept heading. Returns the scrolling list; showSheet finds the sheet via its tag. */
    protected fun sheetColumnOf(heading: TextView, onInfo: (() -> Unit)? = null,
                              noteText: String = ""): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SheetFrame(PAPER, INK, dp(SHEET_RADIUS).toFloat(), dp(2).toFloat())
            setPadding(0, 0, 0, dp(16))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(24), dp(GUTTER), dp(8))
        }
        titleRow.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (onInfo != null) {
            titleRow.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_info)
                imageTintList = ColorStateList.valueOf(INK)
                contentDescription = getString(R.string.eink_info)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { onInfo() }
            }, LinearLayout.LayoutParams(dp(28), dp(24)).apply { marginStart = dp(8) })
        }
        column.addView(titleRow)
        if (noteText.isNotEmpty()) column.addView(note(noteText))
        // A list longer than the screen scrolls inside the sheet, capped so the
        // whole sheet stays under three quarters of the screen.
        val cap = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        val scroller = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) =
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
        scroller.isVerticalScrollBarEnabled = false
        scroller.overScrollMode = View.OVER_SCROLL_NEVER
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroller.addView(list, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        list.tag = column
        return list
    }

    /** Put a sheet's column on screen, and hand back the dialog holding it. */
    protected fun showSheet(column: LinearLayout): android.app.Dialog {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        // The list's own sheet (sheetColumnOf), which holds the list's scroller.
        dialog.setContentView(column.tag as? View ?: column)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            // No slide-in: an animated sheet is a partial-refresh storm on this panel.
            setWindowAnimations(0)
        }
        dialog.show()
        return dialog
    }

    /** Tabs inside a page: a line above and below, the current one bold with a bar on the lower line. */
    protected fun underlineTabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val frame = FrameLayout(this).apply { setPadding(0, dp(16), 0, dp(8)) }
        frame.addView(View(this).apply { setBackgroundColor(INK) },
            FrameLayout.LayoutParams(MATCH_PARENT, dp(2), Gravity.TOP))
        frame.addView(View(this).apply { setBackgroundColor(INK) },
            FrameLayout.LayoutParams(MATCH_PARENT, dp(2), Gravity.BOTTOM))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener { if (!on) onPick(i) }
            }
            cell.addView(CutText(this).apply {
                text = label
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(INK)
                setTypeface(if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                setPadding(dp(4), dp(10), dp(4), dp(10))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            cell.addView(View(this).apply { if (on) setBackgroundColor(INK) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(5)))
            row.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        frame.addView(row, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return frame
    }

    /** Equal-share chips. Restyled in place; a reread would race the IO write. */
    protected fun <T> chipRow(
        items: List<T>,
        chosen: T?,
        label: (T) -> String,
        onPick: (T) -> Unit,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Baselines would drop the regular chips 1 px below the bold one, past the clip.
            isBaselineAligned = false
            setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8))
        }
        val chips = ArrayList<Pair<T, TextView>>()
        val mark = { picked: T ->
            chips.forEach { (item, chip) ->
                val on = item == picked
                chip.setTypeface(if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                chip.background = outline(if (on) 3 else 2, BUTTON_RADIUS)
            }
        }
        items.forEachIndexed { i, item ->
            val chip = TextView(this).apply {
                text = label(item)
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(INK)
                setTypeface(if (item == chosen) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                background = outline(if (item == chosen) 3 else 2, BUTTON_RADIUS)
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    onPick(item)
                    mark(item)
                }
            }
            chips.add(item to chip)
            val lp = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            if (i < items.size - 1) lp.marginEnd = dp(4)
            row.addView(chip, lp)
        }
        return row
    }

    /** An app's ink icon drawn once into a bitmap the row's size, so it can be made off the main thread and kept. */
    protected fun appIconBitmap(icon: android.graphics.drawable.Drawable): android.graphics.Bitmap {
        val size = dp(32)
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        appIcon(icon).apply { setBounds(0, 0, size, size) }.draw(android.graphics.Canvas(bitmap))
        return bitmap
    }

    /** An app's icon as its symbol in ink: the monochrome layer when it has one, else the foreground layer, else the whole icon, in two inks. */
    protected fun appIcon(icon: android.graphics.drawable.Drawable): android.graphics.drawable.Drawable {
        val adaptive = icon as? android.graphics.drawable.AdaptiveIconDrawable
        val mono = adaptive?.monochrome
        return when {
            mono != null -> IconLayer(mono.mutate()).apply { setTint(INK) }
            adaptive?.foreground != null -> IconLayer(adaptive.foreground.mutate()).apply { colorFilter = MONO }
            else -> icon.mutate().apply { colorFilter = MONO }
        }
    }

    // ------------------------------------------------------------- the parts

    /** Words under a heading or at the end of a page; the one place text may wrap. */
    protected fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(INK)
        setPadding(dp(GUTTER), 0, dp(GUTTER), dp(8))
    }

    /** A section heading as AOSP Settings draws one: small capitals in bold, nothing around them. */
    protected fun section(text: String): View = sectionRow(sectionLabel(text), null)

    /** The heading's own text view, kept when a caller needs to rewrite it. */
    protected fun sectionLabel(text: String) = TextView(this).apply {
        this.text = text.uppercase()
        textSize = 13f
        setTextColor(INK)
        setTypeface(Typeface.DEFAULT_BOLD)
    }

    /** The heading as inkOS draws one: the title, then dashes to the right edge, or to the info glyph when it has a sheet. */
    protected fun sectionRow(label: TextView, onInfo: (() -> Unit)?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The info glyph is taller than the label, so that heading takes less below it.
            setPadding(dp(GUTTER), dp(16), dp(GUTTER), dp(if (onInfo != null) 10 else 16))
        }
        row.addView(label)
        // inkOS's separator: 4 px dash, 4 px gap, 1 px thick; dp(3) is 4 px on this panel.
        row.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.LINE
                setStroke(dp(1), INK, dp(3).toFloat(), dp(3).toFloat())
            }
        }, LinearLayout.LayoutParams(0, dp(3), 1f).apply { marginStart = dp(16) })
        if (onInfo != null) row.addView(infoGlyph(onInfo), glyphParams())
        return row
    }

    /** The same heading, with the info glyph against the right margin. */
    protected fun sectionWithInfo(text: String, onInfo: () -> Unit): View =
        sectionRow(sectionLabel(text), onInfo)

    protected fun infoGlyph(onInfo: () -> Unit) = ImageView(this).apply {
        setImageResource(R.drawable.ic_info)
        imageTintList = ColorStateList.valueOf(INK)
        contentDescription = getString(R.string.eink_info)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onInfo() }
    }

    protected fun glyphParams() = LinearLayout.LayoutParams(dp(28), dp(24)).apply { marginStart = dp(8) }

    /** A setting's name: one weight up from the body, so it leads the row. */
    protected fun titleView(text: String) = TextView(this).apply {
        this.text = text
        textSize = 16f
        setTextColor(INK)
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
    }

    /** What a setting does, in one line; a longer story belongs behind the info glyph. */
    protected fun noteView(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(INK)
    }

    /** A row's value, at the right, in bold. */
    protected fun valueView(text: String) = TextView(this).apply {
        textSize = 14f
        maxLines = 1
        setTextColor(INK)
        setTypeface(Typeface.DEFAULT_BOLD)
        this.text = text
    }

    protected fun chevron() = ImageView(this).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(INK)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val s = dp(28)
        layoutParams = LinearLayout.LayoutParams(s, s)
    }

    /**
     * The one row every setting is drawn as, on a page or in a sheet: the name over its note
     * at the left, a control at the right, nothing drawn around them.
     */
    protected fun row(title: String, note: String? = null, control: View? = null,
                    onClick: (() -> Unit)? = null, icon: android.graphics.drawable.Drawable? = null,
                    noteLine: TextView? = null, glyph: Int = 0): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            if (onClick != null) setOnClickListener { onClick() }
        }
        if (icon != null || glyph != 0) {
            // One slot for both: an app's symbol already in ink (appIcon), or a Material glyph in ink.
            row.addView(ImageView(this).apply {
                if (icon != null) {
                    setImageDrawable(icon)
                } else {
                    setImageResource(glyph)
                    imageTintList = ColorStateList.valueOf(INK)
                    scaleType = ImageView.ScaleType.CENTER
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(16) })
        }
        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(title))
        (noteLine ?: note?.let { noteView(it) })?.let { lines.addView(it) }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            if (control != null) marginEnd = dp(16)
        })
        if (control != null) row.addView(control)
        return row
    }

    /** One choice in a sheet, as inkOS's SingleChoiceSheet: radio ring, label, whole row the target. */
    protected fun choiceRow(label: String, sub: String, selected: Boolean,
                          face: android.graphics.Typeface? = null, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            setOnClickListener { onClick() }
        }
        row.addView(RadioMark(this, INK, selected))
        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(label).apply { if (face != null) typeface = face })
        if (sub.isNotEmpty()) lines.addView(noteView(sub))
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = dp(16)
        })
        return row
    }

    /** A name on the left and its current value on the right; "›" draws the chevron instead. */
    protected fun valueRow(name: String, value: String, note: String? = null, glyph: Int = 0,
                         onClick: () -> Unit): View =
        row(name, note, if (value == "›") chevron() else valueView(value), onClick, glyph = glyph)

    /** The same row, with a value view the caller keeps so it can update it in place. */
    protected fun valueRow(name: String, value: TextView, onClick: () -> Unit): View =
        row(name, null, value, onClick)

    /** A row that only reports: name and value, no tap target. */
    protected fun factRow(name: String, value: String, note: String? = null): View =
        row(name, note, valueView(value))

    /** A setting whose control sits below it (chips, a slider): the name, its note and the info glyph. */
    protected fun settingRow(title: String, note: String, glyph: Int = 0, onInfo: () -> Unit): View =
        row(title, note, infoGlyph(onInfo).apply { layoutParams = glyphParams() }, glyph = glyph)

    /** Callers pass the change as a trailing lambda, so it stays the last parameter here. */
    protected fun toggleRow(label: String, on: Boolean, note: String? = null, glyph: Int = 0,
                          onChange: (Boolean) -> Unit): View =
        switchRow(label, on, onChange, note, glyph)

    /** A switch as inkOS draws one: the row, with the switch at the right. */
    protected fun switchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit,
                          note: String? = null, glyph: Int = 0): View {
        val switch = InkToggle(this, INK).apply {
            preset(on)
            this.onChange = onChange
        }
        return row(label, note, switch, onClick = { switch.toggle() }, glyph = glyph)
    }

    /** A switch with the info glyph before it; the glyph takes its own taps, the rest of the row toggles. */
    protected fun switchInfoRow(label: String, on: Boolean, note: String, glyph: Int,
                              onInfo: () -> Unit, onChange: (Boolean) -> Unit): View {
        val switch = InkToggle(this, INK).apply {
            preset(on)
            this.onChange = onChange
        }
        val control = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        control.addView(infoGlyph(onInfo), LinearLayout.LayoutParams(dp(28), dp(24)).apply { marginEnd = dp(12) })
        control.addView(switch)
        return row(label, note, control, onClick = { switch.toggle() }, glyph = glyph)
    }

    /** A switch that cannot be cleared: the thing is always switched off, and the note says so. */
    protected fun lockedRow(label: String, note: String? = null, glyph: Int = 0): View =
        // Checked and unreachable: enabled so it draws in ink, not clickable so it stays.
        row(label, note, InkToggle(this, INK).apply { preset(true) }, glyph = glyph)

    protected fun buttonRow(vararg items: Pair<String, () -> Unit>): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
        }
        items.forEachIndexed { i, (label, action) ->
            val b = TextView(this).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(INK)
                setTypeface(Typeface.DEFAULT_BOLD)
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

    /** Paper fill, ink border, rounded: a chip, a button, a picture frame; dashed marks one this phone cannot use. */
    protected fun outline(strokeDp: Int = 2, radiusDp: Int = BUTTON_RADIUS,
                        dashed: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(PAPER)
            if (dashed) setStroke(dp(strokeDp), INK, dp(6).toFloat(), dp(4).toFloat())
            else setStroke(dp(strokeDp), INK)
            cornerRadius = dp(radiusDp).toFloat()
        }

    /** The same shape as a round outline, for the mode circles. */
    protected fun circle(strokeDp: Int, dashed: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(PAPER)
            if (dashed) setStroke(dp(strokeDp), INK, dp(6).toFloat(), dp(4).toFloat())
            else setStroke(dp(strokeDp), INK)
        }

    // ------------------------------------------------------ our boot, vendor

    /** What a feature needs and whether this phone has it; vendorOk is the feature's own vendor probe. */
    protected fun needsSheet(title: String, note: String, needs: Needs,
                           vendorOk: Boolean = Ours.vendor(), kernelOk: Boolean = Ours.kernel()) {
        val column = sheetColumn(title, note)
        if (needs.vendor) {
            column.addView(factRow(getString(R.string.needs_vendor), getString(when {
                vendorOk -> R.string.needs_installed
                Ours.vendor() -> R.string.needs_older
                else -> R.string.needs_missing
            })))
        }
        if (needs.kernel) {
            column.addView(factRow(getString(R.string.needs_boot), getString(when {
                kernelOk -> R.string.needs_installed
                Ours.kernel() -> R.string.needs_older
                else -> R.string.needs_missing
            })))
        }
        showSheet(column)
    }

    /** The short form, for the right-hand side of a row. */
    protected fun needsValue(needs: Needs): String = getString(when (needs) {
        Needs.VENDOR -> R.string.needs_value_vendor
        Needs.KERNEL -> R.string.needs_value_boot
        Needs.BOTH -> R.string.needs_value_both
    })

    /** A feature this phone cannot use: the same row, naming what it needs, and the sheet on tap. */
    protected fun blockedRow(name: String, needs: Needs, glyph: Int = 0, onTap: () -> Unit): View {
        val control = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        control.addView(valueView(needsValue(needs)))
        control.addView(infoGlyph(onTap), glyphParams())
        return row(name, null, control, onTap, glyph = glyph)
    }

    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** One choice in a sheet. */
    protected class SheetItem(
        val label: String,
        val sub: String,
        val selected: Boolean,
        val typeface: android.graphics.Typeface? = null,
        val action: () -> Unit,
    )

    /** One cell of the bottom tab bar: the glyph in a pill, the label under it. */
    protected class TabCell(val cell: View, val pill: View, val icon: ImageView, val label: TextView)

    /** Bottom tabs as the system apps draw them: an icon over a label; markTab puts the current one in an ink pill. */
    protected fun tabCell(label: Int, icon: Int, onClick: () -> Unit): TabCell {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { onClick() }
        }
        val pill = FrameLayout(this)
        val image = ImageView(this).apply {
            setImageResource(icon)
            contentDescription = getString(label)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        pill.addView(image, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        cell.addView(pill, LinearLayout.LayoutParams(dp(64), dp(32)))
        val text = CutText(this).apply {
            setText(label)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(INK)
            setPadding(dp(2), dp(4), dp(2), 0)
        }
        cell.addView(text, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        markTab(pill, image, text, false)
        return TabCell(cell, pill, image, text)
    }

    /** The current tab's glyph sits in an ink pill and its label turns bold. */
    protected fun markTab(pill: View, icon: ImageView, label: TextView, on: Boolean) {
        pill.background = if (on) GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(INK)
        } else null
        icon.imageTintList = ColorStateList.valueOf(if (on) PAPER else INK)
        label.setTypeface(if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
    }

    // ------------------------------------------------------- dither pattern

    protected fun setPattern(p: Int) {
        Prefs.setPattern(this, p)
        Eink.setPattern(p)
    }

    /**
     * The patterns, then Dither brightness for the ones it reaches. A pick redraws the sheet, which stays open.
     * onPick follows every change of pattern; onDismiss lets the page under it show the new value.
     */
    protected fun patternSheet(onPick: () -> Unit = {}, onDismiss: () -> Unit = {}) {
        val column = sheetColumn(getString(R.string.pattern_section), getString(R.string.pattern_sheet_note))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body)
        lateinit var dialog: android.app.Dialog
        fun fill() {
            body.removeAllViews()
            val now = Prefs.pattern(this)
            Eink.PATTERNS.forEach { (p, label) ->
                body.addView(choiceRow(label, getString(PATTERN_NOTES.getValue(p)), p == now) {
                    setPattern(p)
                    onPick()
                    fill()
                })
            }
            // Normal is Mudita's own dither, which the brightness does not reach.
            if (now != Eink.STOCK_PATTERN) {
                body.addView(row(getString(R.string.light_section), getString(R.string.light_short)))
                body.addView(lightSteps())
            }
            body.addView(buttonRow(getString(R.string.reset_default) to {
                setPattern(Eink.STOCK_PATTERN)
                Prefs.setDitherLight(this, Eink.STOCK_LIGHT)
                Eink.setDitherLight(Eink.STOCK_LIGHT)
                onPick()
                dialog.dismiss()
            }))
        }
        fill()
        dialog = showSheet(column)
        dialog.setOnDismissListener { onDismiss() }
    }

    protected fun lightSteps(): View = chipRow(
        Eink.LIGHTS,
        Prefs.ditherLight(this),
        { if (it > 0) "+$it" else it.toString() },
    ) { v ->
        Prefs.setDitherLight(this, v)
        Eink.setDitherLight(v)
    }

    /** One app's dither pattern: its own, or the master one's. */
    protected fun pickPattern(pkg: String, done: () -> Unit) {
        val own = Prefs.appPatternOwn(this, pkg)
        val pick = { p: Int? ->
            Prefs.setAppPattern(this, pkg, p)
            done()
        }
        sheet(getString(R.string.pattern_section), getString(R.string.pattern_note),
            listOf(SheetItem(getString(R.string.app_pattern_default),
                Eink.PATTERNS[Prefs.pattern(this)] ?: "", own == null) { pick(null) }) +
            Eink.PATTERNS.map { (p, label) -> SheetItem(label, "", own == p) { pick(p) } })
    }

    /**
     * Developer options' Running services page. Settings$RunningServicesActivity now shows All
     * apps, so open the fragment as developer options does; SubSettings is not exported, uid 1000 may.
     */
    protected fun runningServices(): android.content.Intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .setClassName("com.android.settings", "com.android.settings.SubSettings")
        .putExtra(":settings:show_fragment", "com.android.settings.applications.RunningServices")
        .putExtra(":settings:show_fragment_title", getString(R.string.switcher_running))

    companion object {
        /** Where every row, heading, chip and circle starts and ends, in dp from the edge. */
        const val GUTTER = 20

        /** Every row is at least this tall, whatever it ends in: switch, value or chevron. */
        const val ROW_HEIGHT = 48

        /** A mode circle's diameter, in dp. */
        const val CIRCLE = 48

        /** Corner radii, in dp: the picture frame, pill-shaped chips and buttons, and the sheet's top edge. */
        const val BOX_RADIUS = 8
        const val BUTTON_RADIUS = 24
        const val SHEET_RADIUS = 28

        private val PATTERN_NOTES = mapOf(0 to R.string.pattern_normal_note, 1 to R.string.pattern_grid_note,
            3 to R.string.pattern_hybrid_note, 4 to R.string.pattern_noise_note)
    }
}

/**
 * One line that drops the letters that do not fit, with no ellipsis: tab labels at large font
 * sizes. It cuts only for an exact width, so a label never moves between its cut and whole forms.
 */
class CutText(context: android.content.Context) : TextView(context) {
    private var full: CharSequence? = null
    private var cutting = false

    init {
        isSingleLine = true
    }

    override fun setText(text: CharSequence?, type: TextView.BufferType?) {
        if (!cutting) full = text
        super.setText(text, type)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val all = full
        if (all != null && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) {
            val room = MeasureSpec.getSize(widthSpec) - compoundPaddingLeft - compoundPaddingRight
            var n = all.length
            while (n > 0 && kotlin.math.ceil(android.text.Layout.getDesiredWidth(all, 0, n, paint)) > room) n--
            if (n < all.length) {
                if (n > 0 && Character.isHighSurrogate(all[n - 1])) n--
                while (n > 0 && Character.isWhitespace(all[n - 1])) n--
            }
            val shown = if (n == all.length) all else all.subSequence(0, n)
            if (!android.text.TextUtils.equals(shown, text)) {
                cutting = true
                setText(shown)
                cutting = false
            }
        }
        super.onMeasure(widthSpec, heightSpec)
    }
}

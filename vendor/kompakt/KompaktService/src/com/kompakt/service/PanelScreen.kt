package com.kompakt.service

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Kompakt Switcher and Kompakt Control: a screen over the app the user was in, with no animation
 * and the notification shade's footer, that closes whenever it leaves the screen.
 */
open class PanelScreen : KompaktScreen() {

    /** The page; under it the footer, each page its own. */
    protected lateinit var body: FrameLayout

    /** No transition, and the body under the status bar and above the navigation. */
    protected fun panelContent() {
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PAPER)
        }
        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        // Android 16 is edge-to-edge: without this the page starts under the status bar.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
    }

    // Anything that covers it (an app, App info, Home, the screen going off) closes it.
    override fun onStop() {
        super.onStop()
        if (!isFinishing) close()
    }

    open fun close() {
        if (!isFinishing) finish()
    }

    /**
     * The notification shade's footer (notification_2025_footer): two icon buttons with a wide
     * one between them, 48 dp high, 12 dp under the list and 16 dp in from the sides and the bottom.
     */
    protected fun footer(start: View, middle: View, end: View): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        bar.addView(start, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)))
        bar.addView(middle, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        bar.addView(end, LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)))
        return bar
    }

    /**
     * A footer button as the shade draws it: TextAppearance.NotificationFooterButtonRedesign (the
     * title-medium font at 16 sp, in ink, icons at 20 dp) on notif_footer_btn_background (20 dp
     * corners, 4 dp in from the top and the bottom, 20 dp of padding at the sides), filled with
     * surface container high, which this phone's palette makes the paper.
     */
    protected fun footerButton(text: Int, icon: Int, label: Int, onClick: () -> Unit) = CutText(this).apply {
        typeface = Typeface.create("variable-title-medium-emphasized", Typeface.NORMAL)
        textSize = 16f
        setTextColor(INK)
        gravity = Gravity.CENTER
        if (text != 0) setText(text)
        contentDescription = getString(label)
        if (icon != 0) {
            val glyph = getDrawable(icon)?.mutate()?.apply {
                setBounds(0, 0, dp(20), dp(20))
                setTint(INK)
            }
            setCompoundDrawablesRelative(glyph, null, null, null)
        }
        background = InsetDrawable(GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(PAPER)
        }, 0, dp(4), 0, dp(4))
        setPadding(dp(20), 0, dp(20), 0)
        setOnClickListener { onClick() }
    }

    /** The Kompakt app on a tab of its own choosing, or on its main page. */
    protected fun kompakt(tab: String? = null): Intent = Intent(this, KompaktActivity::class.java).apply {
        if (tab != null) putExtra(KompaktActivity.EXTRA_TAB, tab) else addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    protected fun start(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), noSplash(this))
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "kompakt-panel: cannot open $intent (${t.javaClass.simpleName})")
        }
    }

    protected fun appInfo(pkg: String): ApplicationInfo? = try {
        packageManager.getApplicationInfo(pkg, 0)
    } catch (t: Throwable) {
        null
    }

    companion object {
        /**
         * No animation and no starting window. Android draws an icon splash for every launch from a
         * system app and ignores the theme's windowDisablePreview; on e-ink that is a repaint of its own
         * before the screen. Needs START_TASKS_FROM_RECENTS, which uid system holds.
         */
        fun noSplash(c: Context): Bundle = ActivityOptions.makeCustomAnimation(c, 0, 0)
            .apply { setDisableStartingWindow(true) }.toBundle()
    }
}

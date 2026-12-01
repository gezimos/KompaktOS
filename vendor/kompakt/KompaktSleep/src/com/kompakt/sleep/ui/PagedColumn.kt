package com.kompakt.sleep.ui

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * A column that turns a page at a time, as the Kompakt app's does: a drag up or down moves to the
 * next or previous screenful, never a smooth scroll. On this panel a smooth scroll is a partial
 * refresh storm, so the whole point of this class is to replace it with one jump per gesture.
 */
class PagedColumn(context: Context) : ScrollView(context) {

    /** Rows go here; a page builds into this as into any column. */
    val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private var starts: List<Int> = listOf(0)
    private var page = 0
    private var downY = 0f

    /** How far a finger must travel before it counts as a page turn. */
    private val slop = 24 * context.resources.displayMetrics.density

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = true
        addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        recompute()
    }

    /** Where each page begins, in scroll coordinates. */
    private fun recompute() {
        val viewport = height - paddingTop - paddingBottom
        if (viewport <= 0) return
        val out = ArrayList<Int>()
        out.add(0)
        var pageTop = 0
        for (i in 0 until content.childCount) {
            val c = content.getChildAt(i)
            if (c.visibility == View.GONE) continue
            if (c.bottom - pageTop > viewport && c.top > pageTop) {
                pageTop = c.top
                out.add(pageTop)
            }
        }
        starts = out
        if (page >= starts.size) page = starts.size - 1
    }

    /** Let children have taps; take the gesture the moment it becomes a drag. */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.y
                return false
            }
            MotionEvent.ACTION_MOVE -> return abs(ev.y - downY) > slop
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = ev.y
            MotionEvent.ACTION_UP -> {
                val dy = ev.y - downY
                // Dragging up reveals what is below, so it goes forward.
                if (abs(dy) > slop) { if (dy < 0) next() else prev() }
            }
        }
        return true
    }

    fun next() = go(page + 1)
    fun prev() = go(page - 1)

    private fun go(target: Int) {
        val clamped = target.coerceIn(0, starts.size - 1)
        if (clamped == page) return
        page = clamped
        // scrollTo, never smoothScrollTo: the animation is the partial refresh storm this class avoids.
        scrollTo(0, starts[page])
    }
}

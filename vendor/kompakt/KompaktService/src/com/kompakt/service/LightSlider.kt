package com.kompakt.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * A slider over the front light's numbers, 1 (off) to 255, on the system slider's curve (each
 * number gets travel by how much it changes the light), ink on paper: a line and an
 * outlined paper thumb, nothing filled. The thumb follows the finger: [onMove] gets every
 * number on the way and [onPick] the one it is let go at. It lives in a sheet, so a drag
 * across it is its own, unlike StepSlider's on a page.
 */
@SuppressLint("ViewConstructor")
class LightSlider(
    context: Context,
    private var value: Int,
    ink: Int,
    paper: Int,
    private val onMove: (Int) -> Unit,
    private val onPick: (Int) -> Unit,
) : View(context) {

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
    private val thumb = 12 * d
    private val side = 28 * d

    init {
        isClickable = true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize((56 * d).toInt(), heightSpec))
    }

    private fun xOf(v: Int): Float = side + (width - 2 * side) * position(v)

    private fun valueAt(x: Float): Int = level(((x - side) / (width - 2 * side)).coerceIn(0f, 1f))

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        c.drawLine(side, y, width - side, y, line)
        val x = xOf(value)
        c.drawCircle(x, y, thumb, fill)
        c.drawCircle(x, y, thumb, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // The sheet's list scrolls; a drag along the slider is the slider's.
                parent?.requestDisallowInterceptTouchEvent(true)
                move(e.x)
            }
            MotionEvent.ACTION_MOVE -> move(e.x)
            MotionEvent.ACTION_UP -> {
                move(e.x)
                onPick(value)
            }
            MotionEvent.ACTION_CANCEL -> onPick(value)
        }
        return true
    }

    private fun move(x: Float) {
        val v = valueAt(x)
        if (v == value) return
        value = v
        onMove(v)
        invalidate()
    }

    /** One number up or down, from the − and + beside it; kept at once. */
    fun step(delta: Int) {
        val v = (value + delta).coerceIn(MIN, MAX)
        if (v == value) return
        value = v
        onMove(v)
        onPick(v)
        invalidate()
    }

    companion object {
        const val MIN = 1
        const val MAX = 255
        /** The system brightness slider's curve (frameworks_base 0178): an off zone, then 1 + 254^q. */
        private const val OFF_ZONE = 0.05f
        private val LN_STEPS = ln(254.0)

        fun position(v: Int): Float {
            if (v <= MIN) return 0f
            val q = (ln((v - 1).toDouble()) / LN_STEPS).toFloat().coerceIn(0f, 1f)
            return OFF_ZONE + q * (1f - OFF_ZONE)
        }

        fun level(p: Float): Int {
            if (p < OFF_ZONE) return MIN
            val q = ((p - OFF_ZONE) / (1f - OFF_ZONE)).coerceIn(0f, 1f)
            return (1 + exp(q * LN_STEPS)).roundToInt().coerceIn(2, MAX)
        }
    }
}

package com.kompakt.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * The auto brightness curve as a line, ink on paper: lux along the bottom on a log scale,
 * the front light up the side from Off to the curve's highest point, labelled as the page
 * labels it. Each point of the curve is a small outlined circle.
 */
@SuppressLint("ViewConstructor")
class LightGraph(
    context: Context,
    private val lux: FloatArray,
    private val steps: FloatArray,
    ink: Int,
    paper: Int,
) : View(context) {

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        strokeWidth = 2 * d
        style = Paint.Style.STROKE
    }
    private val axis = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        strokeWidth = d
        style = Paint.Style.STROKE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paper
        style = Paint.Style.FILL
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = 12 * resources.displayMetrics.scaledDensity
    }
    private val dot = 4 * d
    private val sideRoom = 40 * d
    private val bottomRoom = 20 * d
    private val maxLux = (lux.lastOrNull() ?: 10f).coerceAtLeast(10f)
    private val top = (steps.maxOrNull() ?: 2f).roundToInt().coerceAtLeast(2)

    private fun x(l: Float): Float {
        val w = width - paddingLeft - paddingRight - sideRoom
        return paddingLeft + sideRoom + w * (ln(l + 1.0) / ln(maxLux + 1.0)).toFloat()
    }

    private fun y(step: Float): Float {
        val h = height - paddingTop - paddingBottom - bottomRoom
        return paddingTop + h - h * (step - 1f) / (top - 1f)
    }

    override fun onDraw(c: Canvas) {
        val x0 = x(0f)
        val y0 = y(1f)
        c.drawLine(x0, paddingTop.toFloat(), x0, y0, axis)
        c.drawLine(x0, y0, x(maxLux), y0, axis)
        // Up the side: the highest point as the page shows it, Off at the bottom.
        text.textAlign = Paint.Align.RIGHT
        c.drawText(LightCurve.label(context, top), x0 - 6 * d, y(top.toFloat()) + text.textSize / 3, text)
        c.drawText(context.getString(R.string.light_curve_off), x0 - 6 * d, y0 + text.textSize / 3, text)
        // Along the bottom: 1, 10, 100, 1000 lux as far as the curve reaches, the last one named.
        val ticks = listOf(1f, 10f, 100f, 1000f).filter { it <= maxLux }
        ticks.forEachIndexed { i, l ->
            val tx = x(l)
            c.drawLine(tx, y0, tx, y0 + 3 * d, axis)
            val last = i == ticks.lastIndex
            text.textAlign = if (last && tx > width - 48 * d) Paint.Align.RIGHT else Paint.Align.CENTER
            val label = if (last) context.getString(R.string.light_curve_lux, l.roundToInt())
                else l.roundToInt().toString()
            c.drawText(label, tx, y0 + bottomRoom - 2 * d, text)
        }
        val path = Path()
        lux.indices.forEach { i ->
            if (i == 0) path.moveTo(x(lux[i]), y(steps[i])) else path.lineTo(x(lux[i]), y(steps[i]))
        }
        c.drawPath(path, line)
        lux.indices.forEach { i ->
            c.drawCircle(x(lux[i]), y(steps[i]), dot, fill)
            c.drawCircle(x(lux[i]), y(steps[i]), dot, line)
        }
    }
}

package com.kompakt.service

import android.content.Context
import android.hardware.display.BrightnessConfiguration
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.util.Log
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * The auto brightness curve, learned from the brightness slider. It is the framework's
 * brightness configuration, kept per user and applied at boot; its "nits" are Android's
 * brightness numbers (1 to 255, 1 off), as the overlay curve's (frameworks_base 0155).
 *
 * It starts as the image's curve (kompakt_brightness.xml). Each time the slider is let go
 * with auto on, frameworks_base 0167 sends the ambient lux and the level chosen, and
 * [learn] writes that point into the curve: points for about the same light (NEAR, on a
 * log scale) are replaced, so at that light the curve gives that level from then on, and
 * between points the light slides from one to the next. The last choice wins.
 *
 * Every number the app shows for the light is this one, 1 to 255; nothing is shown as a
 * percent. Kernel patch 0060 makes the light a straight line: each number adds the same
 * light, (number - 1) * 8 of the PWM's 4096, so 1 is off and every number is a step.
 * Numbers saved under the square law before it (kernel 0041) are converted once at boot by
 * [migrate], the same light in the new numbers.
 */
object LightCurve {
    private const val TAG = "KompaktLight"
    /** Marks a saved curve as this one, in kernel patch 0060's numbers. */
    private const val CURVE_ID = "kompakt-linear"
    /** A curve learned in the square law's numbers (kernel 0041), converted once by [migrate]. */
    private const val CURVE_ID_SQUARE = "kompakt-learned"
    /** The image's curve, as the overlay: lux and numbers, off from 300 lux. */
    private val BASE_LUX = floatArrayOf(0f, 1f, 9f, 25f, 63f, 173f, 300f)
    private val BASE_STEP = floatArrayOf(5f, 5f, 7f, 10f, 7f, 2f, 1f)
    /** Two lights within this of each other on ln(lux + 1), about one and a half times, are the same light. */
    private const val NEAR = 0.4

    /** Off, or the number itself. */
    fun label(ctx: Context, step: Int): String =
        if (step <= 1) ctx.getString(R.string.light_curve_off) else step.toString()

    /** The curve in use: lux and numbers. */
    fun points(ctx: Context): Pair<FloatArray, FloatArray> {
        val config = saved(ctx)
        if (config == null || config.description != CURVE_ID) return Pair(BASE_LUX.copyOf(), BASE_STEP.copyOf())
        val curve = config.curve
        return Pair(curve.first, curve.second)
    }

    /** The number the curve gives at [lux], straight between points, as the framework's spline. */
    fun at(ctx: Context, lux: Float): Int {
        val (x, y) = points(ctx)
        if (lux <= x.first()) return y.first().roundToInt()
        for (i in 1 until x.size) {
            if (lux <= x[i]) {
                val f = (lux - x[i - 1]) / (x[i] - x[i - 1])
                return (y[i - 1] + f * (y[i] - y[i - 1])).roundToInt()
            }
        }
        return y.last().roundToInt()
    }

    /** Writes the slider's point, [brightness] (0 to 1) at [lux], into the curve and saves it. */
    fun learn(ctx: Context, lux: Float, brightness: Float) {
        if (lux.isNaN() || lux < 0 || brightness.isNaN()) return
        val step = (1 + brightness.coerceIn(0f, 1f) * 254).roundToInt().coerceIn(1, 255).toFloat()
        val (x, y) = points(ctx)
        val t = ln(lux + 1.0)
        val keep = x.indices.filter { abs(ln(x[it] + 1.0) - t) >= NEAR }
        val px = ArrayList<Float>()
        val py = ArrayList<Float>()
        keep.forEach { px.add(x[it]); py.add(y[it]) }
        val at = px.indexOfFirst { it > lux }.let { if (it < 0) px.size else it }
        px.add(at, lux)
        py.add(at, step)
        // The dark end: the curve starts at 0 lux, so a point near it stands for it.
        if (px.first() > 0f) {
            px.add(0, 0f)
            py.add(0, py.first())
        }
        // The bright end: past the last point the light falls to off, unless it was chosen off.
        if (py.last() > 1f) {
            px.add(maxOf(px.last() * 1.5f, px.last() + 50f))
            py.add(1f)
        }
        save(ctx, px.toFloatArray(), py.toFloatArray())
        Log.i(TAG, "learned " + step.roundToInt() + " at " + lux + " lux")
    }

    /** Sets point [index] of the curve to [step] by hand, 1 off up to 255, and saves it. */
    fun set(ctx: Context, index: Int, step: Int) {
        val (x, y) = points(ctx)
        if (index !in y.indices) return
        val px = x.toMutableList()
        val py = y.toMutableList()
        py[index] = step.coerceIn(1, 255).toFloat()
        // The bright end, as in learn: past the last point the light falls to off, unless it is off.
        if (py.last() > 1f) {
            px.add(maxOf(px.last() * 1.5f, px.last() + 50f))
            py.add(1f)
        }
        save(ctx, px.toFloatArray(), py.toFloatArray())
        Log.i(TAG, "set " + py[index].roundToInt() + " at " + px[index] + " lux")
    }

    private fun save(ctx: Context, x: FloatArray, y: FloatArray) {
        val config = BrightnessConfiguration.Builder(x, y).setDescription(CURVE_ID).build()
        ctx.getSystemService(DisplayManager::class.java)?.setBrightnessConfiguration(config)
        Log.i(TAG, "curve " + x.indices.joinToString(" ") { "" + x[it].roundToInt() + ":" + y[it].roundToInt() })
    }

    /** Back to the image's curve: everything learned is forgotten. */
    fun reset(ctx: Context) {
        save(ctx, BASE_LUX.copyOf(), BASE_STEP.copyOf())
        Log.i(TAG, "curve reset")
    }

    /**
     * At boot, once: a curve learned in the square law's numbers is converted point by point to
     * the numbers that give the same light now, and with it the saved brightness and the
     * light-off memory, the two other places a number of the old scale lives. A curve from an
     * older page is replaced by the image's. A phone without a saved curve has nothing to
     * convert: its curve is the overlay's, already in the new numbers.
     */
    fun migrate(ctx: Context) {
        val config = saved(ctx) ?: return
        when (config.description) {
            CURVE_ID -> return
            CURVE_ID_SQUARE -> {
                val x: FloatArray = config.curve.first
                val y: FloatArray = config.curve.second
                save(ctx, x, FloatArray(y.size) { fromSquare(y[it].roundToInt()).toFloat() })
                val cr = ctx.contentResolver
                val now = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1)
                if (now > 1) Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, fromSquare(now))
                val prefs = ctx.getSharedPreferences("front_light", Context.MODE_PRIVATE)
                val last = prefs.getInt("light_last", -1)
                if (last > 1) prefs.edit().putInt("light_last", fromSquare(last)).apply()
                Log.i(TAG, "square-law numbers converted; brightness " + now + " -> " + fromSquare(now))
            }
            else -> {
                reset(ctx)
                Log.i(TAG, "curve from an older page replaced")
            }
        }
    }

    /** The duty the same [step] gave under kernel 0041's square law, 2040 * (step / 255)^2. */
    private fun squareDuty(step: Int): Int =
        if (step <= 0) 0 else maxOf(1, (step * step * 2040 + 32512) / 65025)

    /** A number of the square law's scale to the nearest number of the straight line, (n - 1) * 8; 1 (off) stays. */
    private fun fromSquare(step: Int): Int {
        if (step <= 1) return 1
        return (1 + (squareDuty(step) + 4) / 8).coerceIn(2, 255)
    }

    private fun saved(ctx: Context): BrightnessConfiguration? =
        ctx.getSystemService(DisplayManager::class.java)?.brightnessConfiguration
}

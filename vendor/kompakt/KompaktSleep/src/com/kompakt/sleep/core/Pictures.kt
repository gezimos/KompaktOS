package com.kompakt.sleep.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri

/** Photos, cut to the panel. */
object Pictures {
    /** The photo at [uri] as the panel's 480 x 800: whole on white (fit) or cropped (fill). Null if unreadable. */
    fun frame(c: Context, uri: Uri, fill: Boolean): Bitmap? =
        frame(ImageDecoder.createSource(c.contentResolver, uri), fill)

    /** The same, from any source: the cover KOReader saved. */
    fun frame(source: ImageDecoder.Source, fill: Boolean): Bitmap? =
        cut(source, SleepScreenApi.WIDTH, SleepScreenApi.HEIGHT, fill)

    /** The photo at [uri] cropped to fill [width] x [height]. Null if unreadable. */
    fun filled(c: Context, uri: Uri, width: Int, height: Int): Bitmap? =
        cut(ImageDecoder.createSource(c.contentResolver, uri), width, height, true)

    /** The photo as [width] x [height]: whole on white (fit) or cropped (fill). Null if unreadable. */
    private fun cut(source: ImageDecoder.Source, width: Int, height: Int, fill: Boolean): Bitmap? {
        val photo = try {
            ImageDecoder.decodeBitmap(source) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Twice the size is plenty; camera photos are far larger.
                val sample = minOf(info.size.width / (width * 2), info.size.height / (height * 2))
                if (sample > 1) d.setTargetSampleSize(sample)
            }
        } catch (e: Exception) {
            return null
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val scale = if (fill) maxOf(w / photo.width, h / photo.height)
                    else minOf(w / photo.width, h / photo.height)
        val pw = photo.width * scale
        val ph = photo.height * scale
        val left = (w - pw) / 2f
        val top = (h - ph) / 2f
        canvas.drawBitmap(photo, null, RectF(left, top, left + pw, top + ph), Paint(Paint.FILTER_BITMAP_FLAG))
        photo.recycle()
        return out
    }
}

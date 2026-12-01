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
    fun frame(source: ImageDecoder.Source, fill: Boolean): Bitmap? {
        val photo = try {
            ImageDecoder.decodeBitmap(source) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Twice the panel is plenty; camera photos are far larger.
                val sample = minOf(info.size.width / (SleepScreenApi.WIDTH * 2),
                    info.size.height / (SleepScreenApi.HEIGHT * 2))
                if (sample > 1) d.setTargetSampleSize(sample)
            }
        } catch (e: Exception) {
            return null
        }
        val w = SleepScreenApi.WIDTH.toFloat()
        val h = SleepScreenApi.HEIGHT.toFloat()
        val out = Bitmap.createBitmap(SleepScreenApi.WIDTH, SleepScreenApi.HEIGHT, Bitmap.Config.ARGB_8888)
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

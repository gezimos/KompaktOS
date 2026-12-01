package com.kompakt.service

import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import android.provider.Settings
import android.util.Log

/**
 * Kompakt: builds before the paper wallpaper (frameworks_base 0037) stored the old default, a plain
 * white picture, as the wallpaper, and an update keeps a stored wallpaper. The lock screen and the
 * always-on display then stay white in dark mode. A wallpaper that is still that plain white, or
 * the picture wallpaper with no picture of its own, is put back to the default once: the paper
 * wallpaper, white or black with dark mode. A picture the user chose is left alone.
 */
object PaperWallpaper {
    private const val KEY = "kompakt_paper_wallpaper"
    private const val VERSION = 1

    /** Worker thread: decodes the stored picture. */
    fun restoreOnce(context: Context) {
        val cr = context.contentResolver
        if (Settings.Secure.getInt(cr, KEY, 0) >= VERSION) return
        val wm = context.getSystemService(WallpaperManager::class.java) ?: return
        try {
            // A live wallpaper, the paper one included, is a choice. The lock screen's own picture,
            // if it has one, is looked at on its own: a photo there stays.
            val lockOwn = wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0
            if (wm.wallpaperInfo == null && oldDefault(wm, WallpaperManager.FLAG_SYSTEM)) {
                wm.clear(if (lockOwn) WallpaperManager.FLAG_SYSTEM
                         else WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                Log.i(Sysfs.TAG, "wallpaper: the old plain white one, put back to the paper wallpaper")
            }
            if (lockOwn && wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK) == null &&
                oldDefault(wm, WallpaperManager.FLAG_LOCK)) {
                wm.clear(WallpaperManager.FLAG_LOCK)
                Log.i(Sysfs.TAG, "wallpaper: the lock screen's plain white one, put back")
            }
            Settings.Secure.putInt(cr, KEY, VERSION)
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "wallpaper: check failed", t)
        }
    }

    /** No picture of its own (the built-in white one), or a picture that is white throughout. */
    private fun oldDefault(wm: WallpaperManager, which: Int): Boolean {
        val file = wm.getWallpaperFile(which) ?: return which == WallpaperManager.FLAG_SYSTEM
        val bitmap = file.use {
            BitmapFactory.decodeFileDescriptor(it.fileDescriptor, null,
                BitmapFactory.Options().apply { inSampleSize = 4 })
        } ?: return false
        try {
            for (y in 0 until bitmap.height step 2) {
                for (x in 0 until bitmap.width step 2) {
                    if (bitmap.getPixel(x, y) and 0xffffff != 0xffffff) return false
                }
            }
            return true
        } finally {
            bitmap.recycle()
        }
    }
}

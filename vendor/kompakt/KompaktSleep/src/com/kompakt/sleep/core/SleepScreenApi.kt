package com.kompakt.sleep.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle

/**
 * KompaktOS's sleep screen API. Static is the phone's picture, always underneath. While the AOD
 * switch has Dynamic on, the sleep app the user picked writes its pictures to one Uri; KompaktOS
 * converts them to the panel's 16 greys and paints them, at once if the phone sleeps. Only the
 * built-in Kompakt Sleep sets Static, the switch and how the sleep screen is painted.
 */
object SleepScreenApi {
    private val IMAGE: Uri = Uri.parse("content://com.kompakt.sleepscreen/image")
    private val STATIC: Uri = Uri.parse("content://com.kompakt.sleepscreen/static")

    /** getState's source while Android's AOD is the Dynamic choice. */
    const val ANDROID = "android"

    /** The action a sleep app's own screen answers to. */
    const val ACTION_SETTINGS = "com.kompakt.sleepscreen.action.SETTINGS"

    /** The panel. A picture of another size is fitted on white. */
    const val WIDTH = 480
    const val HEIGHT = 800

    /** What KompaktOS is set to; the defaults on a phone that cannot say. */
    class State(
        /** Dynamic is on now: the AOD switch is on and nothing holds it off. */
        val dynamic: Boolean = false,
        /** The AOD switch, as the Quick Settings tile sets it. */
        val dynamicSetting: Boolean = false,
        /** What holds Dynamic off while the switch is on: "saver", "mode", "reader", or null. */
        val dynamicOffBy: String? = null,
        /** What Dynamic shows: [ANDROID], or the sleep app's package. */
        val source: String? = null,
        /** The sleep screen is drawn in Quality (16 greys) instead of Fast (two inks, dithered). */
        val quality: Boolean = false,
        /** Minutes between always-on display updates; 0 is auto. */
        val aodRefresh: Int = 0,
        val aodWallpaper: Boolean = true,
        /** The lock screen clock as saved in Wallpaper & style (JSON), or null. */
        val clockFace: String? = null,
        /** The lock screen clock's size: 1 Dynamic, 0 Small. Dynamic from a phone that does not say. */
        val clockSize: Int = 1,
    )

    /** Whether this app draws the sleep screen now: picked, and Dynamic on. False on a phone without the API. */
    fun selected(c: Context): Boolean = try {
        c.contentResolver.query(IMAGE, null, null, null, null)?.use {
            it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow("selected")) == 1
        } ?: false
    } catch (e: RuntimeException) {
        false
    }

    /** Sends a picture. False when this app is not the phone's sleep app. */
    fun push(c: Context, picture: Bitmap): Boolean = try {
        c.contentResolver.openOutputStream(IMAGE, "w")?.use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        } ?: false
    } catch (e: Exception) {
        false
    }

    /** The picture the sleep screen has now, or null. */
    fun current(c: Context): Bitmap? = try {
        c.contentResolver.openInputStream(IMAGE)?.use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) {
        null
    }

    /** Back to the phone's default picture. False when this app is not the phone's sleep app. */
    fun clear(c: Context): Boolean = try {
        c.contentResolver.delete(IMAGE, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    fun state(c: Context): State {
        val b = call(c, "getState", null) ?: return State()
        return State(b.getBoolean("dynamic"), b.getBoolean("dynamicSetting"), b.getString("dynamicOffBy"),
            b.getString("source"), b.getBoolean("quality"), b.getInt("aodRefresh"),
            b.getBoolean("aodWallpaper", true), b.getString("clockFace"), b.getInt("clockSize", 1))
    }

    /** The AOD switch, the same one as the Quick Settings tile. Built-in app only. */
    fun setDynamicSetting(c: Context, on: Boolean) { call(c, "setDynamicSetting", on.toString()) }

    /** What Dynamic shows: [ANDROID] or a sleep app's package. Built-in app only. Blocking. */
    fun setSource(c: Context, source: String): Boolean = call(c, "setSource", source) != null

    /** The Static picture. Built-in app only. */
    fun pushStatic(c: Context, picture: Bitmap): Boolean = try {
        c.contentResolver.openOutputStream(STATIC, "w")?.use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        } ?: false
    } catch (e: Exception) {
        false
    }

    /** Static back to the phone's own picture. Built-in app only. */
    fun clearStatic(c: Context): Boolean = try {
        c.contentResolver.delete(STATIC, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    /** The Static picture as the panel shows it. Built-in app only. */
    fun staticPicture(c: Context): Bitmap? = try {
        c.contentResolver.openInputStream(STATIC)?.use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) {
        null
    }

    fun setQuality(c: Context, on: Boolean) { call(c, "setQuality", on.toString()) }

    fun setAodRefresh(c: Context, minutes: Int) { call(c, "setAodRefresh", minutes.toString()) }

    fun setAodWallpaper(c: Context, on: Boolean) { call(c, "setAodWallpaper", on.toString()) }

    /** The sleep app in use and every app that can be one. Only the built-in Kompakt Sleep may ask. */
    class Apps(val current: String?, val all: List<String>)

    fun apps(c: Context): Apps? = call(c, "getApps", null)?.let {
        Apps(it.getString("app"), it.getStringArrayList("apps") ?: emptyList())
    }


    /** E-reader mode: the apps whose page stays on the screen when the phone locks in them. */
    fun readerApps(c: Context): List<String> =
        call(c, "getReaderApps", null)?.getStringArrayList("apps").orEmpty()

    fun setReaderApps(c: Context, apps: List<String>) { call(c, "setReaderApps", apps.joinToString(",")) }

    /** E-reader mode: the reading apps whose lock shows a book's cover instead of the page. Built-in app only. */
    fun readerCoverApps(c: Context): List<String> =
        call(c, "getReaderCoverApps", null)?.getStringArrayList("apps").orEmpty()

    fun setReaderCoverApps(c: Context, apps: List<String>) { call(c, "setReaderCoverApps", apps.joinToString(",")) }

    private val READER_COVER: Uri = Uri.parse("content://com.kompakt.sleepscreen/reader_cover")

    /** The cover such a lock shows. False on a KompaktOS without it. */
    fun pushReaderCover(c: Context, picture: Bitmap): Boolean = try {
        c.contentResolver.openOutputStream(READER_COVER, "w")?.use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        } ?: false
    } catch (e: Exception) {
        false
    }

    /** No cover: such a lock keeps the page. */
    fun clearReaderCover(c: Context): Boolean = try {
        c.contentResolver.delete(READER_COVER, null, null) > 0
    } catch (e: RuntimeException) {
        false
    }

    private fun call(c: Context, method: String, arg: String?): Bundle? = try {
        c.contentResolver.call(IMAGE, method, arg, null)
    } catch (e: RuntimeException) {
        null    // not the phone's sleep app, or a KompaktOS without this call
    }
}

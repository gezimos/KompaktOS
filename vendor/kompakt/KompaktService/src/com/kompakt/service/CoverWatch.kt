package com.kompakt.service

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.FileObserver
import android.util.Log
import java.io.File

/**
 * Kompakt: KOReader's cover file (its Cover image plugin) at the top of the shared storage.
 * KOReader has all-files access, so MediaStore never hears of its writes and Kompakt Sleep
 * cannot watch for them. This service always runs, so it watches and tells Kompakt Sleep.
 */
object CoverWatch {
    /** To Kompakt Sleep, which reads the file again. Only the system may send it. */
    const val ACTION_COVER = "com.kompakt.sleepscreen.action.COVER_CHANGED"
    private const val NAME = "cover.jpg"
    private const val EVENTS = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.DELETE

    /** Held: a collected observer stops watching. */
    private var observer: FileObserver? = null

    /** Main thread. Shared storage is there only once the user is unlocked, so every unlock tries. */
    fun start(c: Context) {
        if (observer != null) return
        val dir = Environment.getExternalStorageDirectory()
        if (!dir.isDirectory) return
        val app = c.applicationContext
        observer = object : FileObserver(dir, EVENTS) {
            override fun onEvent(event: Int, path: String?) {
                if (path == NAME) changed(app)
            }
        }.also { it.startWatching() }
        Log.i(SleepScreenProvider.TAG, "watching ${File(dir, NAME)} for KOReader's cover")
    }

    fun stop() {
        observer?.stopWatching()
        observer = null
    }

    /** Only when Kompakt Sleep can show it: the sleep app, or E-reader mode's cover. */
    private fun changed(c: Context) {
        if (SleepImage.app(c) != SleepImage.OFFICIAL && SleepImage.coverApps(c).isEmpty()) return
        Log.i(SleepScreenProvider.TAG, "$NAME changed: telling ${SleepImage.OFFICIAL}")
        c.sendBroadcast(Intent(ACTION_COVER).setPackage(SleepImage.OFFICIAL))
    }
}

package com.kompakt.sleep.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The cover of the book open in KOReader. Its Cover image plugin (Menu, Cover image, Save cover
 * image) writes the cover to a file each time a book opens: cover.jpg at the top of the shared
 * storage, unless another file is set there. The Book cover sleep screen shows it, and so does a
 * lock in KOReader when E-reader mode is set to the cover.
 *
 * A copy of the last cover that read whole is kept: a file caught half written leaves it. No file
 * at all removes it (the cover is off in KOReader).
 */
object Cover {
    /** KOReader's builds: the Kompakt build (its own name since kompakt8), release, F-Droid, debug. */
    val KOREADER = listOf("org.koreader.launcher.kompakt", "org.koreader.launcher", "org.koreader.launcher.fdroid", "org.koreader.launcher.debug")

    /** Who has shown which cover: the Book cover kind, and the lock in KOReader. */
    const val KIND = "kind"
    const val READER = "reader"

    enum class Status { NO_ACCESS, MISSING, FOUND }

    private const val KEY_URI = "cover_uri"
    private const val KEY_VERSION = "cover_version"
    private const val KEY_SHOWN = "cover_shown_"
    private const val COPY = "cover_last"
    /** A cover file is far smaller; a larger one is not read. */
    private const val MAX_BYTES = 20L * 1024 * 1024

    private val lock = Any()

    /** adb logcat -s KompaktCover */
    const val TAG = "KompaktCover"

    /** KOReader's own default on Android. */
    fun defaultFile(): File = File(Environment.getExternalStorageDirectory(), "cover.jpg")

    /** A file chosen in place of KOReader's default, for another path set in KOReader; or null. */
    fun picked(c: Context): Uri? = Screens.prefs(c).getString(KEY_URI, null)?.let(Uri::parse)

    fun setPicked(c: Context, uri: String?) {
        val e = Screens.prefs(c).edit()
        if (uri == null) e.remove(KEY_URI) else e.putString(KEY_URI, uri)
        e.apply()
    }

    /** The default file needs the pictures permission, granted with the system image; a chosen one carries its own. */
    fun allowed(c: Context): Boolean = picked(c) != null ||
        c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED

    fun installed(c: Context, pkg: String): Boolean = try {
        c.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun koreaderInstalled(c: Context): Boolean = KOREADER.any { installed(c, it) }

    /** [index]: a default file MediaStore does not know is added to it first. Worker threads only then. */
    private fun open(c: Context, index: Boolean): ParcelFileDescriptor? {
        val uri = picked(c)
        if (uri != null) return try {
            c.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            null    // no longer readable
        }
        val f = defaultFile()
        fun read() = try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: Exception) {
            null    // not there, or not in MediaStore
        }
        return read() ?: if (index && addToMediaStore(c, f)) read() else null
    }

    /**
     * KOReader has all-files access, so MediaStore skips the files it writes, and the pictures
     * permission opens only files MediaStore lists. Any app may ask for a file to be added.
     */
    private fun addToMediaStore(c: Context, f: File): Boolean {
        val done = CountDownLatch(1)
        var added = false
        MediaScannerConnection.scanFile(c, arrayOf(f.path), null) { _, uri ->
            added = uri != null
            done.countDown()
        }
        done.await(5, TimeUnit.SECONDS)
        if (added) Log.i(TAG, "${f.name} added to MediaStore, so it can be read")
        return added
    }

    /** For the settings row, on the main thread: the copy, or a file that opens as it is. */
    fun status(c: Context): Status {
        if (!allowed(c)) return Status.NO_ACCESS
        if (version(c).isNotEmpty()) return Status.FOUND
        val fd = open(c, index = false) ?: return Status.MISSING
        fd.close()
        return Status.FOUND
    }

    /** Brings the copy up to date with the file. Worker threads. */
    fun update(c: Context) {
        synchronized(lock) {
            if (!allowed(c)) return
            val fd = open(c, index = true)
            if (fd == null) {
                if (version(c).isNotEmpty()) Log.i(TAG, "no cover file: the default picture")
                forget(c)
                return
            }
            fd.use {
                val st = try {
                    Os.fstat(it.fileDescriptor)
                } catch (e: Exception) {
                    return
                }
                // Inode, time and size: KOReader writes in place or replaces the file.
                val stamp = "${st.st_ino}:${st.st_mtim.tv_sec}.${st.st_mtim.tv_nsec}:${st.st_size}"
                if (stamp == version(c)) return
                if (st.st_size <= 0 || st.st_size > MAX_BYTES) return
                val bytes = try {
                    FileInputStream(it.fileDescriptor).readBytes()
                } catch (e: Exception) {
                    return
                }
                // Half written, or not a picture: the last cover stays.
                if (!decodes(bytes)) {
                    Log.i(TAG, "cover file does not read (${bytes.size} bytes): the last one stays")
                    return
                }
                val f = File(c.filesDir, COPY)
                val tmp = File(f.path + ".tmp")
                try {
                    FileOutputStream(tmp).use { out -> out.write(bytes) }
                } catch (e: Exception) {
                    return
                }
                if (!tmp.renameTo(f)) return
                Screens.prefs(c).edit().putString(KEY_VERSION, stamp).apply()
                Log.i(TAG, "new cover (${bytes.size} bytes)")
            }
        }
    }

    private fun forget(c: Context) {
        File(c.filesDir, COPY).delete()
        Screens.prefs(c).edit().remove(KEY_VERSION).apply()
    }

    /** A complete picture: without a partial-image listener ImageDecoder refuses a truncated one. */
    private fun decodes(bytes: ByteArray): Boolean = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetSampleSize(8)
        }.recycle()
        true
    } catch (e: Exception) {
        false
    }

    /** The cover in the copy, by its file's stamp; "" for none. */
    fun version(c: Context): String = Screens.prefs(c).getString(KEY_VERSION, null) ?: ""

    /** The version [who] last showed. */
    fun shown(c: Context, who: String): String? = Screens.prefs(c).getString(KEY_SHOWN + who, null)

    fun setShown(c: Context, who: String, version: String?) {
        val e = Screens.prefs(c).edit()
        if (version == null) e.remove(KEY_SHOWN + who) else e.putString(KEY_SHOWN + who, version)
        e.apply()
    }

    /** The file brought up to date, then the copy as the panel's 480 x 800, and its version. */
    fun picture(c: Context, fill: Boolean): Pair<Bitmap?, String> = synchronized(lock) {
        update(c)
        val f = File(c.filesDir, COPY)
        val picture = if (f.exists()) Pictures.frame(ImageDecoder.createSource(f), fill) else null
        picture to version(c)
    }

    // ------------------------------------------------------- E-reader mode's choice

    /** A lock in KOReader shows the cover instead of the page. KompaktOS keeps the choice. */
    fun inReader(c: Context): Boolean = SleepScreenApi.readerCoverApps(c).isNotEmpty()

    /** Blocking. On, KOReader becomes a reading app too and its cover goes to KompaktOS at the next check. */
    fun setInReader(c: Context, on: Boolean) {
        if (on) {
            val readers = SleepScreenApi.readerApps(c)
            val add = KOREADER.filter { installed(c, it) && it !in readers }
            if (add.isNotEmpty()) SleepScreenApi.setReaderApps(c, readers + add)
            SleepScreenApi.setReaderCoverApps(c, KOREADER)
        } else {
            SleepScreenApi.setReaderCoverApps(c, emptyList())
        }
        setShown(c, READER, null)
    }

    /** The cover for a lock in KOReader, or none, so that lock keeps the page. True if KompaktOS took it. */
    fun sendToReader(c: Context, fill: Boolean): Pair<Boolean, String> {
        val (picture, version) = picture(c, fill)
        val sent = if (picture != null) SleepScreenApi.pushReaderCover(c, picture)
                   else SleepScreenApi.clearReaderCover(c)
        picture?.recycle()
        Log.i(TAG, "E-reader mode: ${if (picture != null) "cover" else "no cover"} sent, ${if (sent) "taken" else "refused"}")
        return sent to version
    }
}

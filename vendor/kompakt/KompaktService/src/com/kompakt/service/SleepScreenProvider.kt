package com.kompakt.service

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.WorkSource
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kompakt: the sleep screen API, content://com.kompakt.sleepscreen/image. While the AOD switch has
 * Dynamic on, the sleep app writes its pictures here; Static (/static) and how every sleep screen
 * behaves are set by the built-in Kompakt Sleep only. getState tells any sleep app where it stands.
 */
class SleepScreenProvider : ContentProvider() {
    companion object {
        const val TAG = "KompaktSleep"
        private const val MAX_BYTES = 20L * 1024 * 1024
        /** A 480 x 800 picture is well under this. */
        private const val MAX_APP_BYTES = 4 * 1024 * 1024
        /** Pictures on their way from the sleep app at once; more are refused. */
        private const val MAX_STREAMS = 2
        /** A picture that stops coming for this long is dropped. */
        private const val STALL_MS = 10_000
        private const val WAKE_MS = 10_000L
        /** Calls only the built-in Kompakt Sleep may make. */
        private val PICKER = setOf("getApps", "setApp", "getReaderApps", "setReaderApps",
            "getReaderCoverApps", "setReaderCoverApps")
        /** content://com.kompakt.sleepscreen/reader_cover: E-reader mode's book cover, from the built-in Kompakt Sleep. */
        private const val READER_COVER = "reader_cover"
        /** content://com.kompakt.sleepscreen/reader_page?rotation=N: the next page, turned while locked (ReaderKeys). */
        private const val READER_PAGE = "reader_page"
        /** content://com.kompakt.sleepscreen/static: the Static picture, from the built-in Kompakt Sleep. */
        private const val STATIC = "static"
        /** Calls that change the phone's sleep screen for every app: the built-in Kompakt Sleep only. */
        private val OFFICIAL_ONLY = setOf("setDynamicSetting", "setSource", "setQuality",
            "setAodRefresh", "setAodWallpaper")
    }

    private val worker by lazy {
        Handler(HandlerThread("KompaktSleep").apply { start() }.looper)
    }

    /** The process starts with the first call: the state is watched from here on. */
    override fun onCreate(): Boolean {
        context?.let { SleepImage.start(it) }
        return true
    }

    /** The calling app, if it is the sleep app; [drawing]: and Dynamic is on with it as the source. */
    private fun source(c: Context, action: String, drawing: Boolean = false): String {
        val pkg = callingPackage ?: throw SecurityException("no calling package")
        val asks = c.checkCallingPermission(SleepImage.PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (!asks || pkg != SleepImage.app(c)) {
            Log.i(TAG, "refused $pkg ($action, not the sleep app)")
            throw SecurityException("$pkg is not the sleep app: the user picks it in Kompakt, Display, Sleep screen")
        }
        if (drawing && !SleepImage.drawsNow(c, pkg)) {
            Log.i(TAG, "refused $pkg ($action, the sleep screen is Static or Android AOD)")
            throw SecurityException("the sleep screen is not $pkg's now: getState says when it is")
        }
        return pkg
    }

    private fun cache(c: Context): File = c.createDeviceProtectedStorageContext().cacheDir

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val c = context ?: throw FileNotFoundException()
        if (uri.lastPathSegment == READER_COVER) return readerCover(c, mode)
        if (uri.lastPathSegment == READER_PAGE) return readerPage(c, uri, mode)
        if (uri.lastPathSegment == STATIC) return static(c, mode)
        if (!mode.contains('w')) return read(c)
        val pkg = source(c, "write", drawing = true)
        val uid = Binder.getCallingUid()
        // Read into memory through a pipe: nothing is written to storage, and the size is capped as it comes.
        if (streams.incrementAndGet() > MAX_STREAMS) {
            streams.decrementAndGet()
            Log.i(TAG, "refused $pkg (write, $MAX_STREAMS pictures already on their way)")
            throw FileNotFoundException("busy: $MAX_STREAMS pictures already on their way")
        }
        try {
            // Held from here, so the phone cannot fall asleep between the app's write and the paint.
            hold(c, uid, pkg)
            val (readEnd, writeEnd) = ParcelFileDescriptor.createReliablePipe()
            readers.execute {
                val bytes = try {
                    readAll(readEnd, pkg)
                } finally {
                    streams.decrementAndGet()
                }
                if (bytes != null) offer(c, Incoming(pkg, uid, bytes))
            }
            return writeEnd
        } catch (t: Throwable) {
            streams.decrementAndGet()
            throw t
        }
    }

    // ------------------------------------------------- the sleep app's pictures

    /** A picture, or a clear when [bytes] is null. */
    private class Incoming(val pkg: String, val uid: Int, val bytes: ByteArray?)

    private val streams = AtomicInteger()
    private val readers = Executors.newFixedThreadPool(MAX_STREAMS)
    private val slotLock = Any()
    /** Only the newest waits: a picture not yet painted is replaced by the next. */
    private var pending: Incoming? = null
    private var draining = false
    private var wake: PowerManager.WakeLock? = null

    /** The pipe to its end, at most [MAX_APP_BYTES]; null if it is larger, stalls or breaks. */
    private fun readAll(pipe: ParcelFileDescriptor, pkg: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        try {
            val fd = pipe.fileDescriptor
            val poll = arrayOf(StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() })
            while (true) {
                if (Os.poll(poll, STALL_MS) == 0) {
                    Log.w(TAG, "dropped $pkg (nothing sent for ${STALL_MS / 1000} s)")
                    pipe.closeWithError("stalled")
                    return null
                }
                val n = Os.read(fd, buf, 0, buf.size)
                if (n <= 0) break
                if (out.size() + n > MAX_APP_BYTES) {
                    Log.w(TAG, "dropped $pkg (over ${MAX_APP_BYTES / 1024 / 1024} MB)")
                    pipe.closeWithError("over ${MAX_APP_BYTES / 1024 / 1024} MB")
                    return null
                }
                out.write(buf, 0, n)
            }
            pipe.close()
        } catch (t: Throwable) {
            Log.w(TAG, "dropped $pkg (${t.javaClass.simpleName})")
            runCatching { pipe.close() }
            return null
        }
        return if (out.size() > 0) out.toByteArray() else null
    }

    /** One wake lock, billed to the app that sends: battery usage names it. */
    private fun hold(c: Context, uid: Int, pkg: String) = synchronized(slotLock) {
        val lock = wake ?: c.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Kompakt:sleepscreen")
            ?.apply { setReferenceCounted(false) }
            ?.also { wake = it }
            ?: return@synchronized
        try {
            lock.setWorkSource(WorkSource(uid, pkg))
        } catch (t: Throwable) {
            // unattributed, still held
        }
        lock.acquire(WAKE_MS)
    }

    private fun offer(c: Context, item: Incoming) {
        hold(c, item.uid, item.pkg)
        synchronized(slotLock) {
            if (pending?.bytes != null) Log.i(TAG, "${item.pkg}: a newer picture replaces the one waiting")
            pending = item
            if (!draining) {
                draining = true
                worker.post { drain(c) }
            }
        }
    }

    /** Worker thread: one at a time, so clears and previews queued here get their turn between pictures. */
    private fun drain(c: Context) {
        val item = synchronized(slotLock) {
            pending.also { pending = null } ?: run {
                draining = false
                release()
                null
            }
        } ?: return
        try {
            when {
                item.pkg != SleepImage.app(c) -> Log.i(TAG, "dropped ${item.pkg} (no longer the sleep app)")
                item.bytes == null -> {
                    SleepImage.clearFromApp(c)
                    Log.i(TAG, "cleared by ${item.pkg}")
                }
                SleepImage.setFromApp(c, item.bytes) -> Log.i(TAG, "set by ${item.pkg} (${item.bytes.size} bytes)")
                else -> Log.w(TAG, "dropped ${item.pkg} (not a picture)")
            }
        } finally {
            synchronized(slotLock) {
                if (pending != null) {
                    worker.post { drain(c) }
                } else {
                    draining = false
                    release()
                }
            }
        }
    }

    /** Nothing waiting and nothing on its way: the phone may sleep. */
    private fun release() {
        if (streams.get() == 0 && wake?.isHeld == true) wake?.release()
    }

    /** Static: Kompakt Sleep writes the user's picture, reads it back for its preview. */
    private fun static(c: Context, mode: String): ParcelFileDescriptor {
        requireOfficial(c, "static picture")
        if (!mode.contains('w')) {
            val picture = onWorker { SleepImage.staticPicture(c) } ?: throw FileNotFoundException("no picture")
            return png(c, picture)
        }
        val tmp = File.createTempFile("sleep_static_", ".tmp", cache(c))
        return ParcelFileDescriptor.open(tmp,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or
                ParcelFileDescriptor.MODE_WRITE_ONLY, worker) {
            try {
                val size = tmp.length()
                when {
                    size == 0L || size > MAX_BYTES -> Log.w(TAG, "static picture dropped ($size bytes)")
                    SleepImage.setStatic(c, tmp) -> Log.i(TAG, "static picture set ($size bytes)")
                    else -> Log.w(TAG, "static picture dropped (not a picture)")
                }
            } finally {
                tmp.delete()
            }
        }
    }

    /** E-reader mode's cover, written only: a lock in KOReader shows it in place of the page. */
    private fun readerCover(c: Context, mode: String): ParcelFileDescriptor {
        if (!mode.contains('w')) throw FileNotFoundException("the reader cover is written only")
        requireOfficial(c, "reader cover")
        val tmp = File.createTempFile("reader_cover_", ".tmp", cache(c))
        return ParcelFileDescriptor.open(tmp,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or
                ParcelFileDescriptor.MODE_WRITE_ONLY, worker) {
            try {
                val size = tmp.length()
                when {
                    size == 0L || size > MAX_BYTES -> Log.w(TAG, "reader cover dropped ($size bytes)")
                    SleepImage.setReaderCover(c, tmp) -> Log.i(TAG, "reader cover set ($size bytes)")
                    else -> Log.w(TAG, "reader cover dropped (not a picture)")
                }
            } finally {
                tmp.delete()
            }
        }
    }

    /** Only the newest page is painted; one that waited behind it is dropped. */
    @Volatile
    private var pageSeq = 0

    /** The reading app locked in, with its page kept, sends the page a volume key turned to. */
    private fun readerPage(c: Context, uri: Uri, mode: String): ParcelFileDescriptor {
        if (!mode.contains('w')) throw FileNotFoundException("the reader page is written only")
        val pkg = callingPackage
        if (pkg == null || pkg != SleepImage.pageReader) {
            Log.i(TAG, "refused $pkg (reader page, not the reading app locked with its page)")
            throw SecurityException("$pkg has no page kept on the screen")
        }
        val rotation = uri.getQueryParameter("rotation")?.toIntOrNull()?.takeIf { it in 0..3 } ?: 0
        val seq = ++pageSeq
        val tmp = File.createTempFile("reader_page_", ".tmp", cache(c))
        return ParcelFileDescriptor.open(tmp,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or
                ParcelFileDescriptor.MODE_WRITE_ONLY, worker) {
            try {
                val size = tmp.length()
                when {
                    seq != pageSeq -> Log.i(TAG, "reader page dropped (a newer one follows)")
                    size == 0L || size > MAX_BYTES -> Log.w(TAG, "reader page dropped ($size bytes)")
                    SleepImage.showReaderPage(tmp, rotation) -> Log.i(TAG, "reader page from $pkg painted ($size bytes)")
                    else -> Log.w(TAG, "reader page from $pkg not painted")
                }
            } finally {
                tmp.delete()
                if (seq == pageSeq) ReaderKeys.done()
            }
        }
    }

    private fun requireOfficial(c: Context, what: String) {
        if (official(c)) return
        Log.i(TAG, "refused $callingPackage ($what, not the built-in sleep app)")
        throw SecurityException("$callingPackage may not set the $what")
    }

    /**
     * What the sleep screen holds now, as a PNG, for Kompakt Sleep. Another sleep app gets only its
     * own last picture back: the node can hold Android's AOD, with the notifications on it.
     */
    private fun read(c: Context): ParcelFileDescriptor {
        val official = official(c)
        if (!official) source(c, "read")
        val picture = onWorker { if (official) SleepImage.current() else SleepImage.appPicture(c) }
            ?: throw FileNotFoundException("no picture")
        return png(c, picture)
    }

    /** Behind the pictures and clears queued before it: a preview read right after a change gets the new one. */
    private fun onWorker(work: () -> Bitmap?): Bitmap? {
        val task = FutureTask { work() }
        if (Looper.myLooper() == worker.looper) task.run() else worker.post(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (e: Exception) {
            null
        }
    }

    private fun png(c: Context, picture: Bitmap): ParcelFileDescriptor {
        val tmp = File.createTempFile("sleep_out_", ".png", cache(c))
        try {
            FileOutputStream(tmp).use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            picture.recycle()
            tmp.delete()    // the open descriptor keeps it readable
        }
    }

    /** Back to the phone's own picture; the app stays the sleep app. */
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        val c = context ?: return 0
        if (uri.lastPathSegment == READER_COVER) {
            requireOfficial(c, "reader cover")
            worker.post {
                SleepImage.clearReaderCover(c)
                Log.i(TAG, "reader cover cleared")
            }
            return 1
        }
        if (uri.lastPathSegment == STATIC) {
            requireOfficial(c, "static picture")
            worker.post {
                SleepImage.clearStatic(c)
                Log.i(TAG, "static picture cleared")
            }
            return 1
        }
        // Through the same slot as the pictures, so a clear and a picture keep their order.
        offer(c, Incoming(source(c, "clear"), Binder.getCallingUid(), null))
        return 1
    }

    /**
     * One row: whether the caller draws the sleep screen now (it is the sleep app, Dynamic is on and
     * not Android's AOD), and the panel's size. A sleep app that is not selected sets no alarms.
     */
    override fun query(uri: Uri, projection: Array<String>?, selection: String?,
                       selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        val c = context
        val pkg = callingPackage
        val selected = c != null && pkg != null && Binder.clearCallingIdentity().let { id ->
            try { SleepImage.drawsNow(c, pkg) } finally { Binder.restoreCallingIdentity(id) }
        }
        return MatrixCursor(arrayOf("selected", "width", "height")).apply {
            addRow(arrayOf<Any>(if (selected) 1 else 0, SleepImage.W, SleepImage.H))
        }
    }

    /** How the sleep screen behaves, read and set by the sleep app. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        if (method in PICKER) return picker(c, method, arg)
        // Kompakt Sleep sets how every sleep screen is painted, whichever app draws it; another sleep app reads.
        if (method in OFFICIAL_ONLY) requireOfficial(c, method)
        val pkg = if (official(c)) SleepImage.OFFICIAL else source(c, method)
        val cr = c.contentResolver
        val on = arg == "true"
        // The settings below are the system's to write, not the calling app's.
        val identity = Binder.clearCallingIdentity()
        try {
            return change(c, cr, method, arg, on)?.also {
                if (method != "getState") Log.i(TAG, "$method($arg) by $pkg")
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    /** Kompakt Sleep, the built-in sleep app, lists every sleep app and hands the screen to one. */
    /** The caller is the built-in Kompakt Sleep: a system app under its package name, holding the permission. */
    private fun official(c: Context): Boolean {
        if (callingPackage != SleepImage.OFFICIAL) return false
        val system = try {
            c.packageManager.getApplicationInfo(SleepImage.OFFICIAL, 0).flags and
                android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        return system && c.checkCallingPermission(SleepImage.PERMISSION) == PackageManager.PERMISSION_GRANTED
    }

    private fun picker(c: Context, method: String, arg: String?): Bundle? {
        val pkg = callingPackage
        if (!official(c)) {
            Log.i(TAG, "refused $pkg ($method, not the built-in sleep app)")
            throw SecurityException("$pkg may not choose the sleep app")
        }
        val identity = Binder.clearCallingIdentity()
        try {
            val all = SleepImage.candidates(c)
            when (method) {
                "getReaderApps" -> return Bundle().apply {
                    putStringArrayList("apps", ArrayList(SleepImage.readerApps(c)))
                }
                "setReaderApps" -> {
                    SleepImage.setReaderApps(c, arg.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() })
                    Log.i(TAG, "reading apps: ${arg.orEmpty()}")
                    return Bundle()
                }
                "getReaderCoverApps" -> return Bundle().apply {
                    putStringArrayList("apps", ArrayList(SleepImage.coverApps(c)))
                }
                "setReaderCoverApps" -> {
                    SleepImage.setCoverApps(c, arg.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() })
                    Log.i(TAG, "reading apps showing the cover: ${arg.orEmpty()}")
                    return Bundle()
                }
            }
            if (method == "getApps") return Bundle().apply {
                putString("app", SleepImage.app(c))
                putStringArrayList("apps", ArrayList(all))
            }
            if (arg == null || arg !in all) return null
            SleepImage.setApp(c, arg)
            Log.i(TAG, "sleep app $arg, chosen in $pkg")
            return Bundle()
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun change(c: Context, cr: android.content.ContentResolver, method: String,
                       arg: String?, on: Boolean): Bundle? {
        when (method) {
            "getState" -> return Bundle().apply {
                // Dynamic on: the AOD switch is on, and nothing (battery saver, a mode, a reading app) holds it off.
                putBoolean("dynamic", SleepImage.dynamicNow(c))
                putBoolean("dynamicSetting", SleepImage.dynamicSetting)
                putString("dynamicOffBy", SleepImage.dynamicOffBy)
                // What Dynamic shows: "android" (Android's AOD) or the sleep app's package.
                putString("source", SleepImage.source(c))
                putBoolean("aod", SleepImage.androidKind(c))
                putBoolean("quality", SleepImage.paintQuality(c))
                putInt("aodRefresh", Settings.Secure.getInt(cr, SleepImage.KEY_AOD_REFRESH, 0))
                putBoolean("aodWallpaper", Settings.Secure.getInt(cr, SleepImage.KEY_AOD_WALLPAPER, 1) != 0)
                // The clock face chosen in Wallpaper & style, which a sleep app may not read itself.
                putString("clockFace", Settings.Secure.getString(cr, "lock_screen_custom_clock_face"))
                // Its size there: 1 Dynamic (large until notifications come), 0 Small.
                putInt("clockSize", Settings.Secure.getInt(cr, "lockscreen_use_double_line_clock",
                    android.content.res.Resources.getSystem().getInteger(
                        com.android.internal.R.integer.config_doublelineClockDefault)))
            }
            "setDynamicSetting" -> SleepImage.setDynamicSetting(c, on)
            "setSource" -> {
                val src = arg ?: return null
                if (src != SleepImage.SOURCE_ANDROID && src !in SleepImage.candidates(c)) return null
                SleepImage.setSource(c, src)
            }
            "setQuality" -> SleepImage.setPaintQuality(c, on)
            "setAodRefresh" -> {
                val minutes = arg?.toIntOrNull()?.takeIf { it in intArrayOf(0, 1, 5, 10, 60) } ?: return null
                Settings.Secure.putInt(cr, SleepImage.KEY_AOD_REFRESH, minutes)
            }
            "setAodWallpaper" -> Settings.Secure.putInt(cr, SleepImage.KEY_AOD_WALLPAPER, if (on) 1 else 0)
            else -> return null
        }
        return Bundle()
    }

    override fun getType(uri: Uri): String = "image/*"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<String>?): Int = 0
}

package com.kompakt.service

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.display.AmbientDisplayConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Kompakt: the sleep screen the e-ink driver paints at power down, via /sys/einkinfo/sleep_image.
 *
 * Static is the default and the fallback: the user's picture or the phone's own. Dynamic goes on
 * top of it while Android's AOD is on (the Quick Settings tile, Settings, or the sleep app's
 * switch) and neither battery saver nor a mode keeps the screen dark. Dynamic is either Android's
 * AOD, which SystemUI draws into the same node, or the sleep app's pictures (SleepScreenProvider).
 * This app only reads the AOD switch; it writes it only when the user flips the sleep app's switch.
 */
object SleepImage {
    private const val NODE = "/sys/einkinfo/sleep_image"
    /** The frame built into meink.ko (ours, from the vendor image). The kernel keeps it aside before the first write. */
    private const val STOCK_NODE = "/sys/einkinfo/sleep_image_stock"

    const val W = 480
    const val H = 800
    private const val BYTES = W * H * 4

    /** Static: the user's picture as the panel's frame; none is the phone's own. */
    private const val FRAME = "sleep_image.frame"
    /** Up to 1.3 the Kompakt app kept the picture it was made from. */
    private const val SOURCE = "sleep_image_source.png"
    /** Dynamic: the sleep app's last picture. */
    private const val APP_FRAME = "sleep_image_app.frame"

    /** 1: the driver's power-down paint waits for SystemUI's picture of the always-on display. */
    private const val DEFER_NODE = "/sys/einkinfo/sleep_image_defer"
    /** Vendor 347: 1 and the power-down leaves the glass as it is (E-reader mode). */
    private const val KEEP_NODE = "/sys/einkinfo/sleep_image_keep"
    /** Write 1: the driver paints a newly written picture on the sleeping panel. */
    private const val REPAINT_NODE = "/sys/einkinfo/sleep_image_repaint"
    /** 0: the driver paints the sleep screen in A2, dithered (Fast); 1: in GL16 (Quality). */
    private const val PAINT_NODE = "/sys/einkinfo/sleep_image_mode"
    /** Vendor 352: write 1, the driver paints a newly written picture over the page E-reader mode kept. */
    private const val PAGE_NODE = "/sys/einkinfo/sleep_image_page"

    /** The sleep app's package. */
    private const val KEY_APP = "sleep_app"
    /** The Dynamic choice is Android's AOD rather than the sleep app's pictures. */
    private const val KEY_ANDROID = "sleep_kind_android"
    /** Up to app 424, in credential storage: the always-on display in place of the sleep app. */
    private const val KEY_AOD_OLD = "sleep_aod"
    /** Up to build 473: "image", "aod" or "app:" and a package. */
    private const val KEY_MODE_OLD = "sleep_mode"
    private const val KEY_PAINT_QUALITY = "sleep_paint_quality"
    /** Device storage, read before the first unlock; the keys above moved here from PREFS. */
    private const val DE_PREFS = "kompakt_sleep_state"
    private const val KEY_MIGRATED = "migrated"

    /** Marks an app as a sleep app; the user picks one in Display, Sleep screen. */
    const val PERMISSION = "com.kompakt.permission.SET_SLEEP_SCREEN"
    /** A sleep app's settings screen, opened from Display, Sleep screen; it need not be in the launcher. */
    const val ACTION_SETTINGS = "com.kompakt.sleepscreen.action.SETTINGS"
    /** Sent to the sleep app on every unlock. */
    const val ACTION_UNLOCKED = "com.kompakt.sleepscreen.action.UNLOCKED"
    /** Sent to the sleep app when Static or Dynamic changes, or dark mode: it reads getState, then draws or stops. */
    const val ACTION_REDRAW = "com.kompakt.sleepscreen.action.REDRAW"
    /** Sent to an app when it becomes the sleep app. */
    const val ACTION_SELECTED = "com.kompakt.sleepscreen.action.SELECTED"
    /** Kompakt Sleep, in the image: the sleep app until another is picked. */
    const val OFFICIAL = "com.kompakt.sleep"
    /** getState's source while Android's AOD is the Dynamic choice. */
    const val SOURCE_ANDROID = "android"

    /** Settings.Secure keys SystemUI reads for the always-on display. */
    const val KEY_AOD_REFRESH = "kompakt_aod_refresh"
    const val KEY_AOD_WALLPAPER = "kompakt_aod_wallpaper"
    /** Settings.Secure, packages joined by commas: SystemUI keeps their page as the sleep screen (frameworks_base 0169). */
    const val KEY_READER_APPS = "kompakt_reader_apps"
    /** Settings.Secure: 1 while the next lock shows a book's cover; SystemUI then draws no AOD (frameworks_base 0169). */
    const val KEY_COVER_LOCK = "kompakt_reader_cover_lock"
    /** Settings.Secure: 1 while a lock keeps a page that the volume keys turn; PhoneWindowManager reads it (frameworks_base 0172). */
    const val KEY_READER_KEYS = "kompakt_reader_keys"
    /** Reading apps whose lock shows the book's cover instead of the page: KOReader, set by Kompakt Sleep. */
    private const val KEY_COVER_APPS = "reader_cover_apps"
    /** That cover, as the panel's frame. */
    private const val COVER_FRAME = "sleep_image_cover.frame"

    /** Android's own switch, the Quick Settings AOD tile: Dynamic on or off. */
    const val DOZE_ALWAYS_ON = "doze_always_on"

    /** Dynamic is Android's AOD now: the node is SystemUI's. */
    @Volatile
    private var aod = false

    /** SystemUI has drawn on the node since the always-on display came on: a lock has passed. */
    @Volatile
    private var aodOnNode = false

    /** Device storage: the choices are needed at LOCKED_BOOT_COMPLETED, before the first unlock. */
    private fun prefs(c: Context): SharedPreferences {
        val de = c.createDeviceProtectedStorageContext().getSharedPreferences(DE_PREFS, Context.MODE_PRIVATE)
        if (!de.getBoolean(KEY_MIGRATED, false)) migrate(c, de)
        return de
    }

    /** Once, when credential storage is open: the choices kept there up to app 424. */
    private fun migrate(c: Context, de: SharedPreferences) {
        if (c.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
        val old = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = de.edit()
        val mode = old.getString(KEY_MODE_OLD, null)
        (old.getString(KEY_APP, null) ?: mode?.takeIf { it.startsWith("app:") }?.removePrefix("app:"))
            ?.let { e.putString(KEY_APP, it) }
        when {
            old.contains(KEY_AOD_OLD) -> e.putBoolean(KEY_ANDROID, old.getBoolean(KEY_AOD_OLD, false))
            mode == "aod" -> e.putBoolean(KEY_ANDROID, true)
            mode != null -> e.putBoolean(KEY_ANDROID, false)
        }
        if (old.contains(KEY_PAINT_QUALITY)) e.putBoolean(KEY_PAINT_QUALITY, old.getBoolean(KEY_PAINT_QUALITY, false))
        old.getString(KEY_COVER_APPS, null)?.let { e.putString(KEY_COVER_APPS, it) }
        e.putBoolean(KEY_MIGRATED, true).apply()
        Log.i(Sysfs.TAG, "sleep: choices moved to device storage")
    }

    /** Needs our vendor image: the stock meink_loader has no such node. */
    fun available(): Boolean = Sysfs.writable(NODE)

    /** Our e-ink driver paints on the sleeping panel; meink cannot. */
    fun aodAvailable(): Boolean = Sysfs.writable(DEFER_NODE)

    // ----------------------------------------------------------- the sleep app

    /** Installed apps that ask to set the sleep screen. */
    fun candidates(c: Context): List<String> = try {
        c.packageManager.getPackagesHoldingPermissions(arrayOf(PERMISSION), 0).map { it.packageName }
    } catch (t: Throwable) {
        emptyList()
    }

    /** The package picked, installed or not. */
    fun storedApp(c: Context): String? = prefs(c).getString(KEY_APP, null)
        ?: prefs(c).getString(KEY_MODE_OLD, null)?.takeIf { it.startsWith("app:") }?.removePrefix("app:")

    /** The sleep app: the one picked, else Kompakt Sleep, else any; null if the phone has none. */
    fun app(c: Context): String? {
        val all = candidates(c)
        val picked = storedApp(c)
        return when {
            picked != null && picked in all -> picked
            OFFICIAL in all -> OFFICIAL
            else -> all.firstOrNull()
        }
    }

    /** A sleep app's own settings screen: its SETTINGS action, else its launcher entry. */
    fun settingsIntent(c: Context, pkg: String): Intent? {
        val settings = Intent(ACTION_SETTINGS).setPackage(pkg)
        if (c.packageManager.resolveActivity(settings, 0) != null) return settings
        return c.packageManager.getLaunchIntentForPackage(pkg)
    }

    /** Where the sleep screen is set: Kompakt Sleep, else the one sleep app; null when several are to be picked from. */
    fun settingsIntent(c: Context): Intent? {
        val apps = candidates(c)
        val pkg = when {
            OFFICIAL in apps -> OFFICIAL
            apps.size <= 1 -> app(c)
            else -> null
        } ?: return null
        return settingsIntent(c, pkg)
    }

    /**
     * Blocking: another sleep app draws Dynamic, or none (removed: Kompakt Sleep again). Its
     * picture replaces the last one's when it sends one. Android's AOD stays the choice if it was.
     */
    fun setApp(c: Context, pkg: String?) {
        val changed = pkg != app(c)
        if (changed) forgetAppFrame(c)
        prefs(c).edit().putString(KEY_APP, pkg).apply()
        refreshNow(c, "sleep app ${pkg ?: "removed"}", force = true)
        // The new sleep app sends its picture now, not at its next unlock.
        if (changed && pkg != null) c.sendBroadcast(Intent(ACTION_SELECTED).setPackage(pkg))
    }

    // ------------------------------------------------------ Static and Dynamic

    /** The Dynamic choice is Android's AOD; before any choice, as Android ships. */
    fun androidKind(c: Context): Boolean = aodAvailable() && prefs(c).getBoolean(KEY_ANDROID, true)

    /** getState's source: [SOURCE_ANDROID], or the package that draws Dynamic. */
    fun source(c: Context): String? = if (androidKind(c)) SOURCE_ANDROID else app(c)

    /** Kompakt Sleep, choosing what Dynamic is: [SOURCE_ANDROID] or a sleep app. Blocking. */
    fun setSource(c: Context, src: String) {
        if (src == SOURCE_ANDROID) {
            prefs(c).edit().putBoolean(KEY_ANDROID, true).apply()
            refreshNow(c, "dynamic is Android AOD", force = true)
            return
        }
        prefs(c).edit().putBoolean(KEY_ANDROID, false).apply()
        if (src != app(c)) setApp(c, src) else refreshNow(c, "dynamic is $src", force = true)
    }

    /** Kompakt Sleep's switch: the AOD switch itself, as the Quick Settings tile writes it. Blocking. */
    fun setDynamicSetting(c: Context, on: Boolean) {
        Settings.Secure.putInt(c.contentResolver, DOZE_ALWAYS_ON, if (on) 1 else 0)
        refreshNow(c, "switch")
    }

    /** Dynamic is on now: the AOD switch, and neither battery saver nor a mode holds it off. */
    @Volatile
    private var dynamic = false
    /** The AOD switch as set. */
    @Volatile
    var dynamicSetting = false
        private set
    /** What holds Dynamic off while the switch is on: "saver", "mode", "reader", or null. */
    @Volatile
    var dynamicOffBy: String? = null
        private set
    @Volatile
    private var computed = false

    /** Dynamic as the sleep app sees it: also off while a reading app's page is the sleep screen. */
    fun dynamicNow(c: Context): Boolean {
        if (!computed) refreshNow(c, "first read")
        return dynamic && !readerLocked
    }

    /** The sleep app may send pictures now: it is the source and Dynamic is on. */
    fun drawsNow(c: Context, pkg: String?): Boolean =
        pkg != null && !androidKind(c) && pkg == app(c) && dynamicNow(c)

    private const val TOKEN_KIND = "kompakt:kind"
    private const val TOKEN_READER = "kompakt:reader"
    /** PowerManager.ServiceType.AOD. */
    private const val SERVICE_AOD = 14

    private val stateThread by lazy { Handler(HandlerThread("KompaktSleepState").apply { start() }.looper) }
    private val stateLock = Any()
    @Volatile
    private var started = false
    /** What the sleep apps were last told: Dynamic, Android's, the source. */
    private var told: String? = null

    /** Once a process: watch the AOD switch, the modes and battery saver, then work the state out. */
    fun start(context: Context) {
        if (started || !available()) return
        synchronized(stateLock) {
            if (started) return
            started = true
        }
        val c = context.applicationContext
        val observer = object : ContentObserver(stateThread) {
            override fun onChange(selfChange: Boolean) = refreshNow(c, "settings")
        }
        c.contentResolver.registerContentObserver(Settings.Secure.getUriFor(DOZE_ALWAYS_ON), false, observer)
        // Every change to the modes rewrites the etag, a rule turning on by its schedule included.
        c.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ZEN_MODE_CONFIG_ETAG),
            false, observer)
        c.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refreshNow(c, "battery saver")
        }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), null, stateThread)
        refresh(c, "start")
    }

    /** Off the caller's thread. */
    fun refresh(c: Context, why: String, force: Boolean = false) {
        val app = c.applicationContext
        stateThread.post { refreshNow(app, why, force) }
    }

    /**
     * Blocking: works out Static or Dynamic and which Dynamic, then puts it in place: the token that
     * keeps Android's AOD out when the choice is not Android's, the driver's switches, the right
     * picture on the node (painted at once if the phone sleeps), and a word to the sleep apps.
     * [force] writes the picture even when nothing changed (a new picture, a start).
     */
    fun refreshNow(context: Context, why: String, force: Boolean = false) {
        if (!available()) return
        val c = context.applicationContext
        val wake = c.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Kompakt:sleepstate")
        wake?.acquire(10_000)
        try {
            synchronized(stateLock) { refreshLocked(c, why, force) }
        } finally {
            if (wake?.isHeld == true) wake.release()
        }
    }

    private fun refreshLocked(c: Context, why: String, force: Boolean) {
        val setting = try {
            AmbientDisplayConfiguration(c).alwaysOnEnabled(UserHandle.USER_CURRENT)
        } catch (t: Throwable) {
            Settings.Secure.getInt(c.contentResolver, DOZE_ALWAYS_ON, 0) == 1
        }
        val saver = try {
            c.getSystemService(PowerManager::class.java)?.getPowerSaveState(SERVICE_AOD)?.batterySaverEnabled == true
        } catch (t: Throwable) {
            false
        }
        val mode = modeKeepsDark(c)
        val first = !computed
        val android = androidKind(c)
        val dyn = setting && !saver && !mode
        dynamicSetting = setting
        dynamic = dyn
        dynamicOffBy = when {
            !setting -> null
            saver -> "saver"
            mode -> "mode"
            else -> null
        }
        computed = true
        // Android's AOD stays out while another sleep screen is the choice; a token lives in system_server.
        suppress(c, TOKEN_KIND, !android)
        val wasAod = aod
        aod = dyn && android
        if (aod != wasAod) aodOnNode = false
        syncPaint(c)
        syncDefer(c)
        val key = "$dyn|$android|${app(c)}"
        val changed = key != told
        if (changed || force || first) {
            val frame = frameFor(c)
            if (frame != null) {
                if (oneBit == null) oneBit = Sysfs.read("/sys/einkinfo/pixelbits") == "1"
                // With Android's AOD the node is SystemUI's: the frame is kept for a lock in a reading app.
                if (show(frame) && !aod) repaint()
            }
        }
        if (changed || first) {
            Log.i(Sysfs.TAG, "sleep: dynamic=$dyn (setting=$setting saver=$saver mode=$mode) " +
                "kind=${if (android) "android" else app(c)} ($why)")
        }
        if (changed) {
            told = key
            tellApps(c)
        }
    }

    /** The picture for now: the sleep app's with its Dynamic on, else Static, else the phone's own. */
    private fun frameFor(c: Context): ByteArray? {
        val app = dynamic && !androidKind(c)
        if (app) unsavedAppFrame?.let { return it }
        val names = if (app) arrayOf(APP_FRAME, FRAME) else arrayOf(FRAME)
        val f = names.map { File(dir(c), it) }.firstOrNull { it.length() == BYTES.toLong() }
        return f?.readBytes() ?: read(STOCK_NODE)
    }

    /** Mirrors ZenModeHelper: the manual rule when on, and every active rule, by their device effects. */
    private fun modeKeepsDark(c: Context): Boolean = try {
        val cfg = c.getSystemService(NotificationManager::class.java)?.zenModeConfig
        cfg != null && (
            (cfg.isManualActive && cfg.manualRule?.zenDeviceEffects?.shouldSuppressAmbientDisplay() == true) ||
                cfg.automaticRules.values.any {
                    it.isActive && it.zenDeviceEffects?.shouldSuppressAmbientDisplay() == true
                })
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "sleep: cannot read the modes (${t.javaClass.simpleName})")
        false
    }

    /** What each token was last set to; null before the first call in this process. */
    private val tokens = HashMap<String, Boolean>()

    /** The AOD part of Android's ambient display suppression, the same one the modes use. */
    private fun suppress(c: Context, token: String, on: Boolean) {
        synchronized(tokens) {
            if (tokens[token] == on) return
            tokens[token] = on
        }
        try {
            c.getSystemService(PowerManager::class.java)?.suppressAmbientDisplay(token,
                if (on) PowerManager.FLAG_AMBIENT_SUPPRESSION_AOD else PowerManager.FLAG_AMBIENT_SUPPRESSION_NONE)
        } catch (t: Throwable) {
            synchronized(tokens) { tokens.remove(token) }
            Log.w(Sysfs.TAG, "sleep: $token not set (${t.javaClass.simpleName}: ${t.message})")
        }
    }

    /** The sleep app, and Kompakt Sleep when it is not, read the state again: draw, or stop. */
    private fun tellApps(c: Context) {
        for (pkg in setOfNotNull(app(c), OFFICIAL.takeIf { it in candidates(c) })) {
            c.sendBroadcast(Intent(ACTION_REDRAW).setPackage(pkg))
        }
    }

    // ------------------------------------------------------------ e-ink mode

    /** Our driver can paint the sleep screen in either mode. */
    fun paintModeAvailable(): Boolean = Sysfs.writable(PAINT_NODE)

    /** Fast by default: a GL16 picture leaves greys that ghost once the phone unlocks in A2. */
    fun paintQuality(c: Context): Boolean = prefs(c).getBoolean(KEY_PAINT_QUALITY, false)

    /** Blocking: the next paint of the sleep screen uses it. */
    fun setPaintQuality(c: Context, quality: Boolean) {
        prefs(c).edit().putBoolean(KEY_PAINT_QUALITY, quality).apply()
        syncPaint(c)
    }

    private fun syncPaint(c: Context) {
        if (paintModeAvailable()) Sysfs.putBlocking(PAINT_NODE, if (paintQuality(c)) "1" else "0")
    }


    // ------------------------------------------------------------ E-reader mode

    /** Never set (fresh install, reset): every installed reading app keeps its page, KOReader included. */
    fun readerApps(c: Context): List<String> {
        val stored = Settings.Secure.getString(c.contentResolver, KEY_READER_APPS)
            ?: return Prefs.READERS.filter { c.packageManager.getLaunchIntentForPackage(it) != null }
        val list = stored.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        // The Kompakt build of KOReader has its own package since kompakt8: a list that named KOReader
        // gets it too, once, so E-reader mode carries over. Once, so it can still be unticked.
        val cr = c.contentResolver
        if (KOREADER in list && KOREADER_KOMPAKT !in list &&
            Settings.Secure.getInt(cr, KEY_KOREADER_MOVED, 0) == 0 &&
            c.packageManager.getLaunchIntentForPackage(KOREADER_KOMPAKT) != null) {
            val moved = list + KOREADER_KOMPAKT
            setReaderApps(c, moved)
            Settings.Secure.putInt(cr, KEY_KOREADER_MOVED, 1)
            Log.i(Sysfs.TAG, "reading apps: $KOREADER_KOMPAKT added beside $KOREADER")
            return moved
        }
        return list
    }

    private const val KOREADER = "org.koreader.launcher"
    private const val KOREADER_KOMPAKT = "org.koreader.launcher.kompakt"
    /** Set once the Kompakt build of KOReader was added to a list that named KOReader. */
    private const val KEY_KOREADER_MOVED = "kompakt_reader_koreader_moved"

    /** Blocking. */
    fun setReaderApps(c: Context, apps: List<String>) {
        Settings.Secure.putString(c.contentResolver, KEY_READER_APPS, apps.distinct().joinToString(","))
        syncDefer(c)
    }

    /** A reading app is in front: a lock now keeps its page. */
    fun readerInFront(c: Context): Boolean {
        val front = EinkAppWatcher.foreground ?: return false
        return front in readerApps(c)
    }

    /** The lock in a reading app: SystemUI's page is on the node until the next wake. */
    @Volatile
    private var readerLocked = false

    /**
     * The driver's switches for the next lock: the power-down paint waits for a fresh picture
     * with the always-on display; with a reading app in front the power-down leaves its page on
     * the glass (and refuses repaints until the wake), or paints the book's cover put on the node.
     * Set long before the lock, so the power key never races it. Blocking.
     */
    fun syncDefer(c: Context) {
        synchronized(deferLock) {
            if (!aodAvailable()) return
            // Asleep after a reading lock the glass stays as it is: the wake decides again.
            if (readerLocked) return
            // On the lock screen the page is gone from the glass: a lock from there gets the sleep screen.
            val reader = readerInFront(c) &&
                c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true
            val cover = if (reader && EinkAppWatcher.foreground in coverApps(c) && Sysfs.writable(KEEP_NODE))
                coverFrame(c) else null
            // A cover that cannot be written leaves the page kept, as without one.
            val armed = cover != null && coverToNode(cover)
            if (armed) {
                // The cover on the node before the switches let the power-down paint it; SystemUI's
                // AOD stays out last, so a lock in between never waits for a picture that is not coming.
                Sysfs.putBlocking(DEFER_NODE, "0")
                Sysfs.putBlocking(KEEP_NODE, "0")
                keepArmed = false
                setCoverLock(c, true)
                setReaderKeys(c, false)
                // The cover is the sleep screen: Android's AOD would tick over it.
                suppress(c, TOKEN_READER, true)
            } else {
                val keep = reader
                setCoverLock(c, false)
                Sysfs.putBlocking(DEFER_NODE, if (aod) "1" else "0")
                if (Sysfs.writable(KEEP_NODE)) Sysfs.putBlocking(KEEP_NODE, if (keep) "1" else "0")
                keepArmed = keep
                // The volume keys turn the kept page when the driver can paint it and the app turns it.
                setReaderKeys(c, keep && Sysfs.writable(PAGE_NODE) &&
                    ReaderKeys.supports(c, EinkAppWatcher.foreground))
                // The page stays on the glass: no AOD ticks over it.
                suppress(c, TOKEN_READER, keep)
                coverOffNode(c)
            }
        }
    }

    private val deferLock = Any()

    /** What the keep switch was last set to: whether this lock keeps the page. */
    @Volatile
    private var keepArmed = false

    /** OfflineWatcherService, screen off: note a lock in a reading app, kept page or cover. */
    fun screenOff(c: Context) {
        if (aod) aodOnNode = true
        val was = readerLocked
        readerLocked = keepArmed || nodeCover != null
        pageReader = if (keepArmed && readerKeysSet == true) EinkAppWatcher.foreground else null
        // The sleep app stops drawing while a reading app's page is the sleep screen.
        if (readerLocked != was) tellReader(c)
    }

    private fun tellReader(c: Context) {
        if (!androidKind(c) && dynamic) {
            val app = c.applicationContext
            stateThread.post { tellApps(app) }
        }
    }

    // ------------------------------------------- E-reader mode, the volume keys

    /** Locked with its page kept: the reading app whose page the volume keys turn (ReaderKeys). */
    @Volatile
    var pageReader: String? = null
        private set

    /** What KEY_READER_KEYS was last set to; null before the first write after a start. */
    private var readerKeysSet: Boolean? = null

    private fun setReaderKeys(c: Context, on: Boolean) {
        if (readerKeysSet == on) return
        Settings.Secure.putInt(c.contentResolver, KEY_READER_KEYS, if (on) 1 else 0)
        readerKeysSet = on
    }

    /**
     * SleepScreenProvider: the reading app's next page, turned while locked, over the kept one.
     * [rotation] is the display's while the app was on screen. Blocking.
     */
    fun showReaderPage(file: File, rotation: Int): Boolean {
        if (!readerLocked || pageReader == null) return false
        val src = decode(file, "the reading app's page") ?: return false
        val frame = pageFrame(src, rotation)
        src.recycle()
        synchronized(lock) {
            if (!write(frame)) return false
            // The node holds the page now: the wake puts the sleep screen's picture back (screenOn).
            onNode = null
        }
        return try {
            FileOutputStream(PAGE_NODE).use { it.write('1'.code) }
            true
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "sleep: the driver did not paint the page (${t.message})")
            false
        }
    }

    /**
     * The page as the panel's frame, upright as on screen: the display's rotation undone
     * (ROTATION_90 drew it a quarter turn clockwise of the panel). Its own greys, unquantised:
     * the driver turns them into the panel's 16 as it does for every frame.
     */
    private fun pageFrame(src: Bitmap, rotation: Int): ByteArray {
        val upright = if (rotation == 0) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height,
            Matrix().apply { postRotate(90f * rotation) }, false)
        val px = IntArray(W * H)
        if (upright.width == W && upright.height == H) {
            upright.getPixels(px, 0, W, 0, 0, W, H)
        } else {
            // Not the panel's size (a window short of the full screen): whole, centred on white.
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val scale = minOf(1f, W.toFloat() / upright.width, H.toFloat() / upright.height)
            val w = upright.width * scale
            val h = upright.height * scale
            canvas.drawBitmap(upright, null, RectF((W - w) / 2f, (H - h) / 2f, (W + w) / 2f, (H + h) / 2f),
                Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.getPixels(px, 0, W, 0, 0, W, H)
            bmp.recycle()
        }
        if (upright !== src) upright.recycle()
        val frame = ByteArray(BYTES)
        for (i in 0 until W * H) {
            val p = px[i]
            val g = (0.299f * ((p shr 16) and 0xff) + 0.587f * ((p shr 8) and 0xff) +
                0.114f * (p and 0xff)).roundToInt().coerceIn(0, 255).toByte()
            // Rotated 180 degrees, as every frame: the first pixel of the picture is the last in the frame.
            val o = (W * H - 1 - i) * 4
            frame[o] = g
            frame[o + 1] = g
            frame[o + 2] = g
            frame[o + 3] = 0xff.toByte()
        }
        return frame
    }

    // ------------------------------------------------- E-reader mode, the cover

    fun coverApps(c: Context): List<String> =
        prefs(c).getString(KEY_COVER_APPS, null).orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** SleepScreenProvider, for Kompakt Sleep: none turns the cover off and forgets it. Blocking. */
    fun setCoverApps(c: Context, apps: List<String>) {
        prefs(c).edit().putString(KEY_COVER_APPS, apps.distinct().joinToString(",")).apply()
        if (apps.isEmpty()) forgetCover(c)
        syncDefer(c)
    }

    /** SleepScreenProvider: the book's cover from Kompakt Sleep, for the next lock in KOReader. Blocking. */
    fun setReaderCover(c: Context, file: File): Boolean {
        val src = decode(file, "the cover") ?: return false
        val frame = render(src)
        src.recycle()
        save(File(dir(c), COVER_FRAME)) { it.write(frame) }
        cover = frame
        coverLoaded = true
        syncDefer(c)
        return true
    }

    /** SleepScreenProvider: no cover now (none in KOReader); such a lock keeps the page. Blocking. */
    fun clearReaderCover(c: Context) {
        forgetCover(c)
        syncDefer(c)
    }

    private fun forgetCover(c: Context) {
        File(dir(c), COVER_FRAME).delete()
        cover = null
        coverLoaded = true
    }

    /** The cover's frame, read from storage once. */
    @Volatile
    private var cover: ByteArray? = null
    @Volatile
    private var coverLoaded = false

    private fun coverFrame(c: Context): ByteArray? {
        if (!coverLoaded) {
            cover = File(dir(c), COVER_FRAME).takeIf { it.length() == BYTES.toLong() }?.readBytes()
            coverLoaded = true
        }
        return cover
    }

    /** The cover the node holds now; null while it holds the sleep screen's own picture. */
    @Volatile
    private var nodeCover: ByteArray? = null

    /** The cover on the node, once. False if the write failed. */
    private fun coverToNode(frame: ByteArray): Boolean = synchronized(lock) {
        // Asleep after a reading lock the glass must not change: the wake decides again.
        if (readerLocked) return false
        if (nodeCover === frame) return true
        if (!write(frame)) return false
        nodeCover = frame
        onNode = false
        Log.i(Sysfs.TAG, "sleep: a lock in the reading app shows the book's cover")
        true
    }

    /** The sleep screen's own picture back on the node; with the always-on display SystemUI writes its own. */
    private fun coverOffNode(c: Context) {
        val b = synchronized(lock) {
            if (readerLocked || nodeCover == null) return
            nodeCover = null
            base
        }
        // Not from here: syncDefer holds its lock, and the state takes it after its own.
        if (b != null) show(b) else refresh(c, "cover off", force = true)
    }

    /** What KEY_COVER_LOCK was last set to; null before the first write after a start. */
    private var coverLockSet: Boolean? = null

    private fun setCoverLock(c: Context, on: Boolean) {
        if (coverLockSet == on) return
        Settings.Secure.putInt(c.contentResolver, KEY_COVER_LOCK, if (on) 1 else 0)
        coverLockSet = on
    }

    /** OfflineWatcherService, screen on: after a reading lock, the sleep screen's own picture goes back. Blocking. */
    fun screenOn(c: Context) {
        pageReader = null
        if (!readerLocked) return
        readerLocked = false
        tellReader(c)
        val b = base ?: run { refresh(c, "reading lock over", force = true); return }
        synchronized(lock) { show(b) }
    }

    // ------------------------------------------------------------ the picture

    /** Device storage, readable before the first unlock, so the picture is back at LOCKED_BOOT_COMPLETED. */
    private fun dir(c: Context): File {
        val de = c.createDeviceProtectedStorageContext().filesDir
        // Older versions kept it in credential storage: move it across once that is unlocked.
        if (c.getSystemService(UserManager::class.java)?.isUserUnlocked == true) {
            for (name in arrayOf(FRAME, SOURCE)) {
                val old = File(c.filesDir, name)
                if (!old.exists()) continue
                if (!File(de, name).exists()) save(File(de, name)) { it.write(old.readBytes()) }
                if (File(de, name).exists()) old.delete()
            }
        }
        return de
    }

    /** The 16-grey picture in use: the sleep app's frame or the built-in one. */
    @Volatile
    private var base: ByteArray? = null

    /** Whether the panel runs at 1 bit (the Fast modes); null until a mode or boot says. */
    @Volatile
    private var oneBit: Boolean? = null

    /** Which copy the node holds: true the two-ink one. */
    private var onNode: Boolean? = null

    private val lock = Any()

    /** BootReceiver: meink has just loaded Mudita's picture again; the switches are at their defaults. */
    fun restore(c: Context) {
        if (!available()) return
        start(c)
        refreshNow(c, "restore", force = true)
    }

    /**
     * Eink.setMode, on the IO thread: at 1 bit a grey picture is cut to black and white whenever
     * meink paints it undithered, so the Fast modes get a copy already in two inks.
     */
    fun follow(oneBitMode: Boolean) {
        oneBit = oneBitMode
        val b = base ?: return
        synchronized(lock) {
            if (onNode != twoInkWanted()) show(b)
        }
    }

    /** The two-ink copy only without our driver's paint mode, which paints the 16 greys in either. */
    private fun twoInkWanted(): Boolean = oneBit == true && !paintModeAvailable()

    /** Write the picture, or its two-ink copy in a Fast mode on a driver without the paint mode. */
    private fun show(frame: ByteArray): Boolean = synchronized(lock) {
        base = frame
        // The node is SystemUI's with Android's AOD, the cover's while a cover lock is armed,
        // and the reading app's page while locked in it.
        if (aod || nodeCover != null || readerLocked) return true
        val two = twoInkWanted()
        if (!write(if (two) twoInk(frame) else frame)) return false
        onNode = two
        true
    }

    /** The sleep app's last picture as sent; the same again is not painted again. */
    @Volatile
    private var lastAppBytes: ByteArray? = null

    /** The newest app frame, not yet on disk: saved once the app pauses, so a burst writes once. */
    @Volatile
    private var unsavedAppFrame: ByteArray? = null
    private val saveLock = Any()
    private const val SAVE_DELAY_MS = 5_000L
    private val saveAppFrame = Runnable { appContext?.let { flushAppFrame(it) } }
    @Volatile
    private var appContext: Context? = null

    private fun flushAppFrame(c: Context) = synchronized(saveLock) {
        val frame = unsavedAppFrame ?: return
        unsavedAppFrame = null
        save(File(dir(c), APP_FRAME)) { it.write(frame) }
    }

    /** The app's picture is gone (cleared, or another sleep app): nothing saved later brings it back. */
    private fun forgetAppFrame(c: Context) = synchronized(saveLock) {
        stateThread.removeCallbacks(saveAppFrame)
        unsavedAppFrame = null
        lastAppBytes = null
        File(dir(c), APP_FRAME).delete()
    }

    /**
     * SleepScreenProvider: the sleep app's picture, painted at once if the phone sleeps on Dynamic.
     * The same picture as the last is skipped. Blocking.
     */
    fun setFromApp(c: Context, bytes: ByteArray): Boolean {
        if (bytes.contentEquals(lastAppBytes)) {
            Log.i(Sysfs.TAG, "sleep: same picture as the last, not painted again")
            return true
        }
        val src = decode(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)), "the app's picture")
            ?: return false
        val frame = render(src)
        src.recycle()
        lastAppBytes = bytes
        synchronized(saveLock) {
            appContext = c.applicationContext
            unsavedAppFrame = frame
            stateThread.removeCallbacks(saveAppFrame)
            stateThread.postDelayed(saveAppFrame, SAVE_DELAY_MS)
        }
        synchronized(stateLock) {
            // Static now (it changed while the picture was on its way): kept for Dynamic's return.
            if (!dynamic || androidKind(c)) {
                Log.i(Sysfs.TAG, "sleep: picture kept for later, the sleep screen is Static")
                return true
            }
            // Locked in a reading app: its page stays; this picture waits for the next lock.
            if (readerLocked) {
                base = frame
                Log.i(Sysfs.TAG, "sleep: picture kept for later, a reading app's page is on the screen")
                return true
            }
            if (!show(frame)) return false
        }
        repaint()
        return true
    }

    /** SleepScreenProvider, for Kompakt Sleep: the Static picture. Blocking. */
    fun setStatic(c: Context, file: File): Boolean {
        val src = decode(file, "the static picture") ?: return false
        val frame = render(src)
        src.recycle()
        save(File(dir(c), FRAME)) { it.write(frame) }
        File(dir(c), SOURCE).delete()
        refreshNow(c, "static picture", force = true)
        return true
    }

    /** SleepScreenProvider, for Kompakt Sleep: Static back to the phone's own picture. Blocking. */
    fun clearStatic(c: Context) {
        for (name in arrayOf(FRAME, SOURCE)) File(dir(c), name).delete()
        refreshNow(c, "static picture cleared", force = true)
    }

    /** The Static picture, upright: the user's, else the phone's own. */
    fun staticPicture(c: Context): Bitmap? =
        (File(dir(c), FRAME).takeIf { it.length() == BYTES.toLong() }?.readBytes() ?: read(STOCK_NODE))
            ?.let { upright(it) }

    /** The sleep app's own last picture, upright; what a sleep app other than Kompakt Sleep may read back. */
    fun appPicture(c: Context): Bitmap? =
        (synchronized(saveLock) { unsavedAppFrame }
            ?: File(dir(c), APP_FRAME).takeIf { it.length() == BYTES.toLong() }?.readBytes())?.let { upright(it) }

    private fun decode(file: File, what: String): Bitmap? = decode(ImageDecoder.createSource(file), what)

    /** Larger than this is refused before decoding: a small file can claim a huge picture. */
    private const val MAX_PIXELS = 100_000_000L

    private fun decode(source: ImageDecoder.Source, what: String): Bitmap? = try {
        ImageDecoder.decodeBitmap(source) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            if (w.toLong() * h > MAX_PIXELS) throw IllegalArgumentException("${w}x$h")
            // Twice the panel is plenty: the larger ratio, so neither side decodes huge.
            val sample = maxOf(w / (W * 2), h / (H * 2))
            if (sample > 1) d.setTargetSampleSize(sample)
        }
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "sleep: cannot read $what (${t.javaClass.simpleName})")
        null
    }

    /** SleepScreenProvider: the sleep app has nothing to show; Static shows in its place. Blocking. */
    fun clearFromApp(c: Context) {
        forgetAppFrame(c)
        refreshNow(c, "app picture cleared", force = true)
    }

    /** Asleep, the driver paints the new picture now; awake it refuses, and the power-down paints it. */
    private fun repaint() {
        try {
            FileOutputStream(REPAINT_NODE).use { it.write('1'.code) }
        } catch (t: Throwable) {
        }
    }

    /** SleepScreenProvider: what the sleep screen holds now, upright, in its greys. */
    fun current(): Bitmap? {
        // With the always-on display the node is SystemUI's, not the frame kept here;
        // until a lock it still holds the picture from before.
        if (aod && !aodOnNode) return null
        val frame = (if (aod) null else base) ?: read(NODE) ?: return null
        return upright(frame)
    }

    private fun upright(frame: ByteArray): Bitmap {
        val px = IntArray(W * H) { i ->
            // Rotated 180 degrees: the first pixel of the picture is the last in the frame.
            val g = frame[(W * H - 1 - i) * 4].toInt() and 0xff
            Color.rgb(g, g, g)
        }
        return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888)
    }

    /** The app's picture as the panel's frame: as it is at 480 x 800, else whole on white; 16 greys. */
    private fun render(src: Bitmap): ByteArray {
        val canvasBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        canvas.drawColor(Color.WHITE)
        val scale = minOf(W.toFloat() / src.width, H.toFloat() / src.height)
        val w = src.width * scale
        val h = src.height * scale
        val left = (W - w) / 2f
        val top = (H - h) / 2f
        canvas.drawBitmap(src, null, RectF(left, top, left + w, top + h),
            Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(W * H)
        canvasBmp.getPixels(px, 0, W, 0, 0, W, H)
        canvasBmp.recycle()

        // Floyd-Steinberg: smooth 8 bit grey posterises into bands at 16 levels.
        val grey = FloatArray(W * H) { i ->
            val p = px[i]
            0.299f * ((p shr 16) and 0xff) + 0.587f * ((p shr 8) and 0xff) + 0.114f * (p and 0xff)
        }
        val frame = ByteArray(BYTES)
        for (y in 0 until H) {
            for (x in 0 until W) {
                val i = y * W + x
                val old = grey[i].coerceIn(0f, 255f)
                val level = (old * 15f / 255f).roundToInt() * 17
                val err = old - level
                if (x + 1 < W) grey[i + 1] += err * 7f / 16f
                if (y + 1 < H) {
                    if (x > 0) grey[i + W - 1] += err * 3f / 16f
                    grey[i + W] += err * 5f / 16f
                    if (x + 1 < W) grey[i + W + 1] += err / 16f
                }
                val o = (W * H - 1 - i) * 4
                val b = level.toByte()
                frame[o] = b
                frame[o + 1] = b
                frame[o + 2] = b
                frame[o + 3] = 0xff.toByte()
            }
        }
        return frame
    }

    /** Floyd-Steinberg from the 16 greys down to black and white; a 1-bit paint then has nothing to cut. */
    private fun twoInk(frame: ByteArray): ByteArray {
        val grey = FloatArray(W * H) { i -> (frame[i * 4].toInt() and 0xff).toFloat() }
        val out = ByteArray(BYTES)
        for (y in 0 until H) {
            for (x in 0 until W) {
                val i = y * W + x
                val old = grey[i]
                val level = if (old >= 128f) 255 else 0
                val err = old - level
                if (x + 1 < W) grey[i + 1] += err * 7f / 16f
                if (y + 1 < H) {
                    if (x > 0) grey[i + W - 1] += err * 3f / 16f
                    grey[i + W] += err * 5f / 16f
                    if (x + 1 < W) grey[i + W + 1] += err / 16f
                }
                val b = level.toByte()
                out[i * 4] = b
                out[i * 4 + 1] = b
                out[i * 4 + 2] = b
                out[i * 4 + 3] = 0xff.toByte()
            }
        }
        return out
    }

    // ------------------------------------------------------------- the node

    /** One open from offset 0; the kernel swaps the picture after the last page. */
    private fun write(frame: ByteArray): Boolean = try {
        FileOutputStream(NODE).use { it.write(frame) }
        true
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "sleep: write failed (${t.javaClass.simpleName}: ${t.message})")
        false
    }

    private fun read(path: String): ByteArray? = try {
        val buf = ByteArray(BYTES)
        var n = 0
        FileInputStream(path).use { s ->
            while (n < BYTES) {
                val r = s.read(buf, n, BYTES - n)
                if (r <= 0) break
                n += r
            }
        }
        if (n == BYTES) buf else null
    } catch (t: Throwable) {
        null
    }

    /** Through a temporary file, so a crash never leaves half a frame to restore at boot. */
    private fun save(f: File, body: (FileOutputStream) -> Unit) {
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use(body)
        tmp.renameTo(f)
    }
}

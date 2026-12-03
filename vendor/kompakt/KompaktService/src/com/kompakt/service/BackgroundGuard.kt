package com.kompakt.service

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.ApplicationExitInfo
import android.app.IProcessObserver
import android.app.WallpaperManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.companion.CompanionDeviceManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log

/**
 * SpeedGuard: what MediaTek's DuraSpeed does on MuditaOS, with Android's own calls.
 *
 * Sleep clean: five minutes after the screen goes off, apps with an icon still open in the
 * background are closed (system ones too, but never core Android), the way Android closes them when memory runs out. Nothing of theirs is
 * taken away: alarms, jobs, pushes, notifications and their place in Recents all stay.
 *
 * Keep closed: an app the user installed, closed that way, or killed by lmkd for memory, also gets Android's Restricted
 * mode (the switch in App info, Battery) until it is opened. That is DuraSpeed's "suppress" without
 * the force stop, which would take the app's alarms and notifications with it.
 */
object BackgroundGuard {

    const val TAG = "KompaktBg"

    /** `am broadcast -a com.kompakt.service.BG_CLEAN [--ez dry true]`, from a holder of DUMP. */
    const val ACTION_CLEAN = "com.kompakt.service.BG_CLEAN"

    private const val DE_PREFS = "kompakt_background"
    private const val KEY_CLEAN = "sleep_clean"
    private const val KEY_KEEP = "keep_closed"
    private const val KEY_NEVER = "never_close"
    private const val KEY_HELD = "held"
    private const val KEY_LAST = "last_clean"
    private const val KEY_CLOSED = "closed"

    /** How long a closed app stays on the Closed tab when it is not opened again. */
    private const val CLOSED_SHOWN_MS = 24 * 3600_000L

    /** DuraSpeed's CleanDelayTime. */
    private const val CLEAN_DELAY_MS = 5 * 60_000L

    /** How many of the apps used last stay open. */
    private const val RECENT_KEPT = 2

    /** Why an app is never closed; the page names these, the log uses [log]. */
    enum class Why(val log: String) {
        SYSTEM("system"), KOMPAKT("kompakt"), KEYBOARD("keyboard"), HOME("home"), DIALER("dialer"), SMS("sms"),
        CONTACTS("contacts"), CLOCK("alarm clock"), ASSISTANT("assistant"), WALLPAPER("wallpaper"), AUTOFILL("autofill"),
        LISTENER("notification access"), ACCESSIBILITY("accessibility"), ADMIN("device admin"),
        WATCH("watch app"), SLEEP("sleep screen"), WIDGET("widget"), BATTERY("unrestricted battery"),
    }

    /** An app held closed by us, and what to put back. */
    class Held(val pkg: String, val uid: Int, val time: Long, val why: String, val legacyPrev: Int)

    /** An app we closed; [again] when it has started by itself since, [held] when Keep closed holds it. */
    class Closed(val pkg: String, val time: Long, val why: String, val held: Boolean, val again: Boolean)

    /** Memory now, in MB, for the page; swap is zram. [apps] counts apps with an icon that have a process. */
    class Memory(val total: Int, val available: Int, val swapTotal: Int, val swapUsed: Int, val apps: Int)

    /** The last sleep clean, for the page. */
    class Last(val time: Long, val closed: Int, val freedMb: Int)

    const val WHY_SLEEP = "sleep"
    const val WHY_MEMORY = "memory"

    private val OWN = listOf("com.kompakt.service", "com.kompakt.sleep", "app.inkos", "com.gezimos.katapult")

    /**
     * Core Android that happens to run as an app: pushes, accounts and Play go through gms/gsf.
     * Settings opens from the quick settings; closed, it cold-starts in ~1.5 s instead of ~0.4 s.
     */
    private val CORE = setOf("com.google.android.gms", "com.google.android.gsf", "com.android.settings")

    private val ROLES = listOf(
        RoleManager.ROLE_HOME to Why.HOME,
        RoleManager.ROLE_DIALER to Why.DIALER,
        RoleManager.ROLE_SMS to Why.SMS,
        RoleManager.ROLE_ASSISTANT to Why.ASSISTANT,
    )

    private lateinit var context: Context
    private var handler: Handler? = null
    private var observing = false
    private val record = LinkedHashMap<String, Held>()
    /** Package to "time|why" for every app we closed, until it runs again. */
    private val closedLog = LinkedHashMap<String, String>()

    // ------------------------------------------------------------------ start

    @Synchronized
    fun start(c: Context) {
        if (handler != null) return
        context = c.applicationContext
        val h = Handler(HandlerThread("kompakt-bg").apply { start() }.looper)
        handler = h
        guarded("start") {
            load()
            context.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    val dry = intent.getBooleanExtra("dry", false)
                    guarded("requested clean") {
                        reconcile()
                        clean(dry, "requested")
                    }
                }
            }, IntentFilter(ACTION_CLEAN), android.Manifest.permission.DUMP, h, Context.RECEIVER_EXPORTED)
        }
        h.post {
            guarded("start") {
                observe(keepEnabled(context))
                reconcile()
                Log.i(TAG, "started: sleep clean ${cleanEnabled(context)}, keep closed ${keepEnabled(context)}, " +
                    "held ${heldNames()}")
            }
        }
    }

    /** Nothing here may take the Kompakt app down: a failed call is logged and that is all. */
    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.e(TAG, "$what failed", t)
        }
    }

    private fun post(what: String, block: () -> Unit) {
        handler?.post { guarded(what, block) }
    }

    // ------------------------------------------------------------ the switches

    private fun prefs(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences(DE_PREFS, Context.MODE_PRIVATE)

    fun cleanEnabled(c: Context) = prefs(c).getBoolean(KEY_CLEAN, true)

    fun setCleanEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(KEY_CLEAN, on).apply()
        Log.i(TAG, "sleep clean switched ${if (on) "on" else "off"}")
        if (!on) screenOn()
    }

    fun keepEnabled(c: Context) = prefs(c).getBoolean(KEY_KEEP, false)

    /** Off releases every app we hold; [done] runs on the guard's thread when that is finished. */
    fun setKeepEnabled(c: Context, on: Boolean, done: () -> Unit = {}) {
        prefs(c).edit().putBoolean(KEY_KEEP, on).apply()
        Log.i(TAG, "keep closed switched ${if (on) "on" else "off"}")
        post("keep closed switch") {
            if (!on) heldList().forEach { release(it.pkg, "switched off") }
            observe(on)
            done()
        }
    }

    fun neverClose(c: Context): Set<String> = HashSet(prefs(c).getStringSet(KEY_NEVER, emptySet()) ?: emptySet())

    fun setNeverClose(c: Context, pkg: String, on: Boolean) {
        val now = neverClose(c).toMutableSet()
        if (on) now.add(pkg) else now.remove(pkg)
        prefs(c).edit().putStringSet(KEY_NEVER, now).apply()
        if (on) post("never close") { release(pkg, "never close") }
    }

    fun lastClean(c: Context): Last? {
        val parts = prefs(c).getString(KEY_LAST, null)?.split('|') ?: return null
        return try {
            Last(parts[0].toLong(), parts[1].toInt(), parts[2].toInt())
        } catch (e: Exception) {
            null
        }
    }

    /** The apps we hold closed now. */
    fun held(c: Context): List<Held> = heldList()

    /**
     * For the Closed tab: the apps we closed, newest first, until the user opens them ([opened]) or a
     * day has passed. One with a process again started by itself (Play Store does within a minute).
     */
    fun closedNow(c: Context): List<Closed> {
        val running = HashSet<String>()
        c.getSystemService(ActivityManager::class.java)?.runningAppProcesses?.forEach { p ->
            p.pkgList?.let { running.addAll(it) }
        }
        val now = System.currentTimeMillis()
        val out = ArrayList<Closed>()
        synchronized(closedLog) {
            val entries = closedLog.entries.iterator()
            while (entries.hasNext()) {
                val (pkg, value) = entries.next()
                val time = value.substringBefore('|').toLongOrNull() ?: 0L
                val held = isHeld(pkg)
                if (!held && now - time > CLOSED_SHOWN_MS) {
                    entries.remove()
                    continue
                }
                out.add(Closed(pkg, time, value.substringAfter('|'), held, pkg in running))
            }
        }
        saveClosed()
        return out.sortedByDescending { it.time }
    }

    private fun noteClosed(pkg: String, why: String) {
        synchronized(closedLog) {
            closedLog.remove(pkg)
            closedLog[pkg] = "${System.currentTimeMillis()}|$why"
        }
        saveClosed()
    }

    /** From the page: let one app run in the background again. */
    fun release(c: Context, pkg: String, done: () -> Unit) {
        post("release") {
            release(pkg, "page")
            done()
        }
    }

    // ------------------------------------------------------------- the events

    /** The screen went off: the clean is due in five minutes, unless it comes back on first. */
    fun screenOff() = post("screen off") {
        val am = context.getSystemService(AlarmManager::class.java) ?: return@post
        am.cancel(alarm)
        if (!cleanEnabled(context)) return@post
        // One wake-up, exact, so the clean runs five minutes on whether or not the phone sleeps deeply.
        am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + CLEAN_DELAY_MS,
            "kompakt-bg-clean", alarm, handler)
    }

    fun screenOn() = post("screen on") {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarm)
    }

    private val alarm = AlarmManager.OnAlarmListener {
        guarded("sleep clean") {
            val power = context.getSystemService(PowerManager::class.java)
            when {
                !cleanEnabled(context) -> Unit
                power?.isInteractive == true -> Log.i(TAG, "sleep clean: the screen is on, skipped")
                else -> {
                    // Held until the summary line is written.
                    power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kompakt:bgclean")?.acquire(6_000L)
                    reconcile()
                    clean(dry = false, why = "asleep")
                }
            }
        }
    }

    /** An app came to the front (EinkAppWatcher): if we hold it, it is free again. */
    fun opened(pkg: String) {
        val logged = synchronized(closedLog) { closedLog.remove(pkg) != null }
        if (logged) saveClosed()
        if (!isHeld(pkg)) return
        post("opened") { release(pkg, "opened") }
    }

    private val observer = object : IProcessObserver.Stub() {
        override fun onProcessStarted(pid: Int, processUid: Int, packageUid: Int,
                                      packageName: String?, processName: String?) = Unit

        override fun onForegroundActivitiesChanged(pid: Int, uid: Int, foregroundActivities: Boolean) {
            if (!foregroundActivities || !anyHeld()) return
            post("foreground") {
                heldList().filter { it.uid == uid }.forEach { release(it.pkg, "opened") }
            }
        }

        override fun onForegroundServicesChanged(pid: Int, uid: Int, serviceTypes: Int) = Unit

        override fun onProcessDied(pid: Int, uid: Int) {
            if (!UserHandle.isApp(uid) || UserHandle.getUserId(uid) != 0) return
            // Android notes the death and lmkd's own message separately, in either order.
            handler?.postDelayed({ guarded("process died") { died(pid, uid, again = true) } }, 2_000L)
        }
    }

    /** The process observer costs a call per process start and death, so only while Keep closed is on. */
    private fun observe(on: Boolean) {
        if (on == observing) return
        val am = ActivityManager.getService()
        if (on) am.registerProcessObserver(observer) else am.unregisterProcessObserver(observer)
        observing = on
    }

    // ------------------------------------------------------------ sleep clean

    private fun thirdParty(info: ApplicationInfo): Boolean =
        info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or
            ApplicationInfo.FLAG_PERSISTENT) == 0 && UserHandle.isApp(info.uid)

    /**
     * An app the sleep clean may close: one with an icon, system or not (FM Radio and Settings run
     * as uid system), that is not core Android (persistent apps, [CORE]) and not ours. The kill
     * reaches only that package's background processes. Keep closed is only for [thirdParty] apps.
     * [icon] true skips the launcher lookup for apps known to have one.
     */
    fun closable(c: Context, info: ApplicationInfo, icon: Boolean = false): Boolean =
        info.flags and ApplicationInfo.FLAG_PERSISTENT == 0 &&
            info.packageName !in CORE && info.packageName !in OWN && (icon || hasIcon(c, info.packageName))

    /** An icon in the launcher. getLaunchIntentForPackage also takes an INFO-only entry (Google Restore). */
    fun hasIcon(c: Context, pkg: String): Boolean = launcherApps(c, pkg).isNotEmpty()

    /** The apps with an icon in the launcher, in one query; only [pkg] when given. */
    fun launcherApps(c: Context, pkg: String? = null): List<ApplicationInfo> =
        c.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0)
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }

    private fun appInfo(pkg: String): ApplicationInfo? = try {
        context.packageManager.getApplicationInfo(pkg, 0)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun components(flat: String?): List<String> =
        flat.orEmpty().split(':').mapNotNull { ComponentName.unflattenFromString(it)?.packageName }

    /** Apps kept for what they are, whatever they are doing. One failed lookup loses only its own line. */
    private fun shield(): Map<String, Why> {
        val c = context
        val cr = c.contentResolver
        val out = LinkedHashMap<String, Why>()
        fun put(pkg: String?, why: Why) {
            if (!pkg.isNullOrEmpty()) out.putIfAbsent(pkg, why)
        }
        OWN.forEach { put(it, Why.KOMPAKT) }
        guarded("keyboard") {
            put(Settings.Secure.getString(cr, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/'), Why.KEYBOARD)
        }
        guarded("roles") {
            val roles = c.getSystemService(RoleManager::class.java)
            ROLES.forEach { (role, why) -> roles?.getRoleHolders(role)?.forEach { put(it, why) } }
        }
        guarded("contacts") {
            put(defaultFor(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)), Why.CONTACTS)
        }
        guarded("clock") {
            put(c.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.showIntent?.creatorPackage, Why.CLOCK)
            put(defaultFor(Intent(AlarmClock.ACTION_SHOW_ALARMS)), Why.CLOCK)
            put(defaultFor(Intent(AlarmClock.ACTION_SET_ALARM)), Why.CLOCK)
        }
        guarded("wallpaper") { put(WallpaperManager.getInstance(c).wallpaperInfo?.packageName, Why.WALLPAPER) }
        guarded("autofill") {
            components(Settings.Secure.getString(cr, Settings.Secure.AUTOFILL_SERVICE)).forEach { put(it, Why.AUTOFILL) }
        }
        guarded("listeners") {
            components(Settings.Secure.getString(cr, Settings.Secure.ENABLED_NOTIFICATION_LISTENERS))
                .forEach { put(it, Why.LISTENER) }
        }
        guarded("accessibility") {
            components(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
                .forEach { put(it, Why.ACCESSIBILITY) }
        }
        guarded("admins") {
            c.getSystemService(DevicePolicyManager::class.java)?.activeAdmins?.forEach { put(it.packageName, Why.ADMIN) }
        }
        guarded("companion") {
            c.getSystemService(CompanionDeviceManager::class.java)?.allAssociations
                ?.forEach { put(it.packageName, Why.WATCH) }
        }
        guarded("sleep screen") {
            put(SleepImage.source(c)?.takeIf { it != SleepImage.SOURCE_ANDROID }, Why.SLEEP)
        }
        return out
    }

    /** The app that opens [intent] without asking; null when there is a chooser or none. */
    private fun defaultFor(intent: Intent): String? =
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeIf { it != "android" }

    /** [shield], and the two checks that are asked per app. Throws when unsure, so the caller keeps the app. */
    private fun always(pkg: String, shield: Map<String, Why>): Why? {
        shield[pkg]?.let { return it }
        if (AppWidgetManager.getInstance(context).isBoundWidgetPackage(pkg, UserHandle.myUserId())) return Why.WIDGET
        val power = context.getSystemService(PowerManager::class.java)
        if (power != null && power.isIgnoringBatteryOptimizations(pkg)) return Why.BATTERY
        return null
    }

    /**
     * For the Never close page: the apps that are kept anyway, and why. Core Android is [Why.SYSTEM].
     * [apps] come from [launcherApps], so each has an icon.
     */
    fun alwaysKept(c: Context, apps: List<ApplicationInfo>): Map<String, Why> {
        val out = HashMap<String, Why>()
        guarded("always kept") {
            val shield = shield()
            apps.forEach { info ->
                val pkg = info.packageName
                try {
                    val why = when {
                        pkg in OWN -> Why.KOMPAKT
                        !closable(c, info, icon = true) -> Why.SYSTEM
                        else -> always(pkg, shield)
                    }
                    why?.let { out[pkg] = it }
                } catch (t: Throwable) {
                    Log.w(TAG, "always($pkg) failed (${t.javaClass.simpleName})")
                }
            }
        }
        return out
    }

    /** Apps with a media session (playing or paused) or recording audio now. */
    private fun busy(): Map<String, String> {
        val out = HashMap<String, String>()
        guarded("media sessions") {
            context.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(null)
                ?.forEach { out[it.packageName] = "media" }
        }
        guarded("recording") {
            context.getSystemService(AudioManager::class.java)?.activeRecordingConfigurations
                ?.forEach { cfg -> cfg.clientPackageName?.let { out[it] = "recording" } }
        }
        return out
    }

    /** The [RECENT_KEPT] closable apps used last, not counting the ones in [front]. */
    private fun recent(am: ActivityManager, front: Set<String>): Set<String> {
        val out = LinkedHashSet<String>()
        guarded("recent tasks") {
            val tasks = am.getRecentTasks(12,
                ActivityManager.RECENT_WITH_EXCLUDED or ActivityManager.RECENT_IGNORE_UNAVAILABLE)
            for (task in tasks) {
                val names = listOfNotNull(task.topActivity?.packageName, task.realActivity?.packageName,
                    task.baseIntent?.component?.packageName).distinct()
                // A task counts once, with every app showing in it.
                val own = names.filter { name -> appInfo(name)?.let { closable(context, it) } == true }
                if (own.isEmpty() || own.all { it in front }) continue
                out.addAll(own)
                if (out.count { it !in front } >= RECENT_KEPT) break
            }
        }
        return out
    }

    fun memory(c: Context): Memory {
        val am = c.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        var swapTotal = 0L
        var swapFree = 0L
        try {
            java.io.File("/proc/meminfo").forEachLine { line ->
                val kb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: return@forEachLine
                when {
                    line.startsWith("SwapTotal:") -> swapTotal = kb
                    line.startsWith("SwapFree:") -> swapFree = kb
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "meminfo: ${e.javaClass.simpleName}")
        }
        val running = HashSet<String>()
        am?.runningAppProcesses?.forEach { p ->
            if (UserHandle.getUserId(p.uid) == 0) p.pkgList?.let { running.addAll(it) }
        }
        val icons = launcherApps(c).mapTo(HashSet()) { it.packageName }
        val apps = running.count { it in icons }
        val mb = 1024 * 1024
        return Memory((info.totalMem / mb).toInt(), (info.availMem / mb).toInt(),
            (swapTotal / 1024).toInt(), ((swapTotal - swapFree) / 1024).toInt(), apps)
    }

    private fun availableMb(am: ActivityManager): Int {
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return (info.availMem / (1024 * 1024)).toInt()
    }

    /** Close what may be closed. [dry] only says what it would do. Guard thread. */
    private fun clean(dry: Boolean, why: String) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        // Package to the most important of its processes (the lowest number).
        val running = HashMap<String, Int>()
        for (p in am.runningAppProcesses.orEmpty()) {
            if (UserHandle.getUserId(p.uid) != 0) continue
            p.pkgList?.forEach { pkg -> running.merge(pkg, p.importance) { a, b -> minOf(a, b) } }
        }
        val shield = shield()
        val never = neverClose(context)
        val busy = busy()
        // The app on screen when the phone locked does not take one of the recent places.
        val front = running.filterValues { it <= RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING }.keys
        val recent = recent(am, front)
        val close = ArrayList<ApplicationInfo>()
        val kept = ArrayList<String>()
        for ((pkg, importance) in running) {
            val info = appInfo(pkg) ?: continue
            if (!closable(context, info)) continue
            // Unsure means kept.
            val reason = try {
                when {
                    importance <= RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "in use"
                    importance == RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING -> "in front"
                    importance < RunningAppProcessInfo.IMPORTANCE_CACHED -> "busy"
                    pkg in recent -> "recent"
                    pkg in never -> "never close"
                    pkg in busy -> busy[pkg]
                    else -> always(pkg, shield)?.log
                }
            } catch (t: Throwable) {
                Log.w(TAG, "checking $pkg failed (${t.javaClass.simpleName}), kept")
                "unsure"
            }
            if (reason != null) kept.add("$pkg ($reason)") else close.add(info)
        }
        val names = close.joinToString { it.packageName }.ifEmpty { "nothing" }
        val keptLine = kept.joinToString().ifEmpty { "nothing" }
        if (dry) {
            Log.i(TAG, "dry run ($why): would close $names | kept $keptLine | available ${availableMb(am)} MB")
            return
        }
        val before = availableMb(am)
        val keep = keepEnabled(context)
        for (info in close) {
            guarded("closing ${info.packageName}") {
                if (keep && thirdParty(info)) hold(info, WHY_SLEEP)
                // Only processes Android itself counts as background: an app that came to the front in between survives.
                am.killBackgroundProcesses(info.packageName)
                noteClosed(info.packageName, WHY_SLEEP)
            }
        }
        // The kernel needs a moment to give the pages back.
        handler?.postDelayed({
            guarded("clean summary") {
                val after = availableMb(am)
                Log.i(TAG, "sleep clean ($why): closed $names | kept $keptLine | available $before -> $after MB")
                prefs(context).edit().putString(KEY_LAST,
                    "${System.currentTimeMillis()}|${close.size}|${(after - before).coerceAtLeast(0)}").apply()
            }
        }, 2_000L)
    }

    // ------------------------------------------------------------ keep closed

    /** lmkd killed a process: if it was an app's own main process, in the background, the app stays closed. */
    private fun died(pid: Int, uid: Int, again: Boolean) {
        if (!keepEnabled(context)) return
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        for (pkg in context.packageManager.getPackagesForUid(uid).orEmpty()) {
            if (isHeld(pkg)) continue
            val info = appInfo(pkg) ?: continue
            if (!thirdParty(info)) continue
            val exit = am.getHistoricalProcessExitReasons(pkg, pid, 1).firstOrNull() ?: continue
            when (exit.reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> Unit
                // lmkd's message may still be on its way.
                ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_UNKNOWN -> {
                    if (again) handler?.postDelayed({ guarded("process died") { died(pid, uid, again = false) } }, 8_000L)
                    return
                }
                else -> continue
            }
            if (exit.processName != pkg) continue
            if (exit.importance < RunningAppProcessInfo.IMPORTANCE_SERVICE) {
                Log.i(TAG, "$pkg: killed for memory while in use (importance ${exit.importance}), left free")
                continue
            }
            if (pkg in neverClose(context)) continue
            val kept = try {
                always(pkg, shield())
            } catch (t: Throwable) {
                Log.w(TAG, "checking $pkg failed (${t.javaClass.simpleName}), left free")
                continue
            }
            if (kept != null) continue
            // Opened again in the meantime: it is the user's now.
            val back = am.runningAppProcesses.orEmpty().any {
                it.pkgList?.contains(pkg) == true && it.importance <= RunningAppProcessInfo.IMPORTANCE_VISIBLE
            }
            if (back) continue
            if (hold(info, WHY_MEMORY)) {
                noteClosed(pkg, WHY_MEMORY)
                Log.i(TAG, "kept closed $pkg (memory, ${exit.rss / 1024} MB)")
            }
        }
    }

    /** Android's Restricted mode, as Settings sets it (BatteryUtils.setForceAppStandby). False when it is not ours to hold. */
    private fun hold(info: ApplicationInfo, why: String): Boolean {
        val pkg = info.packageName
        if (isHeld(pkg)) return false
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val now = ops.unsafeCheckOpRawNoThrow(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, info.uid, pkg)
        if (now != AppOpsManager.MODE_ALLOWED) {
            // Restricted in Settings by the user: theirs to undo, never ours.
            Log.i(TAG, "$pkg: restricted in Settings already, not recorded")
            return false
        }
        var legacyPrev = -1
        if (info.targetSdkVersion < Build.VERSION_CODES.O) {
            legacyPrev = ops.unsafeCheckOpRawNoThrow(AppOpsManager.OP_RUN_IN_BACKGROUND, info.uid, pkg)
            ops.setMode(AppOpsManager.OP_RUN_IN_BACKGROUND, info.uid, pkg, AppOpsManager.MODE_IGNORED)
        }
        ops.setMode(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, info.uid, pkg, AppOpsManager.MODE_IGNORED)
        if (ops.unsafeCheckOpRawNoThrow(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, info.uid, pkg) != AppOpsManager.MODE_IGNORED) {
            Log.w(TAG, "$pkg: the restriction did not take")
            return false
        }
        synchronized(record) { record[pkg] = Held(pkg, info.uid, System.currentTimeMillis(), why, legacyPrev) }
        save()
        return true
    }

    /** Put back what [hold] changed. Safe to call for an app we do not hold. Guard thread. */
    private fun release(pkg: String, why: String) {
        val h = synchronized(record) { record.remove(pkg) } ?: return
        save()
        guarded("releasing $pkg") {
            val info = appInfo(pkg)
            val ops = context.getSystemService(AppOpsManager::class.java)
            if (info != null && info.uid == h.uid && ops != null) {
                ops.setMode(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, h.uid, pkg, AppOpsManager.MODE_ALLOWED)
                if (h.legacyPrev >= 0) ops.setMode(AppOpsManager.OP_RUN_IN_BACKGROUND, h.uid, pkg, h.legacyPrev)
            }
        }
        Log.i(TAG, "released $pkg ($why)")
    }

    /** Our list against the phone: gone, changed in Settings, or already in front. Guard thread. */
    private fun reconcile() {
        val list = heldList()
        if (list.isEmpty()) return
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val visible = HashSet<String>()
        for (p in am.runningAppProcesses.orEmpty()) {
            if (p.importance <= RunningAppProcessInfo.IMPORTANCE_VISIBLE) p.pkgList?.let { visible.addAll(it) }
        }
        for (h in list) {
            val info = appInfo(h.pkg)
            when {
                info == null || info.uid != h.uid -> forget(h.pkg, "uninstalled")
                ops.unsafeCheckOpRawNoThrow(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, h.uid, h.pkg) !=
                    AppOpsManager.MODE_IGNORED -> forget(h.pkg, "changed in Settings")
                h.pkg in visible -> release(h.pkg, "in front")
                !keepEnabled(context) -> release(h.pkg, "switched off")
            }
        }
    }

    /** Dropped from our list with nothing put back: there is nothing of ours left on it. */
    private fun forget(pkg: String, why: String) {
        synchronized(record) { record.remove(pkg) }
        save()
        Log.i(TAG, "forgot $pkg ($why)")
    }

    // ------------------------------------------------------------- the record

    private fun isHeld(pkg: String) = synchronized(record) { record.containsKey(pkg) }
    private fun anyHeld() = synchronized(record) { record.isNotEmpty() }
    private fun heldList(): List<Held> = synchronized(record) { ArrayList(record.values) }
    private fun heldNames() = heldList().joinToString { it.pkg }.ifEmpty { "nothing" }

    private fun save() {
        val lines = heldList().map { "${it.pkg}|${it.uid}|${it.time}|${it.why}|${it.legacyPrev}" }.toSet()
        prefs(context).edit().putStringSet(KEY_HELD, lines).apply()
    }

    private fun saveClosed() {
        val lines = synchronized(closedLog) { closedLog.map { (pkg, value) -> "$pkg|$value" } }.toSet()
        prefs(context).edit().putStringSet(KEY_CLOSED, lines).apply()
    }

    private fun load() {
        synchronized(closedLog) {
            closedLog.clear()
            (prefs(context).getStringSet(KEY_CLOSED, emptySet()) ?: emptySet())
                .map { it.split('|') }.filter { it.size == 3 }.sortedBy { it[1].toLongOrNull() ?: 0L }
                .forEach { closedLog[it[0]] = "${it[1]}|${it[2]}" }
        }
        val lines = prefs(context).getStringSet(KEY_HELD, emptySet()) ?: emptySet()
        synchronized(record) {
            record.clear()
            for (line in lines) {
                val p = line.split('|')
                try {
                    record[p[0]] = Held(p[0], p[1].toInt(), p[2].toLong(), p[3], p[4].toInt())
                } catch (e: Exception) {
                    Log.w(TAG, "unreadable record: $line")
                }
            }
        }
    }
}

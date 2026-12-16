package com.kompakt.sleep

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.kompakt.sleep.core.Cover
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SettingsHost
import com.kompakt.sleep.core.SleepScreen
import com.kompakt.sleep.core.SleepScreenApi
import com.kompakt.sleep.core.Updater
import com.kompakt.sleep.screens.AodScreen
import com.kompakt.sleep.screens.CoverScreen
import com.kompakt.sleep.screens.PictureScreen
import com.kompakt.sleep.ui.Kit
import com.kompakt.sleep.ui.PagedColumn
import kotlin.concurrent.thread

/**
 * Four tabs, drawn as the Kompakt app's:
 * Static (the picture underneath, always the fallback),
 * Dynamic (which Dynamic sleep screen and its rows),
 * E-reader (the reading apps whose page stays),
 * Settings (the Dynamic switch and Schedule, how every sleep screen is painted).
 * Choose picture shows the Static picture; Dynamic has its Preview tab.
 */
class MainActivity : Activity(), SettingsHost {
    private companion object {
        const val PICK_IMAGES = 1
        const val ASK_PERMISSION = 2
        /** The Kompakt app, which opens this one from Display, Sleep screen. */
        const val KOMPAKT = "com.kompakt.service"
        const val TAB_STATIC = 0
        const val TAB_DYNAMIC = 1
        const val TAB_EREADER = 2
        const val TAB_SETTINGS = 3
        /** The Kompakt build of KOReader: its releases carry the APK. */
        const val KOREADER_FORK_URL = "https://github.com/gezimos/KompaktKoreader/releases"
        /** Opens on a given tab: the Kompakt app's row, and screenshots. */
        const val EXTRA_TAB = "tab"
        /** Android's Modes: a schedule there turns "Keep the screen dark", and so Static, on. */
        const val MODES = "android.settings.ZEN_MODE_SETTINGS"
    }

    private val kit by lazy { Kit(this) }
    private lateinit var body: FrameLayout
    /** What stays above the paged column on this tab: the Dynamic page's own tabs. */
    private var pinned: View? = null
    private val tabPills = ArrayList<View>()
    private val tabIcons = ArrayList<ImageView>()
    private val tabLabels = ArrayList<TextView>()
    private var tab = TAB_STATIC
    private var onImages: ((List<String>) -> Unit)? = null
    /** Which of the Dynamic tab's own tabs is open: 0 Screen, 1 Prefs, 2 Preview. */
    private var dynamicSub = 0
    /** Which of the E-reader tab's own tabs is open: 0 Apps, 1 Prefs. */
    private var ereaderSub = 0
    private val readersLock = Any()
    /** The Dynamic preview, built off the main thread, and the choice it is for. */
    private var previewBmp: android.graphics.Bitmap? = null
    private var previewFor: String? = null
    private var previewAt = 0L
    /** The Static picture, small, for the Choose picture row; null until loaded or after Static changes. */
    private var staticThumb: android.graphics.Bitmap? = null
    private var staticThumbLoading = false

    override val context: Context get() = this

    /** Static's rows: a change sends the Static picture, not a Dynamic one. */
    private val staticHost: SettingsHost by lazy {
        object : SettingsHost by this@MainActivity {
            override fun changed() = staticChanged()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.paper)
        }
        root.addView(titleBar())
        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(tabBar())
        // Edge-to-edge is enforced: without this the title sits under the status bar.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
        tab = intent.getIntExtra(EXTRA_TAB, TAB_STATIC).coerceIn(TAB_STATIC, TAB_SETTINGS)
        // A phone from before Static and Dynamic keeps what it showed.
        thread(name = "migrate") {
            Screens.migrate(applicationContext)
            runOnUiThread { if (!isDestroyed) select(tab) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tab = intent.getIntExtra(EXTRA_TAB, tab).coerceIn(TAB_STATIC, TAB_SETTINGS)
    }

    override fun onResume() {
        super.onResume()
        // The AOD tile or a mode may have changed while away.
        select(tab)
        // A cover KOReader wrote since is sent on.
        Updater.coverCheck(applicationContext)
    }

    // ------------------------------------------------------------------ chrome

    /** The title, and at the right the way back to the Kompakt app, which this is a part of. */
    private fun titleBar(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The right gutter gives up the 8 dp the 40 dp button adds around its 24 dp glyph.
            setPadding(kit.dp(Kit.GUTTER), kit.dp(4), kit.dp(Kit.GUTTER) - kit.dp(8), 0)
        }
        row.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            setTextColor(kit.ink)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(kit.ink)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Back to Kompakt"
            setOnClickListener {
                packageManager.getLaunchIntentForPackage(KOMPAKT)?.let { runCatching { startActivity(it) } }
                finish()
            }
        }, LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)))
        return row
    }

    /** Bottom tabs: an icon over a label, the current one in an ink pill. */
    private fun tabBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            setPadding(0, kit.dp(10), 0, kit.dp(10))
        }
        val heads = listOf(
            "Static" to R.drawable.ic_picture,
            "Dynamic" to R.drawable.ic_sleep,
            "E-reader" to R.drawable.ic_book,
            "Settings" to R.drawable.ic_settings,
        )
        heads.forEachIndexed { i, (name, icon) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { select(i) }
            }
            val pill = FrameLayout(this)
            val image = ImageView(this).apply {
                setImageResource(icon)
                contentDescription = name
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            pill.addView(image, FrameLayout.LayoutParams(kit.dp(24), kit.dp(24), Gravity.CENTER))
            cell.addView(pill, LinearLayout.LayoutParams(kit.dp(64), kit.dp(32)))
            val label = TextView(this).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(kit.ink)
                setPadding(0, kit.dp(4), 0, 0)
            }
            cell.addView(label, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            tabPills.add(pill)
            tabIcons.add(image)
            tabLabels.add(label)
            bar.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        return bar
    }

    private fun select(index: Int) {
        tab = index
        tabPills.indices.forEach { i ->
            val on = i == index
            tabPills[i].background = if (on) GradientDrawable().apply {
                cornerRadius = kit.dp(16).toFloat()
                setColor(kit.ink)
            } else null
            tabIcons[i].imageTintList = ColorStateList.valueOf(if (on) kit.paper else kit.ink)
            tabLabels[i].typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val paged = PagedColumn(this)
        paged.setPadding(0, 0, 0, kit.dp(8))
        val page = paged.content
        pinned = null
        when (index) {
            TAB_STATIC -> staticPage(page)
            TAB_DYNAMIC -> dynamicPage(page)
            TAB_EREADER -> ereaderPage(page)
            else -> settingsPage(page)
        }
        // A page's own tabs stay put above it; only what is under them turns a page.
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pinned?.let { column.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        column.addView(paged, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        body.removeAllViews()
        body.addView(column)
    }

    // ---------------------------------------------------------------- the tabs

    /** The picture underneath: always there, shown whenever Dynamic is off. */
    private fun staticPage(page: LinearLayout) {
        val static = Screens.static
        page.addView(kit.section("Static") {
            kit.textSheet("Static", listOf(
                "The picture the phone keeps on the screen while it sleeps. It uses the least " +
                    "battery, because it never changes.",
                "It is always the fallback. It shows whenever the dynamic sleep screen is off: " +
                    "when the AOD tile is off, or when a schedule or battery saver keeps the screen dark.",
                "Choose your own picture, or leave the phone's default. Fit shows the whole picture " +
                    "on white; Fill crops it to cover the screen.",
            ))
        })
        // Choose picture, then its size, then back to the phone's own.
        val rows = static.settings(this).filterIsInstance<Option.Action>()
        // Choose picture shows the picture in use where the chevron would be.
        // The thumbnail opens the preview; the rest of the row chooses a picture.
        rows.take(1).forEach { o ->
            val thumb = kit.thumbnail(staticThumb).apply {
                setOnClickListener { showStaticPreview { o.onClick(staticHost) } }
            }
            page.addView(kit.row(o.title, o.note, thumb, o.icon) { o.onClick(staticHost) })
        }
        if (staticThumb == null) loadStaticThumb()
        page.addView(sizeRow(static, staticHost))
        // Default picture throws the chosen one away, so its sheet asks first; with the default in use there is nothing to ask.
        rows.drop(1).forEach { o ->
            page.addView(kit.valueRow(o.title, o.value, o.note, o.icon) {
                if (!PictureScreen.hasOwn(this)) o.onClick(staticHost)
                else kit.textSheet(o.title, listOf(
                    "Go back to the phone's own picture? The one you chose is no longer used; " +
                        "choose it again to bring it back.",
                ), "Reset to default") { o.onClick(staticHost) }
            })
        }
    }

    /** Three tabs on the page itself: Screen (the choices), Settings (switch, schedule, the mode's rows), Preview. */
    private fun dynamicPage(page: LinearLayout) {
        val apps = SleepScreenApi.apps(this)
        // The tabs lead the page and stay above it.
        if (apps != null) {
            pinned = kit.underlineTabs(listOf("Screen", "Prefs", "Preview"), dynamicSub) { picked ->
                dynamicSub = picked
                select(tab)
            }
        }
        // The Dynamic heading only where the choice is made; Settings has the screen's own name, Preview the room.
        if (apps == null || dynamicSub == 0) page.addView(kit.section("Dynamic") {
            kit.textSheet("Dynamic", listOf(
                "A sleep screen that updates while the phone sleeps: Android's own AOD, Kompakt AOD " +
                    "(clock, weather, events, notifications), a Carousel of pictures, or a book cover.",
                "Screen is where you choose one, Prefs holds its options. The switch and the " +
                    "Schedule are in the Settings tab at the bottom.",
                "On, the phone shows the chosen screen while it sleeps; off, or when a mode or battery " +
                    "saver keeps the screen dark, it shows the Static picture instead.",
            ))
        })
        if (apps == null) {
            // Not the built-in app, or a KompaktOS without Static and Dynamic.
            page.addView(kit.note("This phone's KompaktOS cannot switch the sleep screen from here."))
            return
        }
        when (dynamicSub) {
            0 -> dynamicScreens(page, apps)
            1 -> dynamicSettings(page)
            else -> dynamicPreview(page)
        }
    }

    /** Screen tab: the dynamic choices as a radio list; picking one jumps to its Settings. */
    private fun dynamicScreens(page: LinearLayout, apps: SleepScreenApi.Apps) {
        val others = apps.all.filter { it != packageName }
        val choices = Screens.dynamics.map { it.id to it.title } + others.map { Screens.APP + it to appLabel(it) }
        val notes = Screens.dynamics.map { it.description } + others.map { "Drawn by ${appLabel(it)}" }
        val now = choices.indexOfFirst { it.first == Screens.dynamicChoice(this) }
        choices.forEachIndexed { i, (id, title) ->
            page.addView(kit.choiceRow(title, i == now, notes.getOrNull(i)) {
                thread(name = "pick") {
                    Screens.setDynamic(applicationContext, id)
                    Updater.run(applicationContext)
                    val switchOn = SleepScreenApi.state(applicationContext).dynamicSetting
                    runOnUiThread {
                        dynamicSub = 1      // straight to its settings
                        if (isDestroyed) return@runOnUiThread
                        select(tab)
                        // With the AOD switch off the phone shows the Static picture: say so, offer to turn it on.
                        if (!switchOn) askAodOn(title)
                    }
                }
            })
        }
    }

    /** A dynamic screen was picked while the AOD switch is off: it shows only once the switch is on. */
    private fun askAodOn(title: String) {
        kit.askSheet("AOD is off", listOf(
            "The AOD switch on your phone is off, so it shows the Static picture while it sleeps.",
            "Turn it on to show $title instead. It is also the AOD tile in Quick Settings.",
        ), confirm = "Enable", cancel = "Cancel") {
            thread(name = "switch") {
                SleepScreenApi.setDynamicSetting(applicationContext, true)
                Updater.run(applicationContext)
                runOnUiThread { previewFor = null; if (!isDestroyed) select(tab) }
            }
        }
    }

    /** Prefs tab: the chosen mode's own rows. */
    private fun dynamicSettings(page: LinearLayout) {
        val choice = Screens.dynamicChoice(this)
        val other = choice.takeIf { it.startsWith(Screens.APP) }?.removePrefix(Screens.APP)
        if (other != null) {
            page.addView(kit.section(appLabel(other)))
            page.addView(kit.valueRow("Open ${appLabel(other)}", "›",
                "It draws this sleep screen", R.drawable.ic_tune) { openApp(other) })
            return
        }
        val kind = Screens.active(this)
        page.addView(kit.section(kind.title))
        val update = kind.update(this)
        update?.let { page.addView(optionRow(it)) }
        val options = kind.settings(this)
        options.forEach { page.addView(optionRow(it)) }
        if (kind.sized) page.addView(sizeRow(kind, this))
        if (update == null && options.isEmpty() && !kind.sized) {
            page.addView(kit.note("Nothing to set for this sleep screen."))
        }
    }

    /** Preview tab: the chosen dynamic screen, built off the main thread and kept until the choice changes. */
    private fun dynamicPreview(page: LinearLayout) {
        val choice = Screens.dynamicChoice(this)
        // Another app sends its picture when it is picked, a moment after this asks: fetched each
        // time the tab opens, and kept only for the page that shows it.
        val fresh = android.os.SystemClock.uptimeMillis() - previewAt < 2_000
        if (previewFor == choice && (fresh || !choice.startsWith(Screens.APP))) {
            page.addView(kit.previewView(previewBmp, previewEmpty(choice), previewHeight(page)))
            return
        }
        page.addView(kit.previewView(null, "Loading…", previewHeight(page)))
        thread(name = "preview") {
            val bmp = buildDynamicPreview()
            runOnUiThread {
                if (isDestroyed) { bmp?.recycle(); return@runOnUiThread }
                if (previewBmp !== bmp) previewBmp?.recycle()
                previewBmp = bmp
                previewFor = choice
                previewAt = android.os.SystemClock.uptimeMillis()
                if (tab == TAB_DYNAMIC && dynamicSub == 2) select(tab)
            }
        }
    }

    /**
     * The preview's height, in px, so it fits on one page under what the page already holds, at the
     * panel's 3:5; null (the usual size) before the first layout.
     */
    private fun previewHeight(page: LinearLayout): Int? {
        if (body.height <= 0 || body.width <= 0) return null
        var used = pinned?.let {
            it.measure(View.MeasureSpec.makeMeasureSpec(body.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            it.measuredHeight
        } ?: 0
        for (i in 0 until page.childCount) {
            val c = page.getChildAt(i)
            c.measure(View.MeasureSpec.makeMeasureSpec(body.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            used += c.measuredHeight
        }
        // The preview's own 4 dp above and below, the page's 8 dp at the foot, and a little slack.
        val fits = body.height - used - kit.dp(4 + 4 + 8 + 4)
        val widest = (body.width - 2 * kit.dp(Kit.GUTTER)) * 5 / 3
        return minOf(fits, widest).takeIf { it > kit.dp(120) }
    }

    /** The chosen dynamic screen's picture, or null when nothing can be shown yet. Off the main thread. */
    private fun buildDynamicPreview(): Bitmap? {
        val c = applicationContext
        val choice = Screens.dynamicChoice(c)
        val ours = choice != AodScreen.id && !choice.startsWith(Screens.APP)
        return if (ours) {
            Screens.active(c).draw(c, System.currentTimeMillis()) ?: SleepScreenApi.staticPicture(c)
        } else {
            val state = SleepScreenApi.state(c)
            val src = if (choice == AodScreen.id) SleepScreenApi.ANDROID else choice.removePrefix(Screens.APP)
            if (state.dynamic && state.source == src) SleepScreenApi.current(c) else null
        }
    }

    private fun previewEmpty(choice: String): String = when {
        choice == AodScreen.id -> "Android draws it: shown after a lock with AOD on"
        choice.startsWith(Screens.APP) -> "Shown once the app has drawn it"
        else -> "Nothing to show yet"
    }

    /** Android's Modes, where a schedule turns "Keep the screen dark" on: Static for that time. */
    private fun openModes() {
        for (action in listOf(MODES, Settings.ACTION_SETTINGS)) {
            if (runCatching { startActivity(Intent(action)) }.isSuccess) return
        }
    }

    /** The reading apps whose page stays as the sleep screen, whichever app draws it. */
    /**
     * Three sections, each with its own info: Reading apps (whose page stays when locked), Book cover
     * (KOReader's page or cover), and Read while phone is locked (the Kompakt build of KOReader's volume keys).
     */
    private fun ereaderPage(page: LinearLayout) {
        val readers = SleepScreenApi.readerApps(this)
        // KompaktKoreader turns the page with the volume keys while locked; it declares the receiver the
        // Kompakt app sends those keys to. Its Settings switch and its Apps row set the same entry.
        val fork = koreaderFork()
        pinned = kit.underlineTabs(listOf("Apps", "Prefs"), ereaderSub) { picked ->
            ereaderSub = picked
            select(tab)
        }
        if (ereaderSub == 0) readerApps(page, readers, fork != null)
        else readerSettings(page, readers, fork)
    }

    /** Apps tab: every app with a launcher entry, the reading ones checked and first; a tap saves at once. */
    private fun readerApps(page: LinearLayout, readers: List<String>, forked: Boolean) {
        page.addView(kit.section("Reading apps") {
            kit.textSheet("Reading apps", listOf(
                "Lock the phone, or let it time out, while you are reading in one of these apps, and the " +
                    "page you are on stays on the screen as the sleep screen, so you can keep reading.",
                "It takes the place of the usual sleep screen until the phone wakes. Locked in any other " +
                    "app, the sleep screen is as usual." +
                    (if (forked) " In KOReader the volume keys also turn the page while locked." else ""),
            ))
        })
        val apps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct()
            .filter { it != packageName }
            .map { it to appLabel(it) }
            .sortedWith(compareBy({ it.first !in readers }, { it.second.lowercase() }))
        apps.forEach { (pkg, label) ->
            page.addView(kit.checkRow(label, null, pkg in readers) { on ->
                thread(name = "readers") {
                    // Quick taps each read, change and write the list; one at a time, so none is lost.
                    synchronized(readersLock) {
                        val list = SleepScreenApi.readerApps(applicationContext).toMutableList()
                        if (on) { if (pkg !in list) list.add(pkg) } else list.remove(pkg)
                        SleepScreenApi.setReaderApps(applicationContext, list)
                    }
                }
            })
        }
    }

    /** Prefs tab: Book cover, then Read while phone is locked (the Kompakt build of KOReader). */
    private fun readerSettings(page: LinearLayout, readers: List<String>, fork: String?) {
        // Book cover: only once KOReader keeps its page, which is when it applies.
        val cover = Cover.KOREADER.any { it in readers }
        if (cover) {
            page.addView(kit.section("Book cover") {
                kit.textSheet("Book cover", listOf(
                    "When you lock the phone in KOReader, the screen can show the book's cover instead " +
                        "of the page you are on.",
                    "KOReader saves the cover when a book opens, once Menu, Cover image, Save cover image is on.",
                ))
            })
            page.addView(lockedInKoreaderRow())
            // The cover's own rows (where KOReader saves it, Fit or Fill), once it is chosen.
            if (Cover.inReader(this)) {
                CoverScreen.settings(this).forEach { page.addView(optionRow(it)) }
                page.addView(sizeRow(CoverScreen, this))
            }
        }
        // Shown with or without the Kompakt build of KOReader: without it, the switch says where to get it.
        page.addView(kit.section("Read while phone is locked") {
            kit.textSheet("Read while phone is locked", listOf(
                "With the Kompakt build of KOReader, lock the phone while reading and the volume keys " +
                    "turn the page on the sleeping screen, so you read on without waking it.",
                "On, KOReader's page stays when you lock the phone and the volume keys turn it. Off, " +
                    "a lock in KOReader shows the usual sleep screen.",
            ))
        })
        val on = fork != null && fork in readers
        val note = when {
            fork == null -> "Needs the Kompakt build of KOReader"
            on -> "In KOReader, while locked"
            else -> "Off"
        }
        page.addView(kit.switchRow("Volume keys turn pages", on, note, R.drawable.ic_book) { want ->
            if (fork == null) {
                select(tab)  // the switch goes back to off
                if (want) koreaderForkSheet()
                return@switchRow
            }
            thread(name = "reader-lock") {
                val list = SleepScreenApi.readerApps(applicationContext).toMutableList()
                if (want) {
                    if (fork !in list) list.add(fork)
                } else {
                    list.remove(fork)
                    Cover.setInReader(applicationContext, false)
                }
                SleepScreenApi.setReaderApps(applicationContext, list)
                runOnUiThread { if (!isDestroyed) select(tab) }
            }
        })
    }

    /** Where to get the Kompakt build of KOReader; it installs next to any KOReader and shares its library. */
    private fun koreaderForkSheet() {
        kit.textSheet("Kompakt build of KOReader", listOf(
            "Read while phone is locked needs the Kompakt build of KOReader, which turns the page " +
                "with the volume keys while the phone is locked.",
            "Download the APK from its Releases page on GitHub, install it, then come back and turn this on. " +
                "It installs next to any KOReader you have, with the same books and settings.",
        ), action = "Open GitHub") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KOREADER_FORK_URL))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                kit.textSheet("Kompakt build of KOReader", listOf("No browser is installed. The address is $KOREADER_FORK_URL"))
            }
        }
    }

    /** The installed KompaktKoreader (our fork), by the receiver it declares for the page keys, or null. */
    private fun koreaderFork(): String? = Cover.KOREADER.firstOrNull { pkg ->
        Cover.installed(this, pkg) && try {
            packageManager.queryBroadcastReceivers(
                Intent("com.kompakt.reader.action.KEY").setPackage(pkg), 0).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    /** The page, or the book's cover, for a lock in KOReader. */
    private fun lockedInKoreaderRow(): View {
        val cover = Cover.inReader(this)
        return kit.valueRow("When locked, show", if (cover) "Book cover" else "The page",
            "In KOReader", R.drawable.ic_picture) {
            kit.sheet("When locked, show", listOf("The page", "Book cover"), if (cover) 1 else 0,
                listOf("The page you are on stays", "The cover KOReader saved for the book")) { picked ->
                val on = picked == 1
                val set = {
                    thread(name = "reader-cover") {
                        Cover.setInReader(applicationContext, on)
                        Updater.coverCheck(applicationContext) { runOnUiThread { select(tab) } }
                    }
                }
                if (on && !Cover.allowed(this)) {
                    requestPermission(android.Manifest.permission.READ_MEDIA_IMAGES) { set() }
                } else {
                    set()
                }
            }
        }
    }

    /** A sleep app's own screen: its SETTINGS action, else its launcher entry. */
    private fun openApp(pkg: String) {
        val settings = Intent(SleepScreenApi.ACTION_SETTINGS).setPackage(pkg)
        val intent = if (packageManager.resolveActivity(settings, 0) != null) settings
            else packageManager.getLaunchIntentForPackage(pkg)
        intent?.let { runCatching { startActivity(it) } }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    /** The Dynamic switch and its Schedule, then how every sleep screen is painted. */
    private fun settingsPage(page: LinearLayout) {
        val state = SleepScreenApi.state(this)
        page.addView(kit.section("Dynamic sleep screen") {
            kit.textSheet("Dynamic sleep screen", listOf(
                "The switch is the AOD tile in Quick Settings: on shows the dynamic sleep screen you " +
                    "chose, off shows the Static picture.",
                "Schedule opens Modes. A mode with \"Keep the screen dark\" turns it off while the mode " +
                    "is on, so you can have it only at night, or only during the day.",
                "Battery saver also holds it off. The Static picture shows until it ends.",
            ))
        })
        val switchNote = when (state.dynamicOffBy) {
            "saver" -> "On, but battery saver holds it off: Static for now"
            "mode" -> "On, but a mode keeps the screen dark: Static for now"
            else -> "The AOD switch, as in Quick Settings"
        }
        page.addView(kit.switchRow("Dynamic sleep screen", state.dynamicSetting, switchNote, R.drawable.ic_sleep) { on ->
            thread(name = "switch") {
                SleepScreenApi.setDynamicSetting(applicationContext, on)
                runOnUiThread { previewFor = null; if (!isDestroyed) select(tab) }
            }
        })
        page.addView(kit.valueRow("Schedule", "›", "Modes: keep the screen dark on a schedule", R.drawable.ic_clock) {
            openModes()
        })
        page.addView(kit.section("All sleep screens") {
            kit.textSheet("E-ink mode", listOf(
                "How the sleep screen is painted onto the e-ink panel, for every sleep screen.",
                "Fast paints in two inks (black and white, dithered): quick, and it leaves no grey " +
                    "behind to ghost once the phone unlocks.",
                "Quality paints the full 16 greys, so photos look smoother, but the greys can ghost " +
                    "faintly into the first screen after unlocking.",
            ))
        })
        page.addView(kit.valueRow("E-ink mode", if (state.quality) "Quality" else "Fast",
            if (state.quality) "16 greys" else "Black and white, dithered", R.drawable.ic_eink) {
            kit.sheet("E-ink mode", listOf("Fast", "Quality"), if (state.quality) 1 else 0,
                listOf("Black and white, dithered", "16 greys")) { picked ->
                thread(name = "quality") {
                    SleepScreenApi.setQuality(applicationContext, picked == 1)
                    runOnUiThread { if (!isDestroyed) select(tab) }
                }
            }
        })
    }


    /**
     * The Dynamic choice: this app's kinds drawn for now (none of its own: Static), Android AOD and
     * another app's as the panel last had them while Dynamic was theirs.
     */
    /** Kinds that show photos: the whole photo on white, or cropped to fill the screen. */
    private fun sizeRow(screen: SleepScreen, host: SettingsHost): View {
        val fill = Screens.fill(this, screen)
        return kit.valueRow("Picture size", if (fill) "Fill" else "Fit",
            if (fill) "Cropped to fill the screen" else "The whole picture, on white", R.drawable.ic_crop) {
            kit.sheet("Picture size", listOf("Fit", "Fill"), if (fill) 1 else 0) { picked ->
                Screens.setFill(this, screen, picked == 1)
                host.changed()
            }
        }
    }

    private fun optionRow(o: Option, host: SettingsHost = this): View = when (o) {
        is Option.Action -> kit.valueRow(o.title, o.value, o.note, o.icon) { o.onClick(host) }
        is Option.Value -> kit.valueRow(o.title, o.choices[o.selected], o.note, o.icon) {
            kit.sheet(o.title, o.choices, o.selected, o.notes) { picked -> o.onChosen(host, picked) }
        }
        is Option.Group -> kit.valueRow(o.title, o.value, o.note, o.icon) { groupSheet(o, host) }
        is Option.Checks -> kit.valueRow(o.title, o.value, o.note, o.icon) {
            kit.checkSheet(o.title, o.items, o.checked, o.empty) { i, on -> o.onToggle(host, i, on) }
        }
        is Option.Toggle -> kit.switchRow(o.title, o.on, o.note, o.icon) { on -> o.onChange(host, on) }
        is Option.Slider -> kit.valueRow(o.title, o.value.toString(), o.note, o.icon) {
            kit.sliderSheet(o.title, o.min, o.max, o.step, o.value) { v -> o.onSet(host, v) }
        }
    }

    /** A Group's rows in a sheet that stays open; a change paints the page and the sheet again. */
    private fun groupSheet(o: Option.Group, host: SettingsHost) {
        var refill: () -> Unit = {}
        val inner = object : SettingsHost by host {
            override fun requestPermission(permission: String, onResult: (Boolean) -> Unit) =
                host.requestPermission(permission) { granted -> onResult(granted); refill() }

            override fun changed() {
                host.changed()
                refill()
            }
        }
        refill = kit.rowsSheet(o.title) { rows -> o.rows().forEach { rows.addView(optionRow(it, inner)) } }
    }

    // ------------------------------------------------------------ SettingsHost

    /** A Dynamic row changed: drawn and sent at once, there is no button for it. */
    override fun changed() {
        previewFor = null       // the picture may be different now
        select(tab)
        // E-reader mode's cover follows a new file or Fit and Fill, whichever app draws the sleep screen.
        Updater.coverCheck(applicationContext)
        Updater.run(applicationContext)
    }

    /** A Static row changed: the Static picture is sent at once. */
    private fun staticChanged() {
        select(tab)
        // Once KompaktOS has the new picture, its thumbnail is read again.
        Updater.static(applicationContext) {
            runOnUiThread {
                staticThumb = null
                if (!isDestroyed && tab == TAB_STATIC) select(tab)
            }
        }
    }

    /** The Static picture, as the panel shows it; tapping it runs [choose]. */
    private fun showStaticPreview(choose: () -> Unit) {
        thread(name = "preview") {
            val picture = SleepScreenApi.staticPicture(applicationContext)
            runOnUiThread {
                if (!isDestroyed) kit.previewSheet("Static preview", picture, "Nothing to show yet", choose)
            }
        }
    }

    /** The Static picture, scaled to the row's thumbnail, off the main thread. */
    private fun loadStaticThumb() {
        if (staticThumbLoading) return
        staticThumbLoading = true
        val w = kit.dp(Kit.THUMB_W)
        val h = kit.dp(Kit.THUMB_H)
        thread(name = "static-thumb") {
            val full = SleepScreenApi.staticPicture(applicationContext)
            val small = full?.let { android.graphics.Bitmap.createScaledBitmap(it, w, h, true) }
            if (small !== full) full?.recycle()
            runOnUiThread {
                staticThumbLoading = false
                if (isDestroyed) return@runOnUiThread
                staticThumb = small
                if (small != null && tab == TAB_STATIC) select(tab)
            }
        }
    }

    override fun pickImages(multiple: Boolean, onPicked: (List<String>) -> Unit) {
        onImages = onPicked
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, PICK_IMAGES)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != PICK_IMAGES || result != RESULT_OK || data == null) return
        val clip = data.clipData
        val picked = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri }
                     else listOfNotNull(data.data)
        if (picked.isEmpty()) return
        // Kept across restarts, so the alarm and the unlock can read them later.
        for (uri in picked) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        onImages?.invoke(picked.map { it.toString() })
        onImages = null
    }

    private var onPermission: ((Boolean) -> Unit)? = null

    override fun requestPermission(permission: String, onResult: (Boolean) -> Unit) {
        onPermission = onResult
        requestPermissions(arrayOf(permission), ASK_PERMISSION)
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        if (request != ASK_PERMISSION) return
        onPermission?.invoke(results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
        onPermission = null
    }
}

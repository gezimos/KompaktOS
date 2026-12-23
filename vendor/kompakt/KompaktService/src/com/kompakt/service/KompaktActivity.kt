package com.kompakt.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.util.Log
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.kompakt.service.switcher.RecentsChoice
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** Settings.Secure key the framework reads before vibrating for the keys under the screen. */
private const val KEY_VIBRATION = "kompakt_key_vibration"
private const val RECENTS_LONG_PRESS_QS = "kompakt_recents_long_press_qs"
private const val POWER_TORCH = "kompakt_power_torch"
// Read by SystemFonts at boot: "color" drops the monochrome emoji font.
private const val EMOJI_PROP = "persist.sys.kompakt.emoji"
// Read by SystemFonts at boot: the picked family replaces Roboto and Google Sans everywhere.
private const val FONT_PROP = "persist.sys.kompakt.font"
// Read by Choreographer in every app as it starts: a divisor of the panel's frame rate (frameworks_base 0130).
private const val FPS_PROP = "persist.sys.kompakt.fps_divisor"
// Google Sans is the default, so nothing picked reads as it (SystemFonts does the same).
private val FONTS = listOf("google-sans", "roboto", "manrope", "serif", "source-serif", "lato", "jetbrains-mono")
// The scripts the fonts cover; Google Sans has Latin only (SystemFonts makes the same choice).
private val FONT_SCRIPTS = setOf("Latn", "Grek", "Cyrl")

/** Kompakt: The Kompakt hardware that Android has no settings for. */
class KompaktActivity : KompaktScreen() {

    private class Diag(
        val eink: List<Pair<String, String>>,
        val leds: List<Pair<String, String>>,
        val calls: List<Pair<String, String>>,
        val google: String,
    )

    private var diag: Diag? = null
    private lateinit var body: FrameLayout
    private lateinit var menuButton: ImageView
    private val tabs = ArrayList<View>()
    private val tabPills = ArrayList<View>()
    private val tabIcons = ArrayList<ImageView>()
    private val tabLabels = ArrayList<TextView>()
    private var current = 0
    /** The tab Advanced was opened from, so Back returns there. */
    private var advancedFrom = 0
    /** What stays above the paged column on this page: the Style tab's own tabs. */
    private var pinned: View? = null
    /** Which of the Style tab's own tabs is open. */
    private var lookSub = LOOK_FONT
    /** Which of the SpeedGuard page's tabs is open: 0 Rules, 1 Never close, 2 Closed. */
    private var bgSub = 0
    /** Per-app e-ink modes: 0 the apps on the master mode, 1 the ones with a setting of their own. */
    private var appSub = 0

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.app_name)
        // Idempotent; brings the watcher back if anything stopped it.
        startService(Intent(this, OfflineWatcherService::class.java))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PAPER)
        }

        root.addView(titleBar())

        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(tabBar())

        // Android 16 enforces edge-to-edge, so without this the window starts at y=0: the title sits under the status.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        setContentView(root)

        // Targeting 36, the framework no longer routes Back through onBackPressed:
        // without this callback every page would close the app instead of going up.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { if (!goBack()) finish() }
        }

        val asked = askedTab(intent)
        select(tabOf(asked) ?: 0)
        if (asked == TAB_NAME_SLEEP) handler.post { openSleep() }
    }

    /** Kompakt Switcher's shortcuts: SpeedGuard, or the sleep screen. onResume builds the page. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val asked = askedTab(intent)
        tabOf(asked)?.let { current = it }
        if (asked == TAB_NAME_SLEEP) handler.post { openSleep() }
    }

    /** The tab a shortcut asked for, read once: a recreated activity must not open it again. */
    private fun askedTab(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_TAB).also { intent?.removeExtra(EXTRA_TAB) }

    private fun tabOf(name: String?): Int? = when (name) {
        TAB_NAME_SPEED -> TAB_SPEED
        TAB_NAME_SLEEP -> TAB_DISPLAY
        else -> null
    }

    /** The sleep screen's row, as if tapped: its app, the sheet of apps, or what the phone lacks. */
    private fun openSleep() = if (SleepImage.available()) sleepAppSheet() else sleepNeeds()

    /** False until the first resume, so the page built in onCreate is not built twice. */
    private var shownOnce = false

    override fun onResume() {
        super.onResume()
        // Kompakt: a tile or the sensor may have changed the mode while the app was in the background.
        if (current == PAGE_DIAGNOSTICS) refreshDiagnostics() else if (shownOnce) select(current)
        shownOnce = true
    }

    override fun onPause() {
        super.onPause()
        unwatchLux()
    }

    // ------------------------------------------------------------------ chrome

    /** The app's own title, since the action bar is gone. */
    private fun titleBar(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The right gutter gives up the 8 dp the 40 dp button adds around its 24 dp glyph, so the glyph ends on the gutter as the info glyphs do.
            setPadding(dp(GUTTER), dp(4), dp(GUTTER) - dp(8), 0)
        }
        // As the system apps head a page: the name, plain and large.
        row.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            setTextColor(INK)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        // The overflow menu, as the system apps carry one: Advanced. On Advanced it is a close button.
        menuButton = ImageView(this).apply {
            imageTintList = ColorStateList.valueOf(INK)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        row.addView(menuButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        return row
    }

    /** ⋮ on a tab, × on Advanced and Diagnostics, so those never pass for the tab they came from. */
    private fun setMenuButton() {
        val inAdvanced = current == PAGE_ADVANCED || current == PAGE_DIAGNOSTICS
        menuButton.setImageResource(if (inAdvanced) R.drawable.ic_close else R.drawable.ic_more_vert)
        menuButton.contentDescription = getString(if (inAdvanced) R.string.close else R.string.more_options)
        if (inAdvanced) {
            menuButton.setOnClickListener { select(advancedFrom) }
        } else {
            // Kompakt: the app's own sheet, which has a frame; a PopupMenu is a borderless box on this panel.
            menuButton.setOnClickListener {
                val column = sheetColumn(getString(R.string.more_options), "")
                val dialog = showSheet(column)
                column.addView(valueRow(getString(R.string.advanced_section), "›",
                    getString(R.string.advanced_short), R.drawable.ic_tune) {
                    dialog.dismiss()
                    // From Advanced or Diagnostics, keep the tab it was first opened from.
                    if (current != PAGE_ADVANCED && current != PAGE_DIAGNOSTICS) {
                        advancedFrom = if (current < tabs.size) current else parentOf(current)
                    }
                    select(PAGE_ADVANCED)
                })
            }
        }
    }

    /** Bottom tabs as the system apps draw them: an icon over a label, the current one in an ink pill. */
    private fun tabBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            setPadding(0, dp(10), 0, dp(10))
        }
        val heads = listOf(
            R.string.tab_display to R.drawable.ic_eink,
            R.string.tab_offline to R.drawable.ic_offline,
            R.string.bg_section to R.drawable.ic_speed,
            R.string.tab_settings to R.drawable.ic_settings,
        )
        heads.forEachIndexed { i, (label, icon) ->
            val t = tabCell(label, icon) { select(i) }
            tabs.add(t.cell)
            tabPills.add(t.pill)
            tabIcons.add(t.icon)
            tabLabels.add(t.label)
            bar.addView(t.cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        return bar
    }

    /** The tab a page belongs to, or -1 for a tab; this is the whole back stack. */
    private fun parentOf(index: Int): Int = when (index) {
        PAGE_DIAGNOSTICS -> PAGE_ADVANCED
        PAGE_ADVANCED -> advancedFrom
        PAGE_BATTERY -> TAB_SETTINGS
        PAGE_APP_MODES -> TAB_DISPLAY
        PAGE_LIGHT_CURVE -> TAB_DISPLAY
        PAGE_LOOK -> TAB_DISPLAY
        PAGE_FINGER -> TAB_SETTINGS
        else -> -1
    }

    /** Back goes up a level, and only leaves the app from a tab. */
    private fun goBack(): Boolean {
        val parent = parentOf(current)
        if (parent < 0) return false
        select(parent)
        return true
    }

    @Deprecated("Kept for the pre-33 path; 33 and up arrive through the dispatcher.")
    override fun onBackPressed() {
        if (!goBack()) @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun select(index: Int) {
        unwatchLux()
        current = index
        setMenuButton()
        // A page marks the tab it came from, so the app never looks tab-less.
        val marked = if (index < tabs.size) index else parentOf(index)
        tabs.indices.forEach { i -> markTab(tabPills[i], tabIcons[i], tabLabels[i], i == marked) }
        body.removeAllViews()
        pinned = null
        val page = PagedColumn(this)
        // The section heading's own space is enough under the title; a gap above the tabs.
        page.setPadding(0, 0, 0, dp(8))
        when (index) {
            TAB_DISPLAY -> {
                // The heading carries the name, since the circles only carry icons.
                // A saved mode this phone cannot do runs as quality (Eink.setMode), so say that.
                val mode = Prefs.mode(this).let { if (Eink.usable(it)) it else "quality" }
                page.add(sectionWithInfo(getString(R.string.eink_section_named,
                    Eink.label(mode))) { einkInfo() })
                page.add(modeCircles(Eink.ORDER, mode) { key ->
                    Prefs.setMode(this, key)
                    Eink.setMode(key)
                    select(TAB_DISPLAY)
                    // As the e-ink tiles: flush what the previous mode left.
                    Flash.show(applicationContext)
                })
                page.add(valueRow(getString(R.string.display_app_modes), "›",
                    getString(R.string.app_modes_short), R.drawable.ic_apps) {
                    select(PAGE_APP_MODES)
                })
                page.add(valueRow(getString(R.string.unlock_refresh_row), unlockRefreshValue(),
                    getString(R.string.unlock_refresh_short), R.drawable.ic_lock_open) {
                    unlockRefreshSheet()
                })
                // The sleep screen is its app's: one row, a shortcut to Kompakt Sleep.
                page.add(if (SleepImage.available())
                             valueRow(getString(R.string.sleep_row), "›",
                                 getString(R.string.sleep_short), R.drawable.ic_sleep) { sleepAppSheet() }
                         else blockedRow(getString(R.string.sleep_row), Needs.BOTH, R.drawable.ic_sleep) {
                             sleepNeeds()
                         })
                page.add(valueRow(getString(R.string.light_curve_row), "›",
                    getString(R.string.light_curve_short), R.drawable.ic_brightness_auto) {
                    select(PAGE_LIGHT_CURVE)
                })
                page.add(valueRow(getString(R.string.tab_look), "›",
                    getString(R.string.look_short), R.drawable.ic_brush) {
                    select(PAGE_LOOK)
                })
            }
            PAGE_LIGHT_CURVE -> lightCurvePage().forEach { page.add(it) }
            PAGE_LOOK -> {
                // Font, Emoji and Scale as tabs pinned above the page; the choices sit under them, no sheets.
                // No font here covers the language's letters, so there is no Font tab.
                val subs = (if (script() in FONT_SCRIPTS) listOf(LOOK_FONT) else emptyList()) +
                    listOf(LOOK_EMOJI, LOOK_SCALE)
                if (lookSub !in subs) lookSub = subs[0]
                pinned = underlineTabs(subs.map { getString(lookTitle(it)) }, subs.indexOf(lookSub)) { i ->
                    lookSub = subs[i]
                    select(PAGE_LOOK)
                }
                when (lookSub) {
                    LOOK_FONT -> fontChoices(page)
                    LOOK_EMOJI -> emojiChoices(page)
                    else -> scaleChoices(page)
                }
            }
            TAB_SETTINGS -> {
                page.add(section(getString(R.string.settings_section)))
                page.add(if (FingerScroll.available())
                             valueRow(getString(R.string.finger_section), "›",
                                 getString(R.string.finger_short), R.drawable.ic_fingerprint) {
                                 select(PAGE_FINGER)
                             }
                         else blockedRow(getString(R.string.finger_section), Needs.VENDOR,
                                 R.drawable.ic_fingerprint) {
                             fingerNeeds()
                         })
                // Read by the framework (PhoneWindowManager): 0 stops the keys under the screen vibrating.
                page.add(toggleRow(getString(R.string.key_vibration),
                    Settings.Secure.getInt(contentResolver, KEY_VIBRATION, 1) != 0,
                    getString(R.string.key_vibration_note), R.drawable.ic_vibration) { on ->
                    Settings.Secure.putInt(contentResolver, KEY_VIBRATION, if (on) 1 else 0)
                })
                // The speaker amp's mode: on is loud with a faint hiss while a sound plays, off is quieter with none.
                page.add(if (SpeakerAmp.available())
                             switchInfoRow(getString(R.string.volume_booster),
                                 SpeakerAmp.boosted(this), getString(R.string.volume_booster_short),
                                 R.drawable.ic_volume, { boosterInfo() }) { on ->
                                 SpeakerAmp.setBoosted(this, on)
                             }
                         else blockedRow(getString(R.string.volume_booster), Needs.BOTH,
                                 R.drawable.ic_volume) {
                             boosterNeeds()
                         })
                // The Recents key: which Recents (SystemUI, 0192) and what holding opens (0193, 0196) in its sheet;
                // the swap of tap and hold (0195) as its own row. Both update these lines in place, so the page stays.
                val keyValue = valueView(recentsValue())
                val keyNote = noteView(recentsKeySummary())
                val swapNote = noteView(swapNote())
                recentsKeyValue = keyValue
                recentsKeyNote = keyNote
                recentsSwapNote = swapNote
                page.add(row(getString(R.string.recents_key_row), control = keyValue,
                    onClick = { recentsKeySheet() }, noteLine = keyNote, glyph = R.drawable.ic_recents))
                val swap = InkToggle(this, INK).apply {
                    preset(RecentsChoice.swapped(this@KompaktActivity))
                    onChange = { on ->
                        RecentsChoice.setSwapped(this@KompaktActivity, on)
                        keyNote.text = recentsKeySummary()
                    }
                }
                page.add(row(getString(R.string.recents_swap), control = swap, onClick = { swap.toggle() },
                    noteLine = swapNote, glyph = R.drawable.ic_swap))
                page.add(valueRow(getString(R.string.power_torch_row), powerTorchLabel(),
                    getString(R.string.power_torch_short), R.drawable.ic_torch) {
                    powerTorchSheet()
                })
                page.add(valueRow(getString(R.string.battery_section), "›",
                    getString(R.string.battery_short), R.drawable.ic_battery) {
                    select(PAGE_BATTERY)
                })
            }
            PAGE_ADVANCED -> {
                // Every setting here is a row: its name, one line on what it does, the info glyph, then its chips.
                page.add(section(getString(R.string.advanced_section)))
                page.add(settingRow(getString(R.string.fast_speed_section),
                    getString(R.string.fast_speed_short), R.drawable.ic_speed) { fastSpeedInfo() })
                page.add(fastSpeedSteps())
                page.add(fastNow())
                page.add(valueRow(getString(R.string.pattern_section),
                    Eink.PATTERNS[Prefs.pattern(this)] ?: "",
                    getString(R.string.pattern_short), R.drawable.ic_grain) {
                    patternSheet(onDismiss = { if (current == PAGE_ADVANCED) select(PAGE_ADVANCED) })
                })
                page.add(settingRow(getString(R.string.text_speed_section),
                    getString(R.string.text_speed_short), R.drawable.ic_notes) { textSpeedInfo() })
                page.add(textSpeedSteps())
                page.add(valueRow(getString(R.string.clean_section),
                    getString(CLEAN_LABELS.getValue(Prefs.cleanEvery(this))),
                    getString(R.string.clean_short), R.drawable.ic_clean) { cleanSheet() })
                page.add(valueRow(getString(R.string.frame_rate_row),
                    getString(R.string.frame_rate_fps, frameRateNow()),
                    getString(R.string.frame_rate_short), R.drawable.ic_timer) {
                    frameRateSheet()
                })
                page.add(valueRow(getString(R.string.diagnostics_section), "›",
                    getString(R.string.diagnostics_short), R.drawable.ic_bug) {
                    select(PAGE_DIAGNOSTICS)
                })
            }
            PAGE_BATTERY -> batteryPage().forEach { page.add(it) }
            TAB_SPEED -> backgroundPage(page)
            PAGE_FINGER -> fingerPage().forEach { page.add(it) }
            PAGE_APP_MODES -> {
                pinned = underlineTabs(listOf(getString(R.string.app_tab_master),
                    getString(R.string.app_tab_custom)), appSub) { i ->
                    appSub = i
                    select(PAGE_APP_MODES)
                }
                page.add(sectionWithInfo(getString(R.string.display_app_modes)) {
                    showSheet(sheetColumn(getString(R.string.display_app_modes),
                        getString(R.string.app_modes_note)))
                })
                page.add(toggleRow(
                    getString(R.string.per_app_enable),
                    Prefs.perAppEnabled(this),
                    getString(R.string.per_app_enable_note),
                    R.drawable.ic_apps,
                ) { on ->
                    Prefs.setPerAppEnabled(this, on)
                    if (!on) Eink.setMode(Prefs.mode(this))
                })
                // Names and icons load off the main thread once; opening every APK here on each
                // resume took over 5 s with many apps installed (input ANR).
                val apps = BackgroundGuard.launcherApps(this)
                if (AppLook.ready(apps, INK)) {
                    val custom = appSub == 1
                    val shown = apps.filter { Prefs.appChanged(this, it.packageName) == custom }
                    if (shown.isEmpty()) page.add(note(getString(
                        if (custom) R.string.app_custom_empty else R.string.app_master_empty)))
                    appRows(shown, { pkg -> appModeValue(pkg) }) { pkg, name, refresh ->
                        // An app that changes tab leaves this one when its sheet closes, not while it is open.
                        pickMode(pkg, name, refresh) {
                            if (current == PAGE_APP_MODES && appSub == (if (custom) 1 else 0) &&
                                Prefs.appChanged(this, pkg) != custom) select(PAGE_APP_MODES)
                        }
                    }.forEach { page.add(it) }
                } else {
                    page.add(note(getString(R.string.app_list_loading)))
                    AppLook.load(packageManager, apps, INK, { appIconBitmap(it) }) {
                        runOnUiThread { if (current == PAGE_APP_MODES && !isDestroyed) select(PAGE_APP_MODES) }
                    }
                }
            }
            TAB_OFFLINE -> {
                page.add(sectionWithInfo(getString(R.string.offline_section)) {
                    showSheet(sheetColumn(getString(R.string.offline_info_title),
                        getString(R.string.offline_info_note)))
                })
                page.add(lockedRow(getString(R.string.offline_modem), getString(R.string.offline_locked_note),
                    R.drawable.ic_sim))
                page.add(lockedRow(getString(R.string.offline_mic), getString(R.string.offline_locked_note),
                    R.drawable.ic_mic))
                page.add(offlineRow(OfflineExtras.Extra.WIFI, R.string.offline_wifi, R.string.offline_extra_note,
                    R.drawable.ic_wifi))
                page.add(offlineRow(OfflineExtras.Extra.BLUETOOTH, R.string.offline_bt, R.string.offline_extra_note,
                    R.drawable.ic_bluetooth))
                page.add(offlineRow(OfflineExtras.Extra.CAMERA, R.string.offline_camera, R.string.offline_camera_note,
                    R.drawable.ic_camera))
            }
            PAGE_DIAGNOSTICS -> {
                page.add(section(getString(R.string.diagnostics_section)))
                page.add(buttonRow(
                    getString(R.string.refresh_diagnostics) to { refreshDiagnostics() },
                ))
                // Which build each image is, since several features depend on
                // boot and vendor, and a report is only useful with the numbers.
                page.add(section(getString(R.string.diag_images)))
                page.add(factRow(getString(R.string.diag_system), systemBuild()))
                page.add(factRow(getString(R.string.diag_boot), bootBuild()))
                page.add(factRow(getString(R.string.diag_vendor), vendorBuild()))
                page.add(factRow(getString(R.string.diag_app), Builds.app(this) ?: "?"))
                val d = diag
                if (d == null) {
                    page.add(note(getString(R.string.diag_reading)))
                    refreshDiagnostics()
                } else {
                    // Sixteen driver values: one row, and the values in a sheet.
                    page.add(section(getString(R.string.diag_eink)))
                    page.add(valueRow(getString(R.string.diag_eink_values), "›") {
                        showSheet(sheetColumn(getString(R.string.diag_eink), "").also { column ->
                            d.eink.forEach { (n, v) -> column.addView(factRow(n, v)) }
                        })
                    })
                    page.add(section(getString(R.string.diag_calls)))
                    d.calls.forEach { (n, v) -> page.add(factRow(n, v)) }
                    page.add(section(getString(R.string.diag_leds)))
                    d.leds.forEach { (n, v) -> page.add(factRow(n, v)) }
                    page.add(section(getString(R.string.diag_google)))
                    page.add(note(d.google))
                }
            }
        }
        // A page's own tabs stay put above it; only what is under them turns a page.
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pinned?.let { column.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        column.addView(page, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        body.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** "KompaktOS 258, GApps". */
    private fun systemBuild(): String {
        val n = Builds.system()
        val base = if (n != null) getString(R.string.diag_ours_build, n) else getString(R.string.diag_ours)
        return Builds.edition()?.let { "$base, $it" } ?: base
    }

    /** "KompaktOS 258", or for a kernel from before the numbers, the day it was built. */
    private fun bootBuild(): String {
        if (!Ours.kernel()) return getString(R.string.diag_mudita)
        Builds.kernel()?.let { return getString(R.string.diag_ours_build, it) }
        return Builds.kernelDate()?.let { getString(R.string.diag_ours_built, it) }
            ?: getString(R.string.diag_ours)
    }

    private fun vendorBuild(): String = when {
        !Ours.vendor() -> getString(R.string.diag_mudita)
        Builds.vendor() != null -> getString(R.string.diag_ours_build, Builds.vendor())
        SleepImage.available() -> getString(R.string.diag_ours)
        else -> getString(R.string.diag_ours_older)
    }

    // --------------------------------------------------------------- offline

    /** A choice for the offline switch. Applied at once if the switch is engaged. */
    private fun offlineRow(extra: OfflineExtras.Extra, label: Int, note: Int, glyph: Int): View =
        toggleRow(getString(label), OfflineExtras.enabled(this, extra), getString(note), glyph) { on ->
            OfflineExtras.setEnabled(this, extra, on)
        }

    /** Scale (smallest width): the steps the tile cycles through, and a way back to the phone's own. */
    private fun scaleChoices(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.width_section)) {
            showSheet(sheetColumn(getString(R.string.width_section), getString(R.string.width_note)))
        })
        val now = Prefs.width(this)
        Width.ORDER.forEach { step ->
            page.add(choiceRow(step, getString(when (step) {
                Width.DEFAULT -> R.string.width_default
                "400" -> R.string.width_smaller
                else -> R.string.width_smallest
            }), step == now) {
                Prefs.setWidth(this, step)
                // The default clears the forced density, so the phone is back to its own whatever set one.
                if (step == Width.DEFAULT) Width.clear() else Width.apply(step)
                select(PAGE_LOOK)
            })
        }
    }

    private fun lookTitle(sub: String) = when (sub) {
        LOOK_FONT -> R.string.font_row
        LOOK_EMOJI -> R.string.emoji_row
        else -> R.string.width_section
    }


    /** Pushes per change in the fast modes, 11 to 5. Fewer: sooner, with more ghosting. */
    private fun fastSpeedSteps(): View {
        val keys = Eink.FAST_STEPS
        return StepSlider(this, keys.map { it.toString() },
            keys.indexOf(Prefs.fastSteps(this)).coerceAtLeast(0), INK, PAPER) { i ->
            Prefs.setFastSteps(this, keys[i])
            applySpeeds()
        }.apply { setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8)) }
    }

    /** Under the Fast steps: what the panel runs at now, since a cold panel lifts the low speeds. */
    private var fastNowView: TextView? = null

    private fun fastNow(): View = note("").also {
        it.visibility = View.GONE
        fastNowView = it
        showFastNow()
    }

    private fun showFastNow() {
        val v = fastNowView ?: return
        Sysfs.onIo {
            val now = Eink.fastNow() ?: return@onIo
            runOnUiThread {
                val n = now.first
                v.text = if (n != null) getString(R.string.fast_speed_now, n, now.second)
                         else getString(R.string.fast_speed_temp, now.second)
                v.visibility = View.VISIBLE
            }
        }
    }

    /** Pushes per change in Text and Quality, 46 to 28. Fewer: sooner, less clean. */
    private fun textSpeedSteps(): View {
        val keys = Eink.TEXT_STEPS.keys.toList()
        return StepSlider(this, keys.map { it.toString() },
            keys.indexOf(Prefs.textSteps(this)).coerceAtLeast(0), INK, PAPER) { i ->
            Prefs.setTextSteps(this, keys[i])
            applySpeeds()
        }.apply { setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8)) }
    }

    private val FAST_NOW_AFTER_MS = 3000L

    private fun applySpeeds() {
        Eink.setSpeeds(Prefs.fastSteps(this), Prefs.textSteps(this))
        Flash.show(applicationContext)  // as a mode change: flush what the old setting left
        // After the flush, which runs Fast at 7 for its black: the count the new speed gives.
        fastNowView?.postDelayed({ showFastNow() }, FAST_NOW_AFTER_MS)
    }

    /** How far the dithers lift dark greys. */
    // --------------------------------------------------------------- battery

    private fun batteryPage(): List<View> {
        val s = Battery.read()
        val out = ArrayList<View>()

        val unknown = getString(R.string.battery_unknown)
        val healthNeeds = {
            needsSheet(getString(R.string.battery_health_title),
                getString(R.string.battery_health_note), Needs.KERNEL)
        }
        out.add(sectionWithInfo(getString(R.string.battery_section)) { healthNeeds() })
        if (Ours.kernel()) {
            out.add(factRow(getString(R.string.battery_cycles),
                s.cycles?.takeIf { it >= 0 }?.toString() ?: unknown, getString(R.string.battery_cycles_short)))
            out.add(factRow(getString(R.string.battery_health),
                Battery.healthPercent(s)?.let { getString(R.string.battery_percent, it) } ?: unknown,
                getString(R.string.battery_health_short)))
            out.add(factRow(getString(R.string.battery_capacity),
                if (s.chargeFull != null && s.chargeFullDesign != null)
                    getString(R.string.battery_capacity_pair,
                        s.chargeFull / 1000, s.chargeFullDesign / 1000)
                else unknown, getString(R.string.battery_capacity_short)))
        } else {
            // The cycle count is the vendor HAL's and holds on either kernel; health
            // and capacity divide by Mudita's 294 mAh and would read about 1000%.
            out.add(factRow(getString(R.string.battery_cycles),
                s.cycles?.takeIf { it >= 0 }?.toString() ?: unknown, getString(R.string.battery_cycles_short)))
            out.add(blockedRow(getString(R.string.battery_health_title), Needs.KERNEL) {
                healthNeeds()
            })
        }
        out.add(factRow(getString(R.string.battery_first_use), s.firstUse ?: unknown,
            getString(R.string.battery_first_use_short)))

        // The write lands on either vendor. Only ours lets the HAL act on it: see
        // docs/Battery.md section 5 in KompaktDevice, the orphaned proc_battery_cmd type.
        val limitNeeds = {
            needsSheet(getString(R.string.battery_limit_section),
                getString(R.string.battery_limit_note), Needs.VENDOR)
        }
        if (!Ours.vendor()) {
            out.add(blockedRow(getString(R.string.battery_limit_section), Needs.VENDOR) {
                limitNeeds()
            })
        } else if (Battery.writable()) {
            out.add(settingRow(getString(R.string.battery_limit_section),
                getString(R.string.battery_limit_short)) { limitNeeds() })
            out.add(limitSteps(s.limit))
            out.add(factRow(getString(R.string.battery_now),
                when {
                    Battery.heldAtLimit(s) -> getString(R.string.battery_now_held)
                    s.status == "Charging" -> getString(R.string.battery_now_charging)
                    s.status == "Full" -> getString(R.string.battery_now_full)
                    else -> getString(R.string.battery_now_unplugged)
                }, getString(R.string.battery_now_short)))
            out.add(toggleRow(getString(R.string.battery_hysteresis), s.hysteresis,
                getString(R.string.battery_hysteresis_note)) { on ->
                Battery.setHysteresis(on)
            })
        } else {
            out.add(lockedRow(getString(R.string.battery_limit_unavailable)))
        }
        return out
    }

    private fun limitSteps(chosen: Int?): View = chipRow(
        Battery.LIMITS,
        chosen,
        { getString(R.string.battery_percent, it) },
    ) { step -> Battery.setLimit(step) }

    // ---------------------------------------------------------- sleep screen

    /** Opens Kompakt Sleep, where every sleep app is chosen; without it, the sleep app or a sheet. */
    private fun sleepAppSheet() {
        val now = SleepImage.app(this)
        val apps = SleepImage.candidates(this)
        if (SleepImage.OFFICIAL in apps) {
            sleepAppIntent(SleepImage.OFFICIAL)?.let { runCatching { startActivity(it) } }
            return
        }
        if (apps.size <= 1) {
            (now ?: apps.firstOrNull())?.let { pkg -> sleepAppIntent(pkg)?.let { runCatching { startActivity(it) } } }
            return
        }
        sheet(getString(R.string.sleep_row), getString(R.string.sleep_app_sheet_note),
            apps.map { pkg ->
                SheetItem(appLabel(pkg), "", pkg == now) {
                    Sysfs.onIo {
                        SleepImage.setApp(this, pkg)
                        runOnUiThread {
                            if (current == TAB_DISPLAY) select(TAB_DISPLAY)
                            sleepAppIntent(pkg)?.let { runCatching { startActivity(it) } }
                        }
                    }
                }
            })
    }

    private fun sleepAppIntent(pkg: String): Intent? = SleepImage.settingsIntent(this, pkg)

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (t: Throwable) {
        pkg
    }

    /** Needs our meink_loader and kernel; the node's own probe stands for the vendor. */
    private fun sleepNeeds() = needsSheet(getString(R.string.sleep_section),
        getString(R.string.sleep_note), Needs.BOTH, SleepImage.available())

    /** Switch, swipe modes, gestures, and direction while a scrolling mode is enabled. */
    private fun fingerPage(): List<View> {
        val out = ArrayList<View>()
        // The explanation lives behind the info glyph; the page is only controls.
        out.add(sectionWithInfo(getString(R.string.finger_section)) { fingerNeeds() })
        val on = FingerScroll.enabled(this)
        out.add(toggleRow(getString(R.string.finger_row), on, getString(R.string.finger_row_note)) { checked ->
            FingerScroll.setEnabled(this, checked)
            select(PAGE_FINGER)
        })
        if (!on) return out
        val modes = FingerScroll.cycle(this)
        out.add(section(getString(R.string.finger_swipe_section)))
        out.add(valueRow(getString(R.string.finger_cycle_row),
            resources.getQuantityString(R.plurals.finger_modes_count, modes.size, modes.size),
            getString(R.string.finger_cycle_short)) {
            fingerCycleSheet()
        })
        out.add(section(getString(R.string.finger_gestures_section)))
        out.add(gestureRow(R.string.finger_tap_row, R.string.finger_tap_short,
            FingerScroll.tapAction(this), Buttons.TAP) {
            FingerScroll.setTapAction(this, it)
        })
        out.add(gestureRow(R.string.finger_triple_row, R.string.finger_triple_short,
            FingerScroll.tripleAction(this), Buttons.TRIPLE) {
            FingerScroll.setTripleAction(this, it)
        })
        out.add(gestureRow(R.string.finger_hold_row, R.string.finger_hold_short,
            FingerScroll.holdAction(this), Buttons.HOLD) {
            FingerScroll.setHoldAction(this, it)
        })
        // Natural and Sideways steer scrolling and the D-pad; nothing else reads them.
        if ("swipe" in modes || "dpad" in modes) {
            out.add(section(getString(R.string.finger_scroll_section)))
            out.add(toggleRow(getString(R.string.finger_natural), FingerScroll.natural(this),
                getString(R.string.finger_natural_note)) {
                FingerScroll.setNatural(this, it)
            })
            out.add(toggleRow(getString(R.string.finger_horizontal), FingerScroll.horizontal(this),
                getString(R.string.finger_horizontal_note)) {
                FingerScroll.setHorizontal(this, it)
            })
        }
        return out
    }

    private fun gestureRow(title: Int, note: Int, action: String, button: Int, onPick: (String) -> Unit) =
        valueRow(getString(title), actionLabel(action, button), getString(note)) {
            pickAction(getString(title), action, button, onPick)
        }

    private fun styleLabel(style: String): String = getString(when (style) {
        "dpad" -> R.string.finger_dpad
        "brightness" -> R.string.finger_brightness
        "keys" -> R.string.finger_keys
        "off" -> R.string.finger_style_off
        else -> R.string.finger_swipe
    })

    /** Swipe modes sheet: drag to reorder, switch on or off; the first one on is the default. */
    private fun fingerCycleSheet() {
        val column = sheetColumn(getString(R.string.finger_cycle_row),
            getString(R.string.finger_cycle_note))
        val order = FingerScroll.order(this).toMutableList()
        val subs = HashMap<String, TextView>()
        fun relabel() {
            val home = FingerScroll.home(this)
            subs.forEach { (style, sub) ->
                sub.visibility = if (style == home) View.VISIBLE else View.GONE
            }
        }
        val rows = DragList(this) { from, to ->
            order.add(to, order.removeAt(from))
            FingerScroll.setOrder(this, order)
            relabel()
        }
        column.addView(rows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val dialog = showSheet(column)
        order.forEach { style ->
            val sub = TextView(this).apply {
                text = getString(R.string.finger_default_mode)
                textSize = 13f
                setTextColor(INK)
            }
            subs[style] = sub
            rows.addView(modeRow(style, sub) { on ->
                if (!FingerScroll.setInCycle(this, style, on)) {
                    Toast.makeText(this, R.string.finger_cycle_keep_one, Toast.LENGTH_SHORT).show()
                    // Reopened so the last switch shows on again.
                    dialog.setOnDismissListener(null)
                    dialog.dismiss()
                    fingerCycleSheet()
                } else relabel()
            })
        }
        relabel()
        dialog.setOnDismissListener {
            FingerScroll.goHome(this)
            if (current == PAGE_FINGER) select(PAGE_FINGER)
        }
    }

    /** A mode in the sheet: the drag handle, its name over "Default" when it is, its switch. */
    private fun modeRow(style: String, sub: TextView, onChange: (Boolean) -> Unit): View {
        val switch = InkToggle(this, INK).apply {
            preset(FingerScroll.isOn(this@KompaktActivity, style))
            this.onChange = onChange
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), dp(GUTTER), dp(8))
            minimumHeight = dp(ROW_HEIGHT)
            setOnClickListener { switch.toggle() }
        }
        row.addView(TextView(this).apply {
            text = "\u2261"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(INK)
            contentDescription = getString(R.string.finger_drag)
        }, LinearLayout.LayoutParams(dp(DragList.HANDLE_DP), WRAP_CONTENT))
        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lines.addView(titleView(styleLabel(style)))
        lines.addView(sub)
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(switch)
        return row
    }

    private fun unlockLabel(source: String, short: Boolean): String = getString(when (source) {
        UnlockRefresh.SLEEP -> if (short) R.string.unlock_short_sleep else R.string.unlock_from_sleep
        else -> if (short) R.string.unlock_short_lockscreen else R.string.unlock_from_lockscreen
    })

    private fun unlockRefreshValue(): String {
        val on = UnlockRefresh.SOURCES.filter { UnlockRefresh.enabled(this, it) }
        return when (on.size) {
            0 -> getString(R.string.unlock_refresh_off)
            UnlockRefresh.SOURCES.size -> getString(R.string.all)
            else -> on.joinToString(", ") { unlockLabel(it, short = true) }
        }
    }

    /** Which unlocks run the refresh: from the sleep screen (the AOD is one), from the lock screen, both or neither; off by default. */
    private fun unlockRefreshSheet() {
        val column = sheetColumn(getString(R.string.unlock_refresh_row),
            getString(R.string.unlock_refresh_note))
        val dialog = showSheet(column)
        UnlockRefresh.SOURCES.forEach { source ->
            column.addView(switchRow(unlockLabel(source, short = false),
                UnlockRefresh.enabled(this, source), { on ->
                    UnlockRefresh.setEnabled(this, source, on)
                }))
        }
        dialog.setOnDismissListener { if (current == TAB_DISPLAY) select(TAB_DISPLAY) }
    }

    /** What the stored divisor works out to in frames a second. */
    private fun frameRateNow(): Int {
        val divisor = android.os.SystemProperties.getInt(FPS_PROP, 1).coerceAtLeast(1)
        return Math.round((display?.refreshRate ?: 60f) / divisor)
    }

    private fun frameRateSheet() {
        val now = frameRateNow()
        sheet(getString(R.string.frame_rate_row), getString(R.string.frame_rate_note),
            listOf(60, 30, 15, 10).map { fps ->
                SheetItem(getString(R.string.frame_rate_fps, fps), "", fps == now) { setFrameRate(fps) }
            })
    }

    /** Every app reads the divisor as it starts, SystemUI included, so a change restarts the phone. */
    private fun setFrameRate(fps: Int) {
        val divisor = Math.round((display?.refreshRate ?: 60f) / fps).coerceAtLeast(1)
        try {
            android.os.SystemProperties.set(FPS_PROP, divisor.toString())
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "frame rate: cannot set $FPS_PROP (${t.javaClass.simpleName})")
            return
        }
        Sysfs.onIo { getSystemService(android.os.PowerManager::class.java)?.reboot(null) }
    }

    private fun emojiColour() = android.os.SystemProperties.get(EMOJI_PROP, "") == "color"

    // Read by the framework (PhoneWindowManager): which LED a long press of the power button switches.
    private fun powerTorch() = when (Settings.Global.getString(contentResolver, POWER_TORCH)) {
        "warm" -> "warm"
        "both" -> "both"
        else -> "cold"
    }

    private fun powerTorchLabel() = getString(when (powerTorch()) {
        "warm" -> R.string.power_torch_warm
        "both" -> R.string.power_torch_both
        else -> R.string.power_torch_cold
    })

    /**
     * What holding Recents opens: 1 quick settings (unset too), 3 Kompakt Control, anything else 2, the shade.
     * 0 is 1.3's quick settings switch turned off. The default must match 0193's.
     */
    private fun longPressTarget(): Int = when (Settings.Secure.getInt(contentResolver, RECENTS_LONG_PRESS_QS, 1)) {
        1 -> 1
        3 -> 3
        else -> 2
    }

    // The Recents key and swap rows' lines, kept so a change updates them without rebuilding the page.
    private var recentsKeyValue: TextView? = null
    private var recentsKeyNote: TextView? = null
    private var recentsSwapNote: TextView? = null

    private fun recentsValue() =
        getString(if (RecentsChoice.android(this)) R.string.recents_android else R.string.recents_value_kompakt)

    /** The swap row's note: what a tap opens once swapped. */
    private fun swapNote() = getString(when (longPressTarget()) {
        1 -> R.string.recents_swap_note_qs
        3 -> R.string.recents_swap_note_control
        else -> R.string.recents_swap_note_shade
    })

    /** The row's note: what the key's other gesture opens, tap or hold. */
    private fun recentsKeySummary(): String {
        val swapped = RecentsChoice.swapped(this)
        return getString(when (longPressTarget()) {
            1 -> if (swapped) R.string.recents_key_tap_qs else R.string.recents_key_hold_qs
            3 -> if (swapped) R.string.recents_key_tap_control else R.string.recents_key_hold_control
            else -> if (swapped) R.string.recents_key_tap_shade else R.string.recents_key_hold_shade
        })
    }

    private fun powerTorchSheet() {
        val now = powerTorch()
        val pick = { value: String ->
            Settings.Global.putString(contentResolver, POWER_TORCH, value)
            select(TAB_SETTINGS)
        }
        sheet(getString(R.string.power_torch_row), getString(R.string.power_torch_note), listOf(
            SheetItem(getString(R.string.power_torch_cold), "", now == "cold") { pick("cold") },
            SheetItem(getString(R.string.power_torch_warm), "", now == "warm") { pick("warm") },
            SheetItem(getString(R.string.power_torch_both), "", now == "both") { pick("both") },
        ))
    }

    /**
     * The Recents key's sheet: which Recents it opens and what its hold (its tap, once swapped) opens;
     * the why behind the info glyph. A tap saves at once. SystemUI reads the Recents choice as it
     * starts, so while the saved one is not the one running, Restart now shows under the list.
     * Hold: 1 quick settings, 2 the shade, 3 Kompakt Control (0193, 0196).
     */
    private fun recentsKeySheet() {
        val title = getString(R.string.recents_key_row)
        val column = sheetColumn(title, "") {
            showSheet(sheetColumn(title, getString(R.string.recents_note)))
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Restart now sits under the list, so it stays on screen however tall the list is.
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            val android = RecentsChoice.android(this)
            val hold = longPressTarget()
            body.removeAllViews()
            body.addView(section(getString(R.string.finger_act_recents)))
            listOf(false to R.string.recents_kompakt, true to R.string.recents_android).forEach { (value, label) ->
                body.addView(choiceRow(getString(label), "", android == value) {
                    RecentsChoice.set(this, value)
                    recentsKeyValue?.text = recentsValue()
                    fill()
                })
            }
            body.addView(section(getString(
                if (RecentsChoice.swapped(this)) R.string.recents_key_tap else R.string.recents_key_hold)))
            listOf(2 to R.string.long_press_shade, 1 to R.string.long_press_qs,
                3 to R.string.finger_act_controls).forEach { (value, label) ->
                body.addView(choiceRow(getString(label), "", hold == value) {
                    Settings.Secure.putInt(contentResolver, RECENTS_LONG_PRESS_QS, value)
                    recentsKeyNote?.text = recentsKeySummary()
                    recentsSwapNote?.text = swapNote()
                    fill()
                })
            }
            buttons.removeAllViews()
            if (RecentsChoice.restartPending(this)) {
                buttons.addView(buttonRow(getString(R.string.restart_now) to { RecentsChoice.restart(this) }))
            }
        }
        fill()
        column.addView(body)
        (column.tag as? LinearLayout)?.addView(buttons) ?: column.addView(buttons)
        showSheet(column)
    }

    private fun emojiChoices(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.emoji_row)) {
            showSheet(sheetColumn(getString(R.string.emoji_row), getString(R.string.emoji_note)))
        })
        val colour = emojiColour()
        page.add(choiceRow(getString(R.string.emoji_mono), "", !colour) { setEmoji(false) })
        page.add(choiceRow(getString(R.string.emoji_colour), "", colour) { setEmoji(true) })
    }

    /** Fonts load once at boot, so a change restarts the phone. */
    private fun setEmoji(colour: Boolean) {
        if (colour == emojiColour()) return
        try {
            android.os.SystemProperties.set(EMOJI_PROP, if (colour) "color" else "mono")
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "emoji: cannot set $EMOJI_PROP (${t.javaClass.simpleName})")
            return
        }
        Sysfs.onIo { getSystemService(android.os.PowerManager::class.java)?.reboot(null) }
    }

    private fun script(): String = android.icu.util.ULocale.addLikelySubtags(
        android.icu.util.ULocale.forLocale(resources.configuration.locales[0])).script

    private fun fonts(): List<String> = if (script() == "Latn") FONTS else FONTS - "google-sans"

    private fun font() = android.os.SystemProperties.get(FONT_PROP, "")
        .takeIf { it in fonts() } ?: fonts()[0]

    /** Each choice in its own face, from its file: the named families already follow the pick. */
    private fun fontPreview(font: String): android.graphics.Typeface? {
        val file = when (font) {
            "roboto" -> "/system/fonts/Roboto-Regular.ttf"
            "manrope" -> "/system/fonts/KompaktManrope-Regular.ttf"
            "google-sans" -> "/product/fonts/GoogleSansFlex-Regular.ttf"
            "serif" -> "/system/fonts/KompaktNotoSerif-Regular.ttf"
            "source-serif" -> "/system/fonts/KompaktSourceSerif-Regular.ttf"
            "lato" -> "/system/fonts/Lato-Regular.ttf"
            "jetbrains-mono" -> "/system/fonts/JetBrainsMono-Regular.ttf"
            else -> return null
        }
        return try {
            android.graphics.Typeface.Builder(java.io.File(file))
                .setFontVariationSettings("'wght' 400").build()
        } catch (t: Throwable) {
            null
        }
    }

    private fun fontLabel(font: String) = getString(when (font) {
        "jetbrains-mono" -> R.string.font_jetbrains_mono
        "lato" -> R.string.font_lato
        "source-serif" -> R.string.font_source_serif
        "roboto" -> R.string.font_roboto
        "manrope" -> R.string.font_manrope
        "serif" -> R.string.font_serif
        else -> R.string.font_google_sans
    })

    private fun fontChoices(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.font_row)) {
            showSheet(sheetColumn(getString(R.string.font_row), getString(R.string.font_note)))
        })
        val current = font()
        fonts().forEach { f ->
            page.add(choiceRow(fontLabel(f), "", f == current, fontPreview(f)) { setFont(f) })
        }
    }

    /** Fonts load once at boot, so a change restarts the phone. */
    private fun setFont(font: String) {
        if (font == font()) return
        try {
            android.os.SystemProperties.set(FONT_PROP, font)
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "font: cannot set $FONT_PROP (${t.javaClass.simpleName})")
            return
        }
        Sysfs.onIo { getSystemService(android.os.PowerManager::class.java)?.reboot(null) }
    }

    /** The name Key Mapper shows for the key a gesture sends. */
    private fun keyName(button: Int) = getString(when (button) {
        Buttons.TAP -> R.string.finger_key_red
        Buttons.TRIPLE -> R.string.finger_key_yellow
        else -> R.string.finger_key_green
    })

    private fun actionLabel(action: String, button: Int): String = when {
        action == "key" -> getString(R.string.finger_act_key_named, keyName(button))
        else -> getString(when (action) {
            "enter" -> R.string.finger_act_enter
            "recents" -> R.string.finger_act_recents
            "controls" -> R.string.finger_act_controls
            "refresh" -> R.string.finger_act_refresh
            "shade" -> R.string.finger_act_shade
            "qs" -> R.string.finger_act_qs
            "light" -> R.string.finger_act_light
            "torch_warm" -> R.string.finger_act_torch_warm
            "torch_cold" -> R.string.finger_act_torch_cold
            "torch_both" -> R.string.finger_act_torch_both
            "orient" -> R.string.finger_act_orient
            "mode" -> R.string.finger_act_mode
            else -> R.string.finger_act_off
        })
    }

    /** One sheet for any gesture: every action, the current one marked. */
    private fun pickAction(title: String, current: String, button: Int, onPick: (String) -> Unit) =
        sheet(title, "", FingerScroll.ACTIONS.map { action ->
            SheetItem(actionLabel(action, button), "", action == current) {
                onPick(action)
                select(PAGE_FINGER)
            }
        })

    /** The ini that starts the HAL's navigation loop comes with our vendor; its probe is that file. */
    private fun fingerNeeds() = needsSheet(getString(R.string.finger_section),
        getString(R.string.finger_note), Needs.VENDOR, FingerScroll.available())

    private fun boosterInfo() =
        showSheet(sheetColumn(getString(R.string.volume_booster), getString(R.string.volume_booster_note)))

    // Without the parameter (a boot older than 0073) the file cannot test the vendor: vendor 365 opens it.
    private fun boosterNeeds() = needsSheet(getString(R.string.volume_booster),
        getString(R.string.volume_booster_note), Needs.BOTH,
        vendorOk = if (SpeakerAmp.kernelOk()) SpeakerAmp.available() else (Builds.vendor() ?: 0L) >= 365L,
        kernelOk = SpeakerAmp.kernelOk())

    private fun fastSpeedInfo() = resetSheet(getString(R.string.fast_speed_section),
        getString(R.string.fast_speed_note)) {
        Prefs.setFastSteps(this, Eink.STOCK_FAST)
        applySpeeds()
    }

    private fun textSpeedInfo() = resetSheet(getString(R.string.text_speed_section),
        getString(R.string.text_speed_note)) {
        Prefs.setTextSteps(this, Eink.STOCK_TEXT)
        applySpeeds()
    }

    /** One choice per row, then Reset to default; the page is redrawn when the sheet closes. */
    private fun pickSheet(title: String, note: String, items: List<SheetItem>, onReset: () -> Unit) {
        val column = sheetColumn(title, note)
        val dialog = showSheet(column)
        items.forEach { item ->
            column.addView(choiceRow(item.label, item.sub, item.selected) {
                item.action()
                dialog.dismiss()
            })
        }
        column.addView(buttonRow(getString(R.string.reset_default) to {
            onReset()
            dialog.dismiss()
        }))
        dialog.setOnDismissListener { if (current == PAGE_ADVANCED) select(PAGE_ADVANCED) }
    }

    private fun setCleanEvery(n: Int) {
        Prefs.setCleanEvery(this, n)
        Eink.setCleanEvery(n)
    }

    private fun cleanSheet() {
        val now = Prefs.cleanEvery(this)
        pickSheet(getString(R.string.clean_section), getString(R.string.clean_note),
            Eink.CLEAN_STEPS.map { n ->
                SheetItem(getString(CLEAN_LABELS.getValue(n)), getString(CLEAN_NOTES.getValue(n)), n == now) {
                    setCleanEvery(n)
                }
            }) { setCleanEvery(Eink.CLEAN_STOCK) }
    }

    /** A setting's sheet: what it does, and a way back to its default. The page redraws with it. */
    private fun resetSheet(title: String, note: String, onReset: () -> Unit) {
        val column = sheetColumn(title, note)
        lateinit var dialog: android.app.Dialog
        column.addView(buttonRow(getString(R.string.reset_default) to {
            onReset()
            dialog.dismiss()
            select(current)
        }))
        dialog = showSheet(column)
    }

    // ----------------------------------------------------------- front light

    private var luxWatch: android.hardware.SensorEventListener? = null

    /** The auto brightness curve: a front light number per kind of light, and what the sensor sees now. */
    private fun lightCurvePage(): List<View> {
        val out = ArrayList<View>()
        // The note, the curve as a graph and Reset to default live in the info sheet; Reset forgets what the slider taught.
        out.add(sectionWithInfo(getString(R.string.light_curve_row)) {
            val column = sheetColumn(getString(R.string.light_curve_row),
                getString(R.string.light_curve_note))
            lateinit var dialog: android.app.Dialog
            val (lux, steps) = LightCurve.points(this)
            column.addView(LightGraph(this, lux, steps, INK, PAPER).apply {
                setPadding(dp(GUTTER), dp(8), dp(GUTTER), dp(8))
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(160)))
            column.addView(buttonRow(getString(R.string.reset_default) to {
                LightCurve.reset(this)
                dialog.dismiss()
                select(PAGE_LIGHT_CURVE)
            }))
            dialog = showSheet(column)
        })
        val now = note(getString(R.string.diag_reading))
        out.add(now)
        // What the slider has taught it: the light at each point; a tap sets the point by hand.
        val (x, y) = LightCurve.points(this)
        x.indices.forEach { i ->
            val shown = valueView(LightCurve.label(this, y[i].roundToInt()))
            out.add(valueRow(getString(R.string.light_curve_lux, x[i].roundToInt()), shown) {
                editLightPoint(i, x[i].roundToInt(), shown)
            })
        }
        watchLux { value ->
            now.text = getString(R.string.light_curve_now, value,
                LightCurve.label(this, LightCurve.at(this, value.toFloat())))
        }
        return out
    }

    /** A sheet that sets one point of the curve: a slider, its number shown as the page shows it, kept when let go. */
    private fun editLightPoint(index: Int, lux: Int, shown: TextView) {
        val (x, y) = LightCurve.points(this)
        if (index !in y.indices) return
        val column = sheetColumn(getString(R.string.light_curve_lux, lux),
            getString(R.string.light_curve_edit_note))
        val label = valueView(LightCurve.label(this, y[index].roundToInt())).apply {
            textSize = 20f
            gravity = Gravity.CENTER
        }
        val slider = LightSlider(this, y[index].roundToInt(), INK, PAPER,
            onMove = { step -> label.text = LightCurve.label(this, step) },
            onPick = { step ->
                LightCurve.set(this, index, step)
                shown.text = LightCurve.label(this, step)
                // Raising the last point puts an Off point past it: the page gains a row.
                if (LightCurve.points(this).first.size != x.size) select(PAGE_LIGHT_CURVE)
            })
        // One row: − on the left, the number in the middle, + on the right; plain glyphs, one number a tap.
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(GUTTER), dp(8), dp(GUTTER), 0)
        }
        fun stepGlyph(glyph: String, delta: Int) = TextView(this).apply {
            text = glyph
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(INK)
            setTypeface(Typeface.DEFAULT_BOLD)
            setOnClickListener { slider.step(delta) }
        }
        controls.addView(stepGlyph("−", -1), LinearLayout.LayoutParams(dp(ROW_HEIGHT), dp(ROW_HEIGHT)))
        controls.addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        controls.addView(stepGlyph("+", 1), LinearLayout.LayoutParams(dp(ROW_HEIGHT), dp(ROW_HEIGHT)))
        column.addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(slider.apply { setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(8)) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        showSheet(column)
    }

    /** Follows the light sensor while a page shows its reading; select and onPause stop it. */
    private fun watchLux(onLux: (Int) -> Unit) {
        unwatchLux()
        val sm = getSystemService(android.hardware.SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT) ?: return
        val watch = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                onLux(e.values[0].toInt())
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, accuracy: Int) {}
        }
        sm.registerListener(watch, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL)
        luxWatch = watch
    }

    private fun unwatchLux() {
        luxWatch?.let {
            getSystemService(android.hardware.SensorManager::class.java)?.unregisterListener(it)
        }
        luxWatch = null
    }

    // -------------------------------------------------------------- SpeedGuard

    /** SpeedGuard: the two rules, the Never close list, and the apps held closed. */
    private fun backgroundPage(page: PagedColumn) {
        // Already running with the service; this only covers the page being opened before it.
        BackgroundGuard.start(this)
        pinned = underlineTabs(listOf(getString(R.string.bg_tab_rules), getString(R.string.bg_tab_never),
            getString(R.string.bg_tab_closed)), bgSub) { i ->
            bgSub = i
            select(TAB_SPEED)
        }
        when (bgSub) {
            0 -> bgRules(page)
            1 -> bgNever(page)
            else -> bgClosed(page)
        }
    }

    private fun bgInfo(title: Int, text: Int) =
        showSheet(sheetColumn(getString(title), getString(text)))

    private fun bgRules(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.bg_section)) { bgInfo(R.string.bg_section, R.string.bg_note) })
        page.add(toggleRow(getString(R.string.bg_clean), BackgroundGuard.cleanEnabled(this),
            getString(R.string.bg_clean_note), R.drawable.ic_sleep) { on ->
            BackgroundGuard.setCleanEnabled(this, on)
        })
        page.add(toggleRow(getString(R.string.bg_keep), BackgroundGuard.keepEnabled(this),
            getString(R.string.bg_keep_note), R.drawable.ic_clean) { on ->
            BackgroundGuard.setKeepEnabled(this, on)
        })
        val m = BackgroundGuard.memory(this)
        page.add(sectionWithInfo(getString(R.string.bg_mem_section)) {
            bgInfo(R.string.bg_mem_section, R.string.bg_mem_note)
        })
        val last = BackgroundGuard.lastClean(this)
        page.add(if (last != null)
                     factRow(getString(R.string.bg_last), mb(last.freedMb),
                         getString(R.string.bg_last_note, ago(last.time), last.closed))
                 else factRow(getString(R.string.bg_last), "–", getString(R.string.bg_last_none)))
        page.add(factRow(getString(R.string.bg_mem_used), getString(R.string.bg_mem_of,
            mb(m.total - m.available), mb(m.total)), getString(R.string.bg_mem_used_short)))
        page.add(factRow(getString(R.string.bg_mem_available), mb(m.available),
            getString(R.string.bg_mem_available_short)))
        if (m.swapTotal > 0) {
            page.add(factRow(getString(R.string.bg_mem_swap), getString(R.string.bg_mem_of,
                mb(m.swapUsed), mb(m.swapTotal)), getString(R.string.bg_mem_swap_short)))
        }
        page.add(valueRow(getString(R.string.bg_mem_apps), m.apps.toString(), getString(R.string.bg_mem_apps_short)) {
            runCatching { startActivity(runningServices()) }
        })
    }

    /** Megabytes as people read them: MB below a gigabyte, GB with one decimal above. */
    private fun mb(value: Int): String =
        if (value < 1000) getString(R.string.bg_mb, value) else getString(R.string.bg_gb, value / 1024f)

    private fun ago(time: Long): String = android.text.format.DateUtils.getRelativeTimeSpanString(
        time, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()

    /** Every app with an icon, a check box each; the ones kept anyway come first, say why and cannot be unchecked. */
    private fun bgNever(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.bg_tab_never)) {
            bgInfo(R.string.bg_tab_never, R.string.bg_never_note)
        })
        val never = BackgroundGuard.neverClose(this)
        val infos = BackgroundGuard.launcherApps(this)
        if (!bgLooksReady(page, infos, 1)) return
        val always = BackgroundGuard.alwaysKept(this, infos)
        val apps = infos.mapNotNull { info -> AppLook.get(info, INK)?.let { info to it } }
            .sortedWith(compareBy({ it.first.packageName !in always }, { it.first.packageName !in never },
                { it.second.label.lowercase() }))
        apps.forEach { (info, look) ->
            val name = look.label
            val pkg = info.packageName
            val why = always[pkg]
            val mark = CheckMark(this, INK, PAPER).apply { checked = why != null || pkg in never }
            // The mark changes in place: rebuilding the page would throw the list back to the top.
            page.add(row(name, why?.let { getString(R.string.bg_always, getString(bgWhy(it))) }, mark, {
                if (why == null) {
                    mark.checked = !mark.checked
                    BackgroundGuard.setNeverClose(this, pkg, mark.checked)
                }
            }, lookIcon(look)))
        }
    }

    /** Names and icons for a SpeedGuard list load off the main thread, as on the per-app pages; false while loading. */
    private fun bgLooksReady(page: PagedColumn, apps: List<android.content.pm.ApplicationInfo>, sub: Int): Boolean {
        if (AppLook.ready(apps, INK)) return true
        page.add(note(getString(R.string.app_list_loading)))
        AppLook.load(packageManager, apps, INK, { appIconBitmap(it) }) {
            runOnUiThread { if (current == TAB_SPEED && bgSub == sub && !isDestroyed) select(TAB_SPEED) }
        }
        return false
    }

    private fun lookIcon(look: AppLook.Look) = android.graphics.drawable.BitmapDrawable(resources, look.icon)

    private fun bgWhy(why: BackgroundGuard.Why): Int = when (why) {
        BackgroundGuard.Why.SYSTEM -> R.string.bg_why_system
        BackgroundGuard.Why.KOMPAKT -> R.string.bg_why_kompakt
        BackgroundGuard.Why.KEYBOARD -> R.string.bg_why_keyboard
        BackgroundGuard.Why.HOME -> R.string.bg_why_home
        BackgroundGuard.Why.DIALER -> R.string.bg_why_dialer
        BackgroundGuard.Why.SMS -> R.string.bg_why_sms
        BackgroundGuard.Why.CONTACTS -> R.string.bg_why_contacts
        BackgroundGuard.Why.CLOCK -> R.string.bg_why_clock
        BackgroundGuard.Why.ASSISTANT -> R.string.bg_why_assistant
        BackgroundGuard.Why.WALLPAPER -> R.string.bg_why_wallpaper
        BackgroundGuard.Why.AUTOFILL -> R.string.bg_why_autofill
        BackgroundGuard.Why.LISTENER -> R.string.bg_why_listener
        BackgroundGuard.Why.ACCESSIBILITY -> R.string.bg_why_accessibility
        BackgroundGuard.Why.ADMIN -> R.string.bg_why_admin
        BackgroundGuard.Why.WATCH -> R.string.bg_why_watch
        BackgroundGuard.Why.SLEEP -> R.string.bg_why_sleep
        BackgroundGuard.Why.WIDGET -> R.string.bg_why_widget
        BackgroundGuard.Why.BATTERY -> R.string.bg_why_battery
    }

    /** The apps SpeedGuard closed that have not run since; one Keep closed holds offers Release. */
    private fun bgClosed(page: PagedColumn) {
        page.add(sectionWithInfo(getString(R.string.bg_tab_closed)) {
            bgInfo(R.string.bg_tab_closed, R.string.bg_closed_note)
        })
        val pm = packageManager
        val closed = BackgroundGuard.closedNow(this)
        if (closed.isEmpty()) {
            page.add(note(getString(R.string.bg_closed_none)))
            return
        }
        val infos = closed.mapNotNull { c ->
            try {
                pm.getApplicationInfo(c.pkg, 0)
            } catch (e: Exception) {
                null
            }
        }.associateBy { it.packageName }
        if (!bgLooksReady(page, infos.values.toList(), 2)) return
        closed.forEach { c ->
            val info = infos[c.pkg] ?: return@forEach
            val look = AppLook.get(info, INK)
            val name = look?.label ?: c.pkg
            val icon = look?.let { lookIcon(it) }
            val why = getString(if (c.why == BackgroundGuard.WHY_MEMORY) R.string.bg_closed_memory
                                else R.string.bg_closed_sleep)
            var text = getString(R.string.bg_closed_row, ago(c.time), why)
            if (c.again) text = getString(R.string.bg_closed_row, text, getString(R.string.bg_closed_again))
            val launch = pm.getLaunchIntentForPackage(c.pkg)
            val open = { launch?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Unit }
            if (!c.held) {
                page.add(row(name, text, chevron(), open, icon))
                return@forEach
            }
            text = getString(R.string.bg_closed_row, text, getString(R.string.bg_closed_held))
            page.add(row(name, text, chevron(), {
                val column = sheetColumn(name, getString(R.string.bg_release_note))
                val dialog = showSheet(column)
                column.addView(buttonRow(
                    getString(R.string.bg_open) to {
                        dialog.dismiss()
                        open()
                    },
                    getString(R.string.bg_release) to {
                        dialog.dismiss()
                        BackgroundGuard.release(this, c.pkg) {
                            runOnUiThread { if (current == TAB_SPEED && !isDestroyed) select(TAB_SPEED) }
                        }
                    },
                ))
            }, icon))
        }
    }

    // --------------------------------------------------------------- per app

    /** A row per launchable app, showing the value it will get: its e-ink mode, invert or light colour. */
    private fun appRows(
        apps: List<android.content.pm.ApplicationInfo>,
        valueOf: (String) -> String,
        onPick: (String, String, () -> Unit) -> Unit,
    ): List<View> = apps
        .mapNotNull { app -> AppLook.get(app, INK)?.let { app to it } }
        .sortedBy { it.second.label.lowercase() }
        .map { (app, look) ->
            val pkg = app.packageName
            val name = look.label
            // The row updates itself: rebuilding the page would throw the list back to the top.
            val mode = noteView(valueOf(pkg))
            row(name, null, null, { onPick(pkg, name) { mode.text = valueOf(pkg) } },
                android.graphics.drawable.BitmapDrawable(resources, look.icon), mode)
        }


    /** Mode chooser for one package; invert lives here, last, because it is not a panel mode. */
    private fun pickMode(pkg: String, name: String, refresh: () -> Unit, onClose: () -> Unit = {}) {
        // The heading says which mode is on, the way the Display heading does --
        // the circles are icons, so without it the sheet never names the choice.
        val heading = sheetLabel(
            getString(R.string.app_mode_title, name, Eink.label(Prefs.appMode(this, pkg))))
        val column = sheetColumnOf(heading, onInfo = { einkInfo(Eink.APP_ORDER) })
        lateinit var dialog: android.app.Dialog
        // Follow master mode first, with the modes: it is the choice of no mode of its own.
        val follow = FrameLayout(this)
        fun drawFollow() {
            follow.removeAllViews()
            follow.addView(choiceRow(getString(R.string.per_app_default), "",
                !Prefs.appModeIsOwn(this, pkg)) {
                Prefs.setAppMode(this, pkg, null)
                refresh()
                dialog.dismiss()
            })
        }
        // The circles are redrawn in place when one is tapped, so the sheet stays up.
        val holder = FrameLayout(this)
        // The pattern row, only while the app's mode has dots to place.
        val pattern = FrameLayout(this)
        fun drawPattern() {
            pattern.removeAllViews()
            if (!Ours.vendor() || !Eink.dithers(Prefs.appMode(this, pkg))) return
            val own = Prefs.appPatternOwn(this, pkg)
            pattern.addView(valueRow(getString(R.string.pattern_section),
                own?.let { Eink.PATTERNS[it] } ?: getString(R.string.app_pattern_default)) {
                pickPattern(pkg) { drawPattern() }
            })
        }
        fun drawCircles() {
            holder.removeAllViews()
            holder.addView(modeCircles(Eink.APP_ORDER, Prefs.appMode(this, pkg)) { key ->
                Prefs.setAppMode(this, pkg, key)
                heading.text = getString(R.string.app_mode_title,
                    name, Eink.label(key)).uppercase()
                refresh()
                drawCircles()
                drawFollow()
                drawPattern()
            })
        }
        drawFollow()
        column.addView(follow)
        drawCircles()
        column.addView(holder)
        drawPattern()
        column.addView(pattern)
        // A rule between the e-ink choices and invert, which is not one of them.
        column.addView(View(this).apply { setBackgroundColor(INK) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(dp(GUTTER), dp(8), dp(GUTTER), dp(8)) })
        column.addView(switchRow(getString(R.string.app_invert_row),
            AppInvert.wanted(this, pkg), { on ->
                AppInvert.setWanted(this, pkg, on)
                refresh()
            }))
        column.addView(switchRow(getString(R.string.app_ink_row),
            AppInk.wanted(this, pkg), { on ->
                AppInk.setWanted(this, pkg, on)
                refresh()
            }))
        dialog = showSheet(column)
        dialog.setOnDismissListener { onClose() }
    }

    /** What one app's row reads: its mode, whether it is flipped and whether it is in ink. */
    private fun appModeValue(pkg: String): String {
        var value = Eink.label(Prefs.appMode(this, pkg))
        if (AppInvert.wanted(this, pkg)) value = getString(R.string.app_mode_inverted, value)
        if (AppInk.wanted(this, pkg)) value = getString(R.string.app_mode_ink, value)
        return value
    }

    // ----------------------------------------------------------- diagnostics

    /** Read every node we drive, and say whether it is writable. */
    private fun refreshDiagnostics() {
        Sysfs.onIo {
            val eink = ArrayList<Pair<String, String>>()
            eink.add("mode pref" to Prefs.mode(this))
            // Every node setMode writes, so a dial can be checked against the panel.
            for (n in listOf("manual_mode", "waveform_mode", "pixelbits", "refresh_mode",
                    "timings_mode", "contrast", "gamma", "brightness",
                    "dither_type", "dither_colors", "dither_param",
                    "fps_limit", "eink_temperature", "temperature_offset", "power",
                    "refresh_time")) {
                val v = Sysfs.read("/sys/einkinfo/$n")?.trim() ?: "?"
                eink.add(n to
                    if (File("/sys/einkinfo/$n").canWrite()) v
                    else getString(R.string.diag_read_only, v))
            }
            val leds = listOf("red", "green", "blue").map { c ->
                val b = Sysfs.read("/sys/class/leds/$c/brightness")?.trim() ?: "?"
                val max = Sysfs.read("/sys/class/leds/$c/max_brightness")?.trim() ?: "?"
                val trig = Sysfs.read("/sys/class/leds/$c/trigger")
                    ?.let { t -> Regex("\\[(\\w+)]").find(t)?.groupValues?.get(1) } ?: "?"
                val v = "$b / $max  $trig"
                c to if (File("/sys/class/leds/$c/brightness").canWrite()) v
                     else getString(R.string.diag_read_only, v)
            }
            val snapshot = Diag(eink, leds, Ims.diagnose(this), gsfLines())
            handler.post {
                diag = snapshot
                if (current == PAGE_DIAGNOSTICS) select(PAGE_DIAGNOSTICS)
            }
        }
    }

    /** The GSF check-in id in decimal, for google.com/android/uncertified; the reason when missing. */
    private fun gsfLines(): String {
        val r = GsfId.read(this)
        return if (r.decimal != null) "  android_id = ${r.decimal}\n" else "  android_id: ${r.why}\n"
    }

    companion object {
        /** Which tab to open on: [TAB_NAME_SPEED], or [TAB_NAME_SLEEP] for the sleep screen's sheet. */
        const val EXTRA_TAB = "com.kompakt.service.extra.TAB"
        const val TAB_NAME_SPEED = "speed"
        const val TAB_NAME_SLEEP = "sleep"

        private val CLEAN_LABELS = mapOf(6 to R.string.clean_most, 12 to R.string.clean_more,
            24 to R.string.clean_normal, 48 to R.string.clean_less)
        private val CLEAN_NOTES = mapOf(6 to R.string.clean_most_note, 12 to R.string.clean_more_note,
            24 to R.string.clean_normal_note, 48 to R.string.clean_less_note)

        private const val TAB_DISPLAY = 0
        private const val TAB_OFFLINE = 1
        private const val TAB_SPEED = 2
        private const val LOOK_FONT = "font"
        private const val LOOK_EMOJI = "emoji"
        private const val LOOK_SCALE = "scale"
        private const val TAB_SETTINGS = 3

        /** Pages one level below a tab; Back walks up through parentOf. */
        private const val PAGE_DIAGNOSTICS = 4
        private const val PAGE_APP_MODES = 5
        private const val PAGE_BATTERY = 6
        private const val PAGE_FINGER = 8
        private const val PAGE_ADVANCED = 9
        private const val PAGE_LIGHT_CURVE = 10
        private const val PAGE_LOOK = 11
    }
}

/** One layer of an adaptive icon, drawn as a launcher draws it: grown by the extra inset and cut to the icon mask. */
class IconLayer(layer: android.graphics.drawable.Drawable) : android.graphics.drawable.InsetDrawable(
    layer, -android.graphics.drawable.AdaptiveIconDrawable.getExtraInsetFraction()) {
    private val mask = android.graphics.drawable.AdaptiveIconDrawable(
        android.graphics.drawable.ColorDrawable(Color.BLACK), null)
    override fun draw(canvas: android.graphics.Canvas) {
        mask.bounds = bounds
        val saved = canvas.save()
        canvas.clipPath(mask.iconMask)
        super.draw(canvas)
        canvas.restoreToCount(saved)
    }
}

/** As tall as it is wide, with its icon at two fifths of that: a mode circle. */
class SquareCell(context: Context) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = MeasureSpec.getSize(widthMeasureSpec)
        val inset = side * 3 / 10
        getChildAt(0)?.setPadding(inset, inset, inset, inset)
        val exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
        super.onMeasure(exact, exact)
    }
}

/** A column that moves a page at a time and never splits a row. */
class PagedColumn(context: Context) : ScrollView(context) {

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    private var starts: List<Int> = listOf(0)
    private var page = 0
    private var downY = 0f

    /** How far a finger must travel before it counts as a page turn. */
    private val slop = 24 * context.resources.displayMetrics.density

    /** Reports (page, total), both one-based, whenever either changes. */
    var onPageChanged: ((Int, Int) -> Unit)? = null

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = true
        addView(column, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun add(v: View) {
        column.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        recompute()
    }

    /** Where each page begins, in scroll coordinates. */
    private fun recompute() {
        val viewport = height - paddingTop - paddingBottom
        if (viewport <= 0) return
        val out = ArrayList<Int>()
        out.add(0)
        var pageTop = 0
        for (i in 0 until column.childCount) {
            val c = column.getChildAt(i)
            if (c.visibility == View.GONE) continue
            if (c.bottom - pageTop > viewport && c.top > pageTop) {
                pageTop = c.top
                out.add(pageTop)
            }
        }
        starts = out
        if (page >= starts.size) page = starts.size - 1
        onPageChanged?.invoke(page + 1, starts.size)
    }

    /** Let children have taps; take the gesture the moment it becomes a drag. */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.y
                return false
            }
            MotionEvent.ACTION_MOVE ->
                return abs(ev.y - downY) > slop
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = ev.y
            MotionEvent.ACTION_UP -> {
                val dy = ev.y - downY
                if (abs(dy) > slop) {
                    // Dragging up reveals what is below, so it goes forward.
                    if (dy < 0) next() else prev()
                }
            }
        }
        return true
    }

    fun next() = go(page + 1)

    fun prev() = go(page - 1)

    private fun go(target: Int) {
        val clamped = target.coerceIn(0, starts.size - 1)
        if (clamped == page) return
        page = clamped
        // scrollTo, never smoothScrollTo: the animation would be the partial refresh storm this whole class exists to.
        scrollTo(0, starts[page])
        onPageChanged?.invoke(page + 1, starts.size)
    }
}

/** A column whose rows reorder by dragging from the left-edge handle. */
class DragList(context: Context,
               private val onMove: (from: Int, to: Int) -> Unit) : LinearLayout(context) {
    companion object {
        const val HANDLE_DP = 48
    }

    private val handle = HANDLE_DP * context.resources.displayMetrics.density
    private var held: View? = null

    init {
        orientation = VERTICAL
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_DOWN || ev.x > handle) return false
        val row = rowAt(ev.y) ?: return false
        held = row
        row.background = GradientDrawable().apply {
            setStroke((2 * resources.displayMetrics.density).toInt(), currentInk())
        }
        // The sheet's scroller would take a vertical drag for itself.
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val row = held ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val from = indexOfChild(row)
                val to = when {
                    from > 0 && ev.y < getChildAt(from - 1).let { it.top + it.height / 2 } -> from - 1
                    from < childCount - 1 && ev.y > getChildAt(from + 1).let { it.top + it.height / 2 } -> from + 1
                    else -> from
                }
                if (to != from) {
                    removeViewAt(from)
                    addView(row, to)
                    onMove(from, to)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                row.background = null
                held = null
            }
        }
        return true
    }

    private fun rowAt(y: Float): View? =
        (0 until childCount).map { getChildAt(it) }.firstOrNull { y >= it.top && y < it.bottom }

    /** The ink of the first line of text in the list, so the outline matches the mode. */
    private fun currentInk(): Int {
        fun find(v: View): Int? = when (v) {
            is TextView -> v.currentTextColor
            is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        return find(this) ?: Color.BLACK
    }
}

/** inkOS's toggle (CustomToggleSwitch): ring then dash off, dash then dot on; nothing slides. */
class InkToggle(context: Context, private val ink: Int) : View(context) {

    private val d = context.resources.displayMetrics.density

    var isChecked = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
            onChange?.invoke(value)
        }

    var onChange: ((Boolean) -> Unit)? = null

    fun toggle() { isChecked = !isChecked }

    /** Set without telling the listener, for the initial state. */
    fun preset(on: Boolean) {
        val listener = onChange
        onChange = null
        isChecked = on
        onChange = listener
    }

    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2.5f * d
    }
    private val solid = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }

    /** A little room round the 24 x 12 dp drawing, so neither circle is cut flat. */
    private val margin = 2 * d

    override fun onMeasure(widthSpec: Int, heightSpec: Int) = setMeasuredDimension(
        Math.ceil((24 * d + 2 * margin).toDouble()).toInt(),
        Math.ceil((12 * d + 2 * margin).toDouble()).toInt())

    override fun onDraw(canvas: android.graphics.Canvas) {
        ring.color = ink
        solid.color = ink
        // The ring and the dot share one outer radius, 6 dp, as in inkOS: the
        // ring's 2.5 dp line is drawn inside that edge, the dot fills it.
        val r = 6 * d
        val cy = height / 2f
        val x0 = margin
        val line = 2.5f * d
        if (isChecked) {
            canvas.drawRect(x0, cy - line / 2, x0 + 2 * r, cy + line / 2, solid)
            canvas.drawCircle(x0 + 3 * r, cy, r, solid)
        } else {
            canvas.drawCircle(x0 + r, cy, r - ring.strokeWidth / 2, ring)
            canvas.drawRect(x0 + 2 * r, cy - line / 2, x0 + 4 * r, cy + line / 2, solid)
        }
    }
}

/** inkOS's radio: a ring, with a dot inside when it is the chosen one. */
class RadioMark(context: Context, ink: Int, private val selected: Boolean) : View(context) {

    private val density = context.resources.displayMetrics.density

    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2 * density
        color = ink
    }

    private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = ink
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val size = (20 * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val r = width / 2f
        canvas.drawCircle(r, r, r - ring.strokeWidth / 2, ring)
        if (selected) canvas.drawCircle(r, r, 5 * density, dot)
    }
}

/** A check box, as Kompakt Sleep draws it: an outlined square, filled with a tick in paper when checked. */
class CheckMark(context: Context, private val ink: Int, private val paper: Int) : View(context) {
    private val density = context.resources.displayMetrics.density
    var checked = false
        set(value) {
            field = value
            invalidate()
        }
    private val box = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2 * density
    }
    private val tick = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val size = (20 * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val s = width.toFloat()
        val half = box.strokeWidth / 2
        val rect = android.graphics.RectF(half, half, s - half, s - half)
        box.color = ink
        box.style = if (checked) android.graphics.Paint.Style.FILL_AND_STROKE else android.graphics.Paint.Style.STROKE
        canvas.drawRoundRect(rect, 3 * density, 3 * density, box)
        if (checked) {
            tick.color = paper
            canvas.drawPath(android.graphics.Path().apply {
                moveTo(s * 0.24f, s * 0.52f)
                lineTo(s * 0.43f, s * 0.70f)
                lineTo(s * 0.77f, s * 0.32f)
            }, tick)
        }
    }
}

/** A sheet's paper, as inkOS draws it: rounded top, ink on top and sides, open at the bottom. */
class SheetFrame(paper: Int, ink: Int, private val radius: Float, stroke: Float) :
    android.graphics.drawable.Drawable() {

    private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = paper
    }

    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = stroke
        color = ink
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        val h = line.strokeWidth / 2
        val l = b.left + h
        val t = b.top + h
        val r = b.right - h
        val bottom = b.bottom.toFloat()
        val shape = android.graphics.Path().apply {
            moveTo(l, bottom)
            lineTo(l, t + radius)
            arcTo(android.graphics.RectF(l, t, l + 2 * radius, t + 2 * radius), 180f, 90f, false)
            lineTo(r - radius, t)
            arcTo(android.graphics.RectF(r - 2 * radius, t, r, t + 2 * radius), 270f, 90f, false)
            lineTo(r, bottom)
        }
        canvas.drawPath(android.graphics.Path(shape).apply { close() }, fill)
        canvas.drawPath(shape, line)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Kompakt: launcher apps' names and ink icons, loaded on one background thread and kept for the
 * process. Keyed by install path, which changes when an app updates, and by the ink colour.
 */
internal object AppLook {
    class Look(val label: String, val icon: android.graphics.Bitmap)

    private val looks = java.util.concurrent.ConcurrentHashMap<String, Look>()
    // Apps whose name or icon would not load: counted as ready, or their page would reload forever.
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun key(app: android.content.pm.ApplicationInfo, ink: Int) =
        "${app.packageName}@${app.sourceDir}#$ink"

    fun get(app: android.content.pm.ApplicationInfo, ink: Int): Look? = looks[key(app, ink)]

    fun ready(apps: List<android.content.pm.ApplicationInfo>, ink: Int) =
        apps.all { key(it, ink).let { k -> looks.containsKey(k) || k in failed } }

    fun load(
        pm: android.content.pm.PackageManager,
        apps: List<android.content.pm.ApplicationInfo>,
        ink: Int,
        render: (android.graphics.drawable.Drawable) -> android.graphics.Bitmap,
        done: () -> Unit,
    ) {
        loader.execute {
            apps.forEach { app ->
                val k = key(app, ink)
                if (looks.containsKey(k) || k in failed) return@forEach
                try {
                    looks[k] = Look(app.loadLabel(pm).toString(), render(app.loadIcon(pm)))
                } catch (t: Throwable) {
                    failed.add(k)
                    android.util.Log.w("Kompakt", "app look ${app.packageName}: $t")
                }
            }
            done()
        }
    }
}

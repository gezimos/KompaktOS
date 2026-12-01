# vendor/kompakt

Ours outright, copied into the tree as source: KompaktService, the overlays, the
boot animation, the charging screen and the build settings in `kompakt.mk`. The
comments in these files are short titles; the reasons behind them are here.

## Build settings (`kompakt.mk`)

- **Release version**: About phone shows `BP4A.251205.006.<KOMPAKT_VERSION>`.
  The build number stays in `ro.build.version.incremental`, which Diagnostics
  reads and which must never repeat.
- **Product identity**: without `PRODUCT_BRAND`, `MANUFACTURER` and `MODEL` the
  GSI declares itself google/generic_arm64. `PRODUCT_DEVICE` stays generic_arm64:
  it selects the device config.
- **Securize on by default**: banking apps (with microG too) need phh's securize,
  which fakes a locked bootloader and copies the vendor fingerprint over the system
  one. `etc/init/kompakt-securize.rc` removes `/metadata/securize_disable` at every
  boot, since 1.0 and 1.1 wrote it and it survives updates. Switching Securize off
  in TrebleDroid's Misc page brings the marker back once the setting loads, which
  stops the faked boot state but not the fingerprint copy, which ran earlier.
  The Play Store works with Securize on (tested 2026-10-05, a registered phone),
  so the older worry that the fingerprint copy breaks Play no longer holds.
- **Plain product variables**: `PRODUCT_BUILD_PROP_OVERRIDES` accepts only keys in
  soong's product_config.json and fails with `Key "PRODUCT_BRAND" isn't a valid
  prop override`.
- **Securize marker order**: rw-system.sh reads the marker at post-fs, and init
  parses the directory alphabetically, so `kompakt-` must sort before `vndk-` for
  the removal to come first.
- **Boot animation**: LineageOS's is a 480x160 strip at 60 fps that the panel
  smears into grey; ours is its frames redrawn black on white at 10 fps around the
  boot logo. Mudita's vendor sets `debug.sf.nobootanimation=1`; product
  properties load after the vendor's, so our `=0` turns it back on.
- **Memory** (1.3): the framework overlay sets `config_extraFreeKbytesAbsolute`
  to 131072. ActivityManager passes it as `sys.sysctl.extra_free_kbytes`, and
  AOSP's `extra_free_kbytes.sh` writes it to this kernel's `extra_free_kbytes`,
  which lifts the low and high watermarks to about 131 and 134 MB. The default
  (4500, from the screen size) left them about 13 and 16 MB, so nearly every short
  stall became a lowmemorykiller kill ("low watermark is breached") while zram
  stayed almost empty: the 382 boot trace never had less than 800 MB available or
  1.2 GB of free swap and still killed 42 apps. Set live on 383 the watermarks
  moved at once, free memory rose from 17 to 237 MB and memory PSI "some" fell from
  about 20 % to under 1 %. LineageOS's Moto G Pure tree (MT6762, 3 GB) gets a
  similar reserve with `min_free_kbytes 90000` and `watermark_scale_factor 200`
  from its vendor init, but on this vendor init may not write either
  (`proc_min_free_kbytes` and `proc_watermark_scale_factor` have no init rule;
  383 shipped that as `kompakt-memory.rc` and it silently did nothing).
  `dalvik.vm.heapgrowthlimit=192m` is AOSP's 2 GB phone preset and the Moto G
  Pure's; the vendor's 256m is a large-phone value, and product properties load
  after the vendor's. `ro.lmk.lowmem_min_oom_score=1001` turns off lmkd's last
  rule ("low watermark is breached"), which killed a cached app whenever free
  memory was under the high watermark during a PSI event; with the raised
  watermarks it fired more (35 such kills in the 384 boot trace). Kills remain
  for thrashing, low swap and full stalls. Tested live through
  `persist.device_config.lmkd_native.lowmem_min_oom_score`: a boot went from 45
  kills to 7 (all "device is not responding"), Settings opened in 2.3 s seven
  seconds after the PIN, and zram held about 425 MB. Back out: delete the overlay
  integer and both properties.
- **Memory** (1.4): `ro.lmk.swap_compression_ratio=3` and
  `ro.lmk.relaxed_available_memory=true`. lmkd's free swap is
  `min(SwapFree, (MemFree + inactive file) x ratio)` and the ratio defaults to 1,
  so with the vendor's `swap_free_low_percentage=20` "swap is low" fired once
  free memory plus inactive file cache was under 315 MB, with most of zram
  empty. lz4 packs about 3.3:1 on this phone (1063 MB in 316 MB), so 3 is the
  honest ratio; `relaxed_available_memory` also counts active file cache and
  two thirds of anonymous memory as available. Together with
  `lowmem_min_oom_score=1001` this is the Palm PVG100 port's "config G", where
  the three only worked together. It ran on the test phone through
  `persist.device_config.lmkd_native.*` from 2026-11-26, and every MGLRU and
  cached-limit measurement was taken with it. Measured on 485 with kernel MGLRU
  (42 apps, a video, a web page and Maps per round): raising
  `swap_free_low_percentage` from 20 to 40 did not reduce swapping (1674 against
  1908 MB out per round) and is not set; the cached-process limit does (16: 851
  MB out, 2.7 s full stall; 32: 1690 MB, 4.6 s; Android 16's 1024: free swap
  reached 0, 28 lmkd kills). The limit stays 32: Android halves it, so 16 would
  keep only 8 recent apps. Lowering swappiness is not an option: Google runs zram phones at
  100 or more, and this 4.19 kernel lacks the 5.8 fix for file-cache thrashing.
  Back out: delete the two properties.
- **Calls over 4G**: the three `persist.dbg` properties are what PHH Settings'
  "Force the presence of 4G Calling setting" writes. They make the 4G Calling
  switch appear for carriers the carrier config does not list. The user still
  installs MediaTek's IMS app from PHH Settings.

## Build script (`build.sh`)

- **Device manifest**: device/phh/treble, treble_app and the vendor overlays come
  from MisterZtr's treble_manifest, used unforked.
- **OpenEUICC**: cloned recursively (its submodules carry lpac and cJSON), pinned,
  patched, with the prebuilt AAR copied in, since upstream resolves it through
  Gradle.
- **prebuilts/ outside vendor/**: everything under vendor/kompakt is copied
  wholesale; a second copy of the OpenEUICC prebuilts' Android.bp would make
  soong fail with the module already defined.
- **Brand rewrite**: phh's generate.sh writes `PRODUCT_BRAND` and `PRODUCT_MODEL`
  after the ROM inherit, so build.sh rewrites the generated makefiles.
  `PRODUCT_SYSTEM_*` is the family that shows on a system-only GSI.

## KompaktService

- **versionCode** must rise every build: Android replaces an installed /data copy
  only when the system copy's versionCode is higher.
- **Static lineage platform**: `org.lineageos.platform.internal` is linked
  statically (for `LedMigration`'s LineageSettings), as LineageParts and
  Settings do; there is no shared library declaration for org.lineageos.platform.
- **BootReceiver**: installing a new APK kills the process and nothing else
  restarts it; the watcher is the only reader of the offline switch and the
  fingerprint sensor.
- **Offline+ and the modem**: on every flip, and once at start, the watcher
  writes `vendor.kompakt.modem` (0 engaged, 1 released) after the radio call.
  Vendor init starts the modem daemon on 1, which is how a phone booted with the
  switch on gets its modem the moment the switch is released; with it engaged
  the modem fails its radio self-check as it boots and would reset without end
  (KompaktDevice `vendor/scripts/apply-offline-modem-gate.sh`, telephony patch
  0006 for the phone process).

### Detecting our images (`Hardware.kt`)

- Each probe reads the mechanism a feature depends on, not a version string. Our
  `meink_hal` has module parameters; our kernel reports about 3000 mAh design
  capacity where Mudita's divides by ten (294 mAh).
- `ro.build.version.incremental` holds `BUILD_NUMBER`; a ten digit value is a
  timestamp from a build without one. Our kernel's /proc/version reads
  `(kompakt@...) ... #<build> SMP`; our vendor stamps
  `ro.vendor.build.version.incremental` as `kompakt-<build>`.

### E-ink (`Hardware.kt`, `EinkAppWatcher.kt`)

- **Per-app watcher**: `EinkAppWatcher` registers a `TaskStackListener` with `ActivityTaskManager` (`MANAGE_ACTIVITY_TASKS`, signature) from `OfflineWatcherService`, and reads the top task after every stack change, 40 ms later so a burst is one read. Recents is not an app. It replaced an accessibility service that depended on window events and missed switches.
- **Gamma**: enum EInkGammaCorrectionLevel: -1 is 1.00, then 0 to 6 are 0.25,
  0.50, 0.75, 1.25, 1.50, 2.00, 2.20.
- **Dithering**: EInkDitheringType comes from Mudita's `eink_types.h`; 0 turns
  dithering off and only FloydSteinbergOpt1 (4) is used. Never write
  `dither_colors`: it forces FloydSteinbergOpt1 for any value 1 to 255. Use
  `dither_param` and `dither_type`.
- **TCON timings**: `timings_mode` is a panel register, not per-app state; it
  keeps the last written value, so every mode writes it.
- **No custom dials**: a bad set can leave the panel all black with nothing on
  screen to undo it.
- **Skip unchanged modes**: writing `waveform_mode` re-sends the LUT and forces a
  full repaint, so switching between apps that share a mode must not write it.

### Sleep screen (`SleepImage.kt`, `SleepScreenProvider.kt`)

- **The node.** An array inside meink.ko, exposed by our meink_loader as
  `/sys/einkinfo/sleep_image`: 480x800, 4 bytes a pixel, R = G = B with 0xff
  last, stored rotated 180 degrees. It comes back from the vendor partition on
  every boot, so BootReceiver writes ours again. Written in one open from offset
  0 to the end; the kernel replaces the picture only when the last page arrives.
- **The sleep app draws it.** The Kompakt app keeps one row, Display, Sleep
  screen: a sheet of the apps that request `com.kompakt.permission.SET_SLEEP_SCREEN`;
  picking one makes it the sleep app and opens it. Kompakt Sleep
  (`com.kompakt.sleep`, `prebuilt/KompaktSleep.apk`, its own repo and key) is the
  sleep app until another is picked. The permission is `normal`: it only marks a
  candidate; the user's pick is what lets an app write.
- **The API**, `content://com.kompakt.sleepscreen/image`, sleep app only:
  - write: a picture. 480x800 is used as it is, any other size is fitted on
    white; greyed with luma weights and Floyd-Steinberg to 16 levels, kept as
    `sleep_image_app.frame`, painted at once on the sleeping panel through
    `sleep_image_repaint`.
  - read: what the sleep screen holds now, as a PNG.
  - delete: back to the phone's own picture.
  - `call`: `getState`, `setAod`, `setQuality`, `setAodRefresh`,
    `setAodWallpaper`. The always-on display stays SystemUI's to draw; the sleep
    app only switches it on and sets it.
  - `com.kompakt.sleepscreen.action.UNLOCKED` is sent to the sleep app on every
    unlock.
- A ContentProvider, not a broadcast or service: the caller is identified by
  uid, it works from the background, and the picture travels as a file
  descriptor instead of a 1 MB binder parcel.
- Asleep, one picture a minute (each is a repaint of the panel); a later one
  inside the minute replaces the waiting one. Awake there is no limit.

### SpeedGuard (`BackgroundGuard.kt`)

What MediaTek's DuraSpeed does on MuditaOS, done with Android's own calls. Nothing in the framework,
vendor or kernel; started from `OfflineWatcherService`. Log tag `KompaktBg`.

- **What DuraSpeed does on MuditaOS 1.6.1** (read from its decompiled `duraspeed.jar`, `lmkd` and `services.jar`):
  - five minutes after the screen goes off, every third-party app that is not protected is "suppressed"
    (`ScreenOffClean`, `CleanDelayTime` 300000);
  - an app lmkd kills is suppressed too (its lmkd reports each kill over the `duraspeed_memory` socket);
  - suppress = kill + `forceStopPackage` + `OP_RUN_ANY_IN_BACKGROUND` ignored, with hooks in MediaTek's
    ActivityManager that block restarts and save alarms from the force stop; released when the app is opened;
  - its 478 MB free-memory rule needs the `mtklmk` kernel device, which this kernel does not have.
- **Sleep clean** (on by default): `ACTION_SCREEN_OFF` sets one `ELAPSED_REALTIME_WAKEUP` alarm five minutes
  ahead, `ACTION_SCREEN_ON` cancels it. It closes apps with a launcher icon, system ones included (FM Radio
  and Settings run as uid system), with `ActivityManager.killBackgroundProcesses`, which only reaches that
  package's own processes and which only kills processes at adj 500 and above. Alarms, jobs,
  pushes, notifications and the Recents entry are not touched.
- **Never closed**: apps without an icon, persistent apps, Play services, GSF and Settings, our own apps; a process
  more important than cached (in front, visible, perceptible, a foreground service, busy in a service or
  receiver, `IMPORTANCE_TOP_SLEEPING`); the two apps used before the one in front; the keyboard, home,
  dialer, SMS, contacts, alarm clock (the default for `SHOW_ALARMS`/`SET_ALARM` and the creator of the
  next alarm clock), assistant, wallpaper and autofill apps; apps with a bound
  widget, a media session or an audio recording; notification listeners, accessibility services, device
  admins, companion (watch) apps; the sleep screen app in use; apps exempt from battery optimisation; the
  user's Never close list. A check that fails keeps the app.
- **Keep closed** (off by default, apps the user installed only): apps closed by the clean, and apps lmkd kills (`IProcessObserver` +
  `getHistoricalProcessExitReasons`, read 2 s after the death and once more at 10 s, reason
  `REASON_LOW_MEMORY`, main process, importance 300 or more), also get Android's Restricted mode, set the
  way Settings sets it (`BatteryUtils.setForceAppStandby`). Released when the app comes to the front, from
  the page, or when the switch goes off. Only modes we set are ever put back; an app the user restricted
  in Settings is never recorded.
- **Why not `forceStopPackage`**: the stopped state removes every alarm of the app, alarm clocks included,
  wipes its notifications and blocks pushes. Restricted mode keeps pushes and alarm clocks
  (`AlarmManagerService.isBackgroundRestricted`, `ActiveServices.isTempAllowedByAlarmClock`); other alarms
  and jobs of a restricted app wait until it is opened.
- **Try it**: `adb shell am broadcast -a com.kompakt.service.BG_CLEAN --ez dry true` logs what a clean
  would close and why each other app is kept, without closing anything. Without `--ez dry true` it cleans now.
- **Page**: Settings, SpeedGuard, with the tabs Rules, Never close (every app with an icon, the ones always
  kept first with their reason) and Closed.

### Fingerprint gestures (`FingerScroll.kt`)

- **Signal**: the sensor is a strip of 12 zones read by the Chipone TA. With our
  vendor the HAL runs its navigation loop every 12 ms (`fpsensor_nav.ini`, all
  key codes 0) and logs the per-zone values under "Redir"; the TA's own dx/dy is
  too noisy. Only lines with `device_get_relative_coords` count, which excludes
  enrolment and authentication.
- **logcat**: `-T 1` so an old swipe is never replayed; `-v monotonic` so speeds
  come from when the TA read. uid system is exempt from logd's consent prompt.
- **Power key is the sensor**: a touch overlapping a power press counts for
  nothing.
- **Decoder**: a fingertip covers the whole strip, so the centroid moves only as
  the finger slides off an end. A step fires when it leaves the middle band and
  passes an end threshold; returning to the middle re-arms it.
- **Short vs long**: low-end exits by crossing speed, high-end exits by depth,
  since high-end exits are slow either way.
- **Taps and holds**: a tap sits still and lifts within about 45 ms; a palm reads
  like a thumb but rarely stays still, which `HOLD_MS` trades against missed
  holds. With a triple tap set, a double tap waits `THIRD_WAIT_MS`.
- **Injected swipes**: injected as touch, since touch-only apps ignore a mouse
  wheel. Length follows strength; the swipe ends in a slow tail because
  launchers such as inkOS accept only a fling. A swipe cut off before its UP
  leaves a finger down that refuses every later DOWN; ACTION_CANCEL clears it.
- **Keys for Key Mapper**: injected through uinput, because keys an app injects
  never reach accessibility services. Double tap KEY_RED, hold KEY_GREEN, triple
  tap KEY_YELLOW, Keys-mode swipes F13 and F14.

### Settings screen (`KompaktActivity.kt`)

- **Back**: targeting SDK 36, Back no longer reaches onBackPressed; without an
  OnBackInvokedCallback every page closes the app.
- **Invert is not a mode**: per-app inversion happens in SurfaceFlinger before the
  driver sees the frame, so it lives in the per-app sheet.
- **Battery on Mudita's kernel**: health and capacity divide by its 294 mAh design
  figure and would read about 1000%, so they are hidden there.
- **One row** (`row()` in `KompaktActivity.kt`): every setting, on a page or in a
  sheet, is a title (16 sp, medium), one line of note (13 sp, cut with an
  ellipsis) and a control at the right (switch, bold 14 sp value, chevron, or
  the info glyph for a setting whose chips sit below). Nothing is drawn around
  a row. Outlines belong only to what is picked or pressed: the mode circles,
  chips, buttons and the sleep picture frame. A mode this phone cannot do is a
  dashed circle, since the panel cannot show grey.
- **One icon slot**: rows on the four tabs and the Offline page lead with a
  Material glyph (`res/drawable/ic_*.xml`, 24 dp, tinted ink) in a 32 dp slot;
  the per-app list puts the app's own symbol there: its monochrome layer in ink
  when it has one, drawn as a launcher draws it (`IconLayer`: grown by the
  extra inset, cut to the icon mask), else its foreground layer pushed to two
  inks by a colour matrix (`MONO`), the whole icon only for legacy icons. Inner
  pages (battery, gestures, sleep picture, curve, diagnostics) have no icons,
  as Settings' inner pages have none.
- **One size of circle**: the mode circles are `CIRCLE` (48 dp) across, the
  first and last on the gutters and the gap computed from the screen width; they
  only shrink when a row cannot hold them. The title bar's ⋮ ends on the
  gutter like the info glyphs: the row gives up the 8 dp its 40 dp button adds
  around the 24 dp glyph.
- **One gutter**: `GUTTER` (20 dp) is where every row, heading, chip and circle
  starts and ends; rows are 8 dp top and bottom and at least `ROW_HEIGHT`
  (48 dp); headings are small bold capitals, 16 dp above and below, with inkOS's
  dashes (4 px on, 4 px off) running from the title to the right edge or to the
  info glyph. Explanations longer than a line live behind the info glyph, in
  the sheet; a short note never says "requires restart".
- **E-ink UI**: sheets have no window animation and pages scroll with scrollTo,
  never smoothScrollTo.
- **inkOS parity**: sheets, radio marks and the toggle follow inkOS so both apps
  read as one system.

### Other services

- **GSF id** (`GsfId.kt`): Play Services serves it under
  `com.google.android.gsf.gservices` to callers holding READ_GSERVICES, which
  adb's shell cannot hold, plus a `<queries>` entry on Android 11 and up. It is
  text: up to 20 digits, past a signed Long.
  `adb shell am broadcast -n com.kompakt.service/.GsfIdReceiver` prints it.
- **IMS** (`Ims.kt`): carriers without 2G or 3G carry every call over IMS.
- **Front light** (`FrontLight.kt`): a step is a tenth of the slider on Android's
  perceptual scale, copied from SettingsLib's BrightnessUtils.
- **Notification light**: not the app's. LineageOS drives it through its own
  lights HAL; see `KompaktService/NOTIFICATION-LED.md`.
- **Uncertified notice** (`UncertifiedNotice.kt`): a notification listener that
  cancels GMS's permanent "uncertified device" notice.
- **Tether offload** (`TetherOffload.kt`): kept off. The vendor's offload is
  MediaTek's modem direct path over /dev/mddp, which neither kernel has, so
  clients connect and nothing is forwarded. Settings writes 0 back when developer
  options are switched off, so it is watched.

## Charging screen (`charger/`)

- Mudita's power-off charging screen lives in their system image, not the vendor,
  so a GSI loses it. `extract-from-stock.sh` takes it from MuditaOS K 1.6.0's
  system image; this repository does not carry Mudita's binaries.
- TrebleDroid's AOSP charger draws for an LCD and never triggers an e-ink
  repaint; kpoc_charger sets `/sys/einkinfo/waveform_mode` itself.
- Its DT_NEEDED `libcutils.so` becomes `libkpoc.so` (`kpoc_shim.cpp`).
  LD_PRELOAD cannot do it: init's domain transition sets AT_SECURE and bionic
  drops LD_PRELOAD for secure processes.

## Media

- **Codec2 seccomp** (`seccomp/mtk-c2.policy`): the vendor policy was written for
  Android 12 libraries; with Android 16's the service is killed with SIGSYS a
  second into playback. This allows every ARM syscall bionic knows except those
  no codec needs. SELinux still confines it.
- **USB audio** (`audio/`): MediaTek's primary HAL cannot open USB DACs, so USB
  output moves to the standard USB audio HAL; input stays on the primary module.
- **Boot animation** (`bootanimation/`): `track.json` holds every ring of the
  LineageOS animation, frame by frame; `make-frames.py` redraws them around our
  logo at 480x800, 16 greys, 10 fps. The zip is stored, since bootanimation maps
  frames uncompressed. The final hold is repeated frames: a pause on the last
  part is skipped once boot completes.

## Overlays

- **Doze** (`kompakt_doze.xml`): with doze display states on, the AOD state is
  DOZE_SUSPEND, the display suspend blocker is released and the driver gets its
  AOD power mode; at the upstream false the SoC never sleeps. The proximity
  sensor chatters with nothing in front of it, so pulses do not gate on it.
- **IPsec** (`kompakt_ipsec.xml`): Android enables these algorithms by itself
  only at vendor API level 31; this vendor declares 30, although both kernels
  build them. IWLAN needs AES-XCBC.
- **Text size** (SettingsProvider defaults): the third stop makes status bar
  icons overflow 480 px.
- **AOD icons**: 18 dp in doze only; the status bar keeps 15 dp.
- **No blur** (`kompakt_blur.xml`): `max_shade_window_blur_radius` 0. Android 16
  blurs the notification list (a view RenderEffect, so the vendor's missing
  window blur does not stop it) while the PIN pad opens over an expanded
  shade. With the scene container the unlock leaves through LOCKSCREEN →
  UNDEFINED, which no transition resets, so the list stayed blurred at 34 dp
  (seen at 45 px in a 1.3 beta report). Every SystemUI blur reads its strength
  from this one value. Back out: delete the file.
- **Setup wizard**: Google's is prebuilt, so product overlays never reach it;
  `KompaktGoogleSetupWizardOverlay` gives its dark mode buttons the light ink.
- **Colours** (`overlay/.../values/colors.xml`): generated by gen-colors.py, which
  is not in this repository; edit the generator, not the file.
- **Toasts**: a border in the text ink, since e-ink has no elevation shadow.
- **Cycle count**: LineageOS hides the Settings row; our kernel publishes the
  count through the vendor health HAL.

## Stockfish

`prebuilt/stockfish` is the chess engine of MuditaOS's Chess app, installed as `/system/bin/stockfish`,
where the app starts it. It is an unmodified copy of the binary in MuditaOS 2.0.0 (md5 `5ca89a018d2d64ea21b9399e42eb4771`,
arm64). Stockfish is free software under the GNU General Public License version 3; its source is at
https://github.com/official-stockfish/Stockfish. The app brings its own network file, `nn-3475407dc199.nnue`.

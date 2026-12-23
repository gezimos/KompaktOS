# Changelog

The system image. Each release ships as one full update package together with
the boot and vendor images from
[KompaktDevice](https://github.com/gezimos/KompaktDevice), listed per release.

## 1.4 (unreleased)

### Security

- **Android security update of 1 December 2026**, from LineageOS 23.2 (1.3
  had 1 October 2026).

### Calls

- **Calls over 4G always use MediaTek's IMS.** TrebleDroid's IMS features page
  could offer phh's Floss IMS instead, and once installed it kept calls over 4G
  pointed at Floss even after it was uninstalled, so VoLTE never registered. On
  4G-only networks such as KPN the phone then lost the network a minute after
  connecting. Every boot now switches calls over 4G back to MediaTek's IMS, and
  the page only offers MediaTek's IMS app. `patches/kompakt/treble_app/0006`.
- **The incoming call screen no longer turns black.** Its background colour came
  from a helper that starts out clear, so a call that came in before the helper
  had its first update showed a black screen with only the white answer button.
  Swiping down to decline also faded the background to black, spam-flagged calls
  used a see-through red, and the button and caller details faded to grey while
  dragged. The background is now always the solid page colour, and the button
  stays white with a black phone icon. `patches/kompakt/packages_apps_Dialer/0007`.

### Sound

- **The speaker's hiss stops when the sound does.** The speaker amplifier
  hisses while it is on, and it stayed on for 3 seconds after every sound. It
  now switches off as soon as the sound has played. Bluetooth keeps its 3
  seconds, so sounds on a headset are not cut short.
  `patches/kompakt/frameworks_av/0003`, `vendor/kompakt/kompakt.mk`.
- **Volume booster.** A switch in the Kompakt app (Settings), on by default.
  On, the speaker is as loud as before, with a faint hiss while a sound
  plays. Off, the speaker is quieter and has no hiss. Ringtones, alarms and
  speakerphone follow it; headphones and the earpiece do not. The info icon
  beside the switch explains it. `vendor/kompakt/KompaktService`
  (`SpeakerAmp.kt`); KompaktDevice boot 300 and vendor 365.

### Mobile network

- **No data switching loop while the modem is down.** At boot or with Offline+
  on, the data SIM command fails with RADIO_NOT_AVAILABLE; the phone then fell
  back to ALLOW_DATA, which fails the same way, and the two went round about
  95 times a second, each with a radio HAL lookup and a kernel log line. The
  retry now waits the usual 5 s, and the command is sent again as soon as the
  radio comes up. `patches/kompakt/frameworks_opt_telephony/0008`.

### Offline+

- **Switching Offline+ off at the lock screen starts the modem at once.** After
  starting with Offline+ on, the switch was only followed from the first unlock,
  so the phone stayed without signal until then. The modem part of the switch
  now works from the lock screen; Wi-Fi, Bluetooth and the rest of the Offline
  tab still follow from the first unlock.
  `vendor/kompakt/KompaktService` (`ModemGateService.kt`, `Hardware.kt`).

### Fingerprint

- **A broken fingerprint sensor no longer restarts the phone.** When the
  fingerprint service kept crashing, Android could crash with it and restart
  every open app. Now only the fingerprint stops working.
  `patches/kompakt/frameworks_base/0173`.
- **A broken fingerprint sensor no longer keeps the phone busy.** Once the
  fingerprint service had stopped for good, Android kept asking for it about
  185 times a second, using over half of the processor until the next restart.
  It now gives up on the request and tries again only when something asks for
  the fingerprint. `patches/kompakt/frameworks_base/0177`.
- **Stronger vibration for fingerprint unlock and rejection.** Android's
  patterns for them are built from 5 to 10 ms steps, which this phone's motor
  barely plays: an unlock was 35 ms. An unlock is now one 75 ms vibration, and
  a rejection three 55 ms pulses; the PIN pad and the fingerprint prompts in
  apps use the same ones.
  `patches/kompakt/frameworks_libs_systemui/0001`.

### Sleep screen

- **Kompakt Sleep, the sleep screen's own app.** Kompakt app, Display, Sleep
  screen opens it. Static: a picture of your own or the built-in one. Dynamic:
  a screen that updates while the phone sleeps, Kompakt AOD, Android AOD or
  Carousel (your pictures in turn). E-reader: what a reading app leaves when
  you lock, the page or, in KOReader, the book's cover, with where KOReader
  saves it and Fit or Fill. Settings: the Dynamic switch, the schedule, and the
  e-ink mode of every sleep screen, Fast (black and white, dithered) or
  Quality (16 greys). `vendor/kompakt/KompaktSleep`.
- **Kompakt AOD.** The clock, the weather, the next events and the newest
  three notifications. The clock takes the lock screen clock's face, font
  weight and size, and messages show as the lock screen shows them: hidden
  where the lock screen hides them. Kompakt Sleep (`Aod2Screen.kt`).
- **Any app can make the sleep screen.** Apps that ask for
  `com.kompakt.permission.SET_SLEEP_SCREEN` are listed under Kompakt app,
  Display, Sleep screen; the one picked writes its picture to
  `content://com.kompakt.sleepscreen/image`, and it is painted at once on the
  sleeping panel. Kompakt Sleep is the sleep app until another is picked.
  `vendor/kompakt/KompaktService` (`SleepScreenProvider.kt`, `SleepImage.kt`).
- **The always-on display is a sleep screen.** While dozing the display is
  off, never in DOZE: each update of the always-on display is turned into a
  picture and painted on the sleeping panel by the e-ink driver, and the
  display goes off only once the first picture is there. Needs vendor 344 or
  later. `patches/kompakt/frameworks_base/0168`.
- **The sleep screen API is safe against an app that floods it.** The sleep
  app's pictures are read into memory (4 MB at most, two at a time) instead of
  being saved to storage first. A newer picture replaces one not yet painted,
  so the panel paints the newest as fast as it can. The same picture twice is
  painted once, a burst is saved to storage once, huge pictures can no longer
  crash the Kompakt app, and the wake lock is billed to the sending app in
  battery usage. Kompakt app 440.
- **Picking a dynamic sleep screen while AOD is off says so.** The phone
  shows the Static picture while the AOD switch is off, whatever dynamic
  screen is chosen, and nothing told you. Picking one now opens a sheet that
  says the switch is off, with Enable and Cancel. Kompakt Sleep 48.
- **Kompakt AOD keeps time after a restart, before the first unlock.** The
  sleep app only started after the first unlock, so the picture put back at
  boot kept its old clock until then. Its clock now starts at boot; weather
  and events show the last ones read until the unlock. Kompakt Sleep 51,
  Kompakt app 446.
- **Polaroid, a new dynamic sleep screen.** One picture of your own in a
  white frame: the date and the battery above it; the clock and the next event
  under it; below a dashed line, the newest notification (no line without
  one). The text is in the system font and the clock in the lock screen clock.
  Its Prefs: the picture, its shape (4:5 or 3:4), an outline, calendar,
  notifications, the text size (Normal or Large) and a weight slider for all
  text and the clock. Idea by eckelhesten (https://github.com/eckelhesten).
  Kompakt Sleep 68 (`PolaroidScreen.kt`).
- **A Calendar sheet on Kompakt AOD and Polaroid.** The Calendar row opens a
  sheet: Show events; Calendars, all or the ones ticked; All-day events, Show,
  Hide or Free days only (when nothing else is left that day); and Hide
  titles, "Busy" in their place. Set once for both screens; each keeps its own
  switch. Declined events no longer show. Kompakt Sleep 71 (`core/Events.kt`).
- **The Settings tabs inside Dynamic and E-reader are now Prefs**, so they
  are not mistaken for the Settings tab at the bottom. Kompakt Sleep 67
  (`MainActivity.kt`).
- **The Sleep screen app stays upright.** It no longer turns with
  auto-rotate. Kompakt Sleep 68 (`AndroidManifest.xml`).
- **The lock screen and always-on display are no longer white in dark mode
  after an update.** Builds before the paper wallpaper stored a plain white
  picture as the wallpaper, and an update keeps a stored wallpaper. A wallpaper
  that is still that plain white is put back to the paper wallpaper once; a
  picture you chose is left alone. `vendor/kompakt/KompaktService`
  (`PaperWallpaper.kt`).

### Reading

- **E-reader mode: a reading app's page stays when the phone locks.** While a
  reading app is in front, the Kompakt app tells the e-ink driver to keep the
  page on the glass at the power-down, and the sleep screen does not cover
  it. `patches/kompakt/frameworks_base/0169`, `vendor/kompakt/KompaktService`.
- **Locked in KOReader, the volume keys turn the page.** With the display off
  Android delivers no keys to apps. While E-reader mode keeps the page of an
  app that can turn pages for it, the volume keys go to the Kompakt app, which
  asks the app for its next page and has the driver paint it over the kept one
  in 16 greys, without waking the phone. Needs the Kompakt build of KOReader
  (gezimos/KompaktKoreader) and vendor 352 or later. Kompakt Sleep, E-reader,
  Volume keys turn pages. `patches/kompakt/frameworks_base/0172`,
  `vendor/kompakt/KompaktService` (`ReaderKeys.kt`).
- **The switch shows even without the Kompakt build of KOReader.** Turned on
  without it, a sheet says what it needs and opens the build's Releases page
  on GitHub. From kompakt8 the build installs as its own app
  (`org.koreader.launcher.kompakt`), next to any KOReader, and both read the
  same `koreader` folder, so books and settings carry over; it is in the
  reading app lists of Kompakt Sleep and the Kompakt app. It comes with
  Simple UI by Doctor Hetfield (doctorhetfield-cmd/simpleui.koplugin), fitted
  to the 480 x 800 screen, and its larger type began as wanderwildwood's user
  patch in KOReader for the Kompakt (wanderwildwood/koreader-kompakt).
  Kompakt Sleep 49, Kompakt app 445.
- **Or the book's cover.** Kompakt Sleep, E-reader, When locked, show: Book
  cover shows the cover KOReader saved for the open book instead of the page.
  KOReader writes it with all-files access, which MediaStore never hears of,
  so the Kompakt app watches the file. `vendor/kompakt/KompaktService`
  (`CoverWatch.kt`).
- **A Books folder.** Android makes Music, Documents and the other default
  folders on every storage volume and keeps apps from deleting them; Books is
  one of them now, on internal storage and on memory cards, and a volume set
  up on an earlier build gets it once.
  `patches/kompakt/packages_providers_MediaProvider/0002`.

### E-ink

- **Refresh on unlock has two choices.** From the sleep screen (the
  always-on display is the sleep screen now) and From the lock screen; an
  always-on display choice carries over. An unlock now counts for the
  screen it started from: some PIN unlocks from the lock screen counted as
  always-on display. `patches/kompakt/frameworks_base/0188`, Kompakt app
  452.
- **Your e-ink settings apply from the restart, not from the first unlock;
  the speed is for unlocked use only.** The settings were kept in storage
  that opens only with the PIN, so the lock screen and the PIN pad ran the
  default mode and the lock and wake clears were mostly skipped until you
  unlocked. A copy kept outside it is applied as the phone starts. The sleep
  screen, the lock screen, the PIN pad and the unlock up to home's first page
  always run the stock speed; your speed comes back once home is drawn. At a
  Fast speed of 5 the lock screen kept the boot screens and the sleep picture
  as ghosts, and home kept the lock screen. Kompakt app 458 (`EinkBoot.kt`,
  `Eink.speedForLock`).
- **Fast speeds 5 and 6 stay clean on a cold panel.** Cold ink moves
  slower, and on a cool day (the panel at 18 to 20 °C) speed 5 gave the ink
  under half the pushes MuditaOS uses and left heavy ghosting. A low speed
  is now lifted to the fewest pushes that stay clean at the panel's
  temperature: speed 5 is 5 pushes from 24 °C up, 6 at 21 to 23 °C, 7 at 18
  to 20 °C. Under the Fast mode speed slider the Kompakt app shows the pushes
  in use and the panel's temperature. Vendor 368 (KompaktDevice kernel
  0078), Kompakt app 459.
- **The manual refresh cleans the whole screen.** The status bar, a heads-up
  notification, the keyboard and the nav bar stayed on top of its black flash
  and kept their ghosting, such as the battery level inside its icon. The flash
  now covers them too. Kompakt app 454 (`Flash.kt`).
- **No black frame when the screen turns off.** Android hides the app as it
  asks for screen-off, 100 to 260 ms before the panel blanks, and the frame
  composed in between is black: the panel painted it, and E-reader mode kept
  it as the page. Frames are now held from that request until the power-down.
  `patches/kompakt/frameworks_base/0170`, with vendor 351 or later.
- **Force black & white per app.** Apps with grey text and pastel fills, such
  as Signal or WhatsApp, can be shown in pure black and white: pale colours
  become white, every other colour black, and text and icons are always full
  black (white in a dark theme). Chat bubbles and cards made from images
  follow the same rule. Photos keep their greys with more contrast: the
  lightest and darkest 15 % become white and black. Turn on Force
  black & white per app in the Kompakt app, next to Invert colours.
  `patches/kompakt/frameworks_base/0174`.
- **Per-app e-ink modes has two tabs, Master and Custom.** Master lists the
  apps that follow the master mode; Custom the ones with a setting of their
  own: a mode, dither pattern, Invert colours or Force black & white, and the
  reading apps on their default Text. Each app is in one tab, both
  alphabetical, and an app moves when its sheet closes.
  `vendor/kompakt/KompaktService`.
- **No grey dots over white after sunset.** LineageOS's LiveDisplay defaulted
  to Automatic and warmed the screen to 4800 K at night, through the display
  colour matrix, which screenshots leave out. White reached the panel as a warm
  grey, and dithering turned that grey into dots. LiveDisplay is now off as a
  feature: its page is no longer listed in Settings → Display or found by
  Settings search, and a mode or colour calibration saved before, or the
  Reading mode tile, changes no colour.
  `vendor/kompakt/overlay/lineage-sdk`, `patches/kompakt/packages_apps_LineageParts/0007`
  and `0008`, `patches/kompakt/lineage_sdk/0003`.
- **Extra dim can no longer stay on.** Its switch has been hidden since 1.2,
  because it only turns white grey, but a phone that had it on with "Keep on
  after restart" stayed dimmed with no way to turn it off, and Fast mode with
  dithering showed the grey as dots. It no longer runs at all.
  `patches/kompakt/frameworks_base/0189`.

### Front light

- **The auto brightness curve can be set by hand.** Kompakt app, Display,
  Auto brightness curve: each light the curve knows is a row, and tapping one
  opens a sheet with a slider for the front light in that much light, from Off
  up, and − and + beside the number for one step at a time. Every number on
  the page and in the sheet is Android's brightness number, 1 to 255, Off for
  1; the percent of full light is gone. The brightness slider keeps
  teaching the curve as before, and the info sheet now shows the curve as a
  graph, lux along the bottom and the light up the side. Kompakt app 442.
- **Every brightness number is a step of light.** The kernel turned numbers
  2 to 10 into light the LED cannot show, so the bottom of the scale did
  nothing. With kernel patch 0060 (KompaktDevice, boot 287) the light is a
  straight line: each number adds the same light, 1 is off, 2 the dimmest,
  255 full. A saved number means a different light under the new kernel, so
  the Kompakt app converts its learned curve, the saved brightness and the
  light-off memory once, to the numbers that give the same light; the
  built-in curve and the brightness a fresh phone starts at carry the new
  numbers. Boot and system go together. Kompakt app 442,
  `vendor/kompakt/overlay` `kompakt_brightness.xml`.
- **The brightness slider gives the dim end room.** With every number a step
  of light, the numbers used indoors (2 to 10) sat in a fifth of the slider,
  so a small drag skipped several. The slider in Quick Settings, the
  brightness dialog and Settings now gives each number travel by how much it
  changes the light: 2 to 10 take 5 to 43 % of it, and its left end is off.
  The auto brightness curve sheet in the Kompakt app moves the same way.
  Finer kernel steps were tried and dropped: the LED driver does not follow
  steps under about eight PWM units. `patches/kompakt/frameworks_base/0178`,
  Kompakt app 443.
- **A hand near the light sensor no longer changes the light.** Auto
  brightness acts on a change in the light only once it has lasted, but on
  this phone that wait was never read and the light followed every shadow
  within half a second. The wait is now 2 s both ways: a passing hand does
  nothing, and a move to a darker or brighter room shows after about 2 s.
  `patches/kompakt/frameworks_base/0180`, `vendor/kompakt/overlay`
  (`kompakt_brightness.xml`).

### Camera

- **A new camera screen.** The viewfinder is a rounded frame set in from the
  screen edges in the photo's shape; 16:9 video shows inside it with black
  bars, just under the status bar, which stays. The options and the flash sit
  in the frame's top corners, and the options open as a solid sheet inside
  the frame, four to a row. While B&W, Film or VHS is on, a pill in the
  frame's top says so and steps through the styles when tapped; while
  recording it shows the time. There is no camera
  switch: the phone has one camera, and the front one exists only so apps
  that ask for it do not fail. B&W has the outlined film icon, Film and VHS
  the filled one. Photo, Video and Scan are one round
  button beside the shutter that steps through them, showing the current
  mode's icon. The shutter is a ring with an ink disc, and the flash and
  options icons are Material icons. The options have short labels in the
  system font (Timer, 3s, Grid, 3x3). The brightness and zoom sliders sit
  inside the frame, outlined in ink. Taking a photo closes an ink iris over
  the viewfinder, which also clears ghosting, and the self-timer counts down
  in a large ink number. A picture taken for another app is reviewed in the
  same frame on paper, with a ring to use it and a round X to retake. The
  torch hint and the overheating warnings are paper with an ink outline, the
  frame's width, and the focus ring is thicker and stays inside the frame. `patches/kompakt/packages_apps_Aperture/0009`,
  `vendor/kompakt/overlay-static/packages/apps/Aperture`.

### Memory

- **SpeedGuard closes the apps you left open while the phone sleeps.** What
  MediaTek's DuraSpeed does on MuditaOS, with Android's own calls: five
  minutes after the screen goes off, apps still open in the background are
  closed (Close apps during sleep, on). Keep closed apps closed (off) also
  stops them starting in the background until opened. Alarms, notifications,
  pushes and Recents are kept, and system and Google apps are never touched.
  Kompakt app, Settings, SpeedGuard. `vendor/kompakt/KompaktService`
  (`BackgroundGuard.kt`).
- **"Swap is low" means zram is nearly full.** lmkd counted free swap as free
  memory plus inactive file cache at a 1:1 ratio, so it reported swap low with
  most of zram empty. lz4 packs about 3:1 here, so the ratio is 3, and active
  file cache and part of app memory count as available
  (`ro.lmk.swap_compression_ratio=3`, `ro.lmk.relaxed_available_memory=true`).
  `vendor/kompakt/kompakt.mk`.
- **Settings opens at once after sitting frozen.** Telephony sends every
  signal update to every listener; a frozen app cannot take them, so they
  queued and ran all at once when it came back. Settings, frozen 15 minutes on
  a charger, had 175 queued and took 5.5 s to open. A frozen app now gets only
  the newest update of each kind, and the Internet page no longer leaves a
  listener behind on every visit. `patches/kompakt/frameworks_base/0176`,
  `patches/kompakt/packages_apps_Settings/0011`.

### Speed

- **The splash screen is back, with a smaller icon.** In 1.3 the screen you
  were on stayed until the app was ready, so a slow app showed nothing after
  the tap. The page with the app's icon now appears straight away again, as
  in 1.2, and the icon is half its old size: less ink, less ghosting.
  `patches/kompakt/frameworks_base/0164`.
- **Opening Google Maps no longer restarts Android Auto in a loop.** With 16
  or more apps in the background, Android closed Android Auto's helper the
  moment Maps started it, Maps started it again, and so on, up to five times a
  second for two minutes. That cost processor time just when the phone was
  busiest. A helper an app is connected to now stays as long as that app
  does. `patches/kompakt/frameworks_base/0175`.
- **The app lists in the Kompakt app open faster.** Never close, the per-app
  e-ink modes and the memory count on the Speed page asked Android about each
  installed package one at a time to find the hundred or so with an icon. They
  now ask once. `vendor/kompakt/KompaktService` (`BackgroundGuard.kt`,
  `KompaktActivity.kt`).
- **The Kompakt app no longer freezes when it restarts the phone.** Changing
  the frame rate, font or emoji restarts the phone, and the app waited for the
  shutdown on its screen thread until Android reported it as not responding.
  The restart now runs in the background. `vendor/kompakt/KompaktService`
  (`KompaktActivity.kt`).
- **The per-app e-ink modes page no longer freezes the Kompakt app.** Each
  time the app came back to the front on that page, it read every app's name
  and icon again on its screen thread, which took over 5 seconds when storage
  was busy. They are now read once, in the background, and kept.
  `vendor/kompakt/KompaktService` (`KompaktActivity.kt`).
- **The eSIM manager no longer freezes at startup.** On every start it closed
  40 possibly stale channels through the phone process before anything else,
  on its screen thread; right after boot the phone process was too busy to
  answer, and Android reported the app as not responding. The channels are
  now closed in the background, just before the first one is opened.
  `patches/openeuicc`.
- **Quick Settings opens faster.** It was built from scratch on every pull
  and thrown away on every close: a 190 to 330 ms frame for the tile grid, then
  every tile icon's start-up animation. It now stays built while closed, as
  Android's own single-shade Quick Settings does, so a pull only shows it.
  `patches/kompakt/frameworks_base/0179`.
- **The frame rate cap no longer wakes apps 60 times a second.** Below 60 fps,
  an app still woke on every display tick to read touch and skip the frame.
  Touch is now read as it arrives, and an app wakes only for the frames it
  shows. By Jackson Goode. `patches/kompakt/frameworks_base/0130`.
- **Battery statistics no longer log a Bluetooth error every few minutes.**
  They ask Bluetooth for its energy use every 3.5 minutes, and Bluetooth
  answers "not supported" while it is off or when the chip keeps no count;
  each answer was logged as an error with a stack trace. It is now treated as
  no data. `patches/kompakt/frameworks_base/0190`.

### Stability

- **A notification no longer sticks over the screen when you pull the shade as
  it pops up.** The pop-up stayed where it was, over whatever app was open,
  and taps and swipes went through it to the app, until that app sent another
  notification. `patches/kompakt/frameworks_base/0186`.
- **The lock screen no longer restarts in a loop with a VPN or a certificate
  and an accessibility app on.** With a VPN, a user CA certificate or a managed
  device, Quick Settings showed the security notice expanded for 5 seconds
  after SystemUI started, then collapsed it through a shared-element
  animation. An accessibility service (inkOS, Katapult) measured that
  animation before it was placed, SystemUI crashed, and it repeated every
  9 seconds on the lock screen. The notice now shows only as its button,
  which still opens the security dialog.
  `patches/kompakt/frameworks_base/0187`.
- **The Phh settings app no longer crashes when an input device disconnects
  as it connects.** A Bluetooth keyboard or headset that dropped before the
  app had looked at it crashed the app. `patches/kompakt/treble_app/0007`.
- **A restored backup keeps two large Quick Settings tiles.** Restoring after
  a reset, or clearing SystemUI's data, was taken as an upgrade from the old
  all-large panel, and every tile became large. Both now get the default
  pair, Internet and Bluetooth; a large set you chose is never touched.
  `patches/kompakt/frameworks_base/0171`.
- **MuditaOS apps you install yourself reach the Offline+ answer.** The
  kompakt_aux service's calls were non-SDK interfaces, which Android blocks for
  user-installed apps, so those apps still failed. Every call is now allowed
  to them. `patches/kompakt/frameworks_base/0167`.

### Quick Settings

- **Quick Settings can open from the left.** Settings → System → Status bar →
  Quick pulldown set to Left now opens Quick Settings from the left half of
  the screen and notifications from the right. The setting was only read by
  Android's single shade, so with the split shade it did nothing.
  `patches/kompakt/frameworks_base/0191`.
- **The Internet and Bluetooth panels' buttons are always on screen.** The
  Internet panel listed three Wi-Fi networks and See all, which with a SIM row
  pushed Share and Done off the bottom of the screen; the Bluetooth panel did
  the same with three devices. Each now lists two, the connected one included,
  and See all for the rest. `patches/kompakt/frameworks_base/0181`.
- **A call or alarm replaces the lock screen at once.** It faded the lock
  screen out over the app for half a second, so on e-ink the lock screen
  showed through an incoming call. `patches/kompakt/frameworks_base/0182`.
- **The fingerprint prompt no longer greys the app behind it.** Apps asking
  for a fingerprint dimmed the screen to 50% black; the prompt now sits on the
  app with a black edge. `patches/kompakt/frameworks_base/0183`.
- **Quick Settings edit mode and tile details open at once,** with no
  half-second crossfade over the panel. `patches/kompakt/frameworks_base/0184`.
- **Screenshots are not dimmed or faded.** Capture more no longer darkens the
  screen while it scrolls, the preview goes in one step, and the part of a long
  screenshot cropped away is plain white. `patches/kompakt/frameworks_base/0185`.
- **A Recents card no longer turns grey while its menu is open.** Tapping a
  card's app name covered the whole card in a 40% black wash; the menu now
  sits on the card with a black edge and no shadow. With gesture navigation,
  the home screen no longer fades and zooms under the finger on a swipe up.
  `patches/kompakt/packages_apps_Launcher3/0008`.

### Emoji

- **Black and white emoji updated to Noto Emoji 3.006** (was 3.002), with the
  emoji of Unicode 16 and 17 such as 🪾, which showed in colour before.
  `vendor/kompakt/fonts`.

### Settings

- **The search bar is spaced as the home page's, with a visible cursor.** The
  back arrow and the menu dots kept Android's 56 and 48 dp button widths and
  the text sat behind 16 dp of margins, so the bar was mostly empty space, and
  the cursor was the teal accent, a pale grey on e-ink. The arrow now sits
  20 dp in, the text 8 dp after it, the dots 20 dp from the edge, and the
  cursor, hint and text are ink.
  `patches/kompakt/packages_apps_SettingsIntelligence/0001`.
- **Security & privacy is in black and white.** The shield was green with a
  pale green disc, the entry icons green, and the Scan device button a mid
  green that dithered, with a 30% wash while it scanned. The shield and icons
  are now ink with no disc, and the button is a light grey with black text
  that stays solid while scanning. These colours sit in a second overlayable
  list of the permission controller, which the existing overlay cannot reach.
  `vendor/kompakt/KompaktSafetyCenterOverlay`.
- **The Kompakt app has a row on the Settings home page**, after Display and
  Wallpaper, with the app's ring-and-dot mark and "E-ink, sleep screen,
  SpeedGuard" under its name. A tap opens the app, and Back returns to
  Settings. Kompakt app 448 (`AndroidManifest.xml`, `res/values/strings.xml`).
- **The Kompakt app stays upright.** It no longer turns with auto-rotate.
  Kompakt app 447 (`AndroidManifest.xml`).
- **Switch SIM 2 mode is only its dialog, over Settings.** In light mode a
  blank page with a black Kompakt title bar opened behind it: its theme was
  defined for dark mode only. It could also bring the Kompakt app up behind
  the dialog instead of the SIMs page; it now opens on its own, over the page
  it was asked from, with dark status bar icons in light mode. Kompakt app 455
  (`res/values/themes.xml`, `AndroidManifest.xml`).

### Launchers

- **The Recents key opens Kompakt Switcher.** A screen of the Kompakt app
  instead of Launcher3's Recents, which held 120 MB while open and 58 MB in the
  background on a phone where Launcher3 is rarely Home. Recents lists the open
  apps, newest at the bottom or, with Newest at the top in its ⋮ menu, at the
  top, marked with a spark, in pages that fill the screen: a tap opens, the X
  or a sideways swipe closes, a long press opens App info, a swipe up or down
  turns the page, and Close all apps ends the list. Controls has
  the e-ink mode, dither pattern, invert and force black & white for the app you
  came from, or the master mode and pattern for everywhere. Settings opens the
  Kompakt app, SpeedGuard and the sleep screen. Only SystemUI's binding
  changes: `config_recentsComponentName` stays Launcher3's, so it keeps the task
  permissions the package manager grants the recents package. Kompakt app,
  Settings, Recents brings Android's back after a restart.
  `patches/kompakt/frameworks_base/0192`, `vendor/kompakt/KompaktService`
  (`switcher/`, `KompaktScreen.kt`).
- **Holding Recents opens the notification shade.** Kompakt app, Settings,
  Recents key picks what holding it opens: the notification shade (the
  default), quick settings or Kompakt Control; Swap tap and hold puts that on
  a tap and Recents on a hold. Holding it again closes the shade. The
  fingerprint gestures can open Kompakt Control too.
  `patches/kompakt/frameworks_base/0193`, `0195`, `0196`,
  `vendor/kompakt/KompaktService` (`FingerScroll.kt`).
- **Kompakt Control from Quick Settings.** A button beside the edit pencil
  opens the e-ink mode, dither pattern, invert and force black & white for the
  app the shade was pulled over. Settings moves beside the power button.
  `patches/kompakt/frameworks_base/0194`, `vendor/kompakt/KompaktService`
  (`controls/`).
- **Katapult and inkOS get their permissions once.** The two bundled
  launchers get their runtime permissions, notification access, their
  accessibility service, usage access, modify system settings and install
  unknown apps once, so they work without a trip to Settings; anything you
  turn off later stays off.
  Kompakt AOD's notification listener is allowed the same way.
  `vendor/kompakt/KompaktService` (`LauncherGrants.kt`).

### Setup

- **Setup headers fit the 4.3 inch screen.** Google's setup wizard, and the
  PIN and fingerprint screens in Settings that use its layout, sized their
  titles for a large phone. They are 24 sp.
  `vendor/kompakt/KompaktGoogleSetupWizardOverlay`.

## 1.3 (2026-11-21)

### Security

- **Android security update of 1 October 2026**, from LineageOS 23.2 (1.2
  had 1 August 2026).
- **The SIM PIN is asked after starting with Offline+ on.** Offline+ turns the
  radio off but leaves the SIM powered, and a shutdown with the radio already off
  never reset it, so the SIM came back unlocked and switching Offline+ off
  connected without the PIN. Both SIMs are now powered down at shutdown, as on
  MuditaOS 1.6.1. Switching Offline+ while the phone is on still asks for nothing.
  And when a SIM reports locked after the phone is already unlocked (the modem
  starts late with Offline+ on), the lock screen comes back with the SIM PIN
  instead of the request being dropped.
  `vendor/kompakt/KompaktService` (`OfflineWatcherService.kt`),
  `patches/kompakt/frameworks_base/0149`.

### Bluetooth

- **Pairing with a car that starts the pairing no longer fails with "incorrect PIN".** Some cars ask for the PIN before the phone has finished connecting. The phone showed the PIN dialog and accepted the PIN, but never sent it to the radio, which gave up after 30 seconds. The PIN is now sent as soon as you enter it. `packages_modules_Bluetooth` (`0001`).

### Offline+

- **MuditaOS 2.0 apps can ask the phone about the Offline+ switch.** Its Weather,
  Phone, SMS, Recorder, InkApps and other apps look up a service named
  `kompakt_aux` and read the switch from it. KompaktOS had none, so they
  crashed: Weather on every network request, Recorder at start, Phone at the
  call button. The service now exists with their interface and reports the
  switch, the battery counters and the region. It only answers; the Kompakt
  app still switches Wi-Fi, Bluetooth and the camera.
  `patches/kompakt/frameworks_base/0167`, `system_sepolicy/0002`.
- **The MuditaOS 2.0 Phone app can list and search contacts.** It asks for a
  SIM column that only MediaTek's contacts database has, and crashed when the
  query was refused. Every contact now answers it as stored on the phone.
  `patches/kompakt/packages_providers_ContactsProvider/0001`.
- **Mudita's Chess app can play against the phone.** It runs the Stockfish
  engine from `/system/bin`, which KompaktOS did not have. MuditaOS's own
  binary, unmodified. `vendor/kompakt/prebuilt/stockfish`.

- **Camera access in the Offline tab is a real block.** It only asked Android
  to block the camera, and a tap on the "unblock" prompt undid it. With it on,
  the camera now has no power while the switch is on, the prompt's unblock is
  put back at once, and the camera works again as soon as you flip the switch
  or turn the row off. With it off, the camera works in Offline+ as the page
  says. Needs boot 284 and vendor 331 (KompaktDevice).
  `vendor/kompakt/KompaktService` (`OfflineExtras.kt`, `OfflineWatcherService.kt`).

- **Started with Offline+ on, the phone no longer spends its battery on a
  modem that cannot start.** With the switch engaged the modem fails its radio
  self-check as it boots, MediaTek's init daemon restarted it every 14 seconds,
  and the phone process waited for a radio that never came until Android killed
  it at its start-up timeout, eight times a minute, for as long as the switch
  stayed on. The phone process now starts without the radio and picks it up
  when it appears; with vendor 323 the modem itself is only started once the
  switch is off, and comes up within seconds of the flip. Flipping the switch
  with the phone running was always fine: the radio goes off and comes back.
  `patches/kompakt/frameworks_opt_telephony/0006`,
  `vendor/kompakt/KompaktService` (`OfflineWatcherService.kt`).

### Data usage

- **Data usage is counted per app again.** Settings only ever listed "Hotspot
  & tethering": Android 16's network daemon refuses to attach the per-app
  accounting, and with it the per-app data restrictions, on any kernel older
  than 5.4, and this phone's is 4.19. The 4.19 versions of those programs are
  still built and loaded, so they are attached.
  `patches/kompakt/packages_modules_Connectivity/0002`.

### Google

- **Google accounts can be added again.** Play services updated from the Play
  Store asks for permissions the image's older copy never did, and Android
  gave them only to the older copy, so its sign-in screen crashed.
  `patches/kompakt/frameworks_base/0119`,
  `vendor/kompakt/etc/permissions/privapp-permissions-kompakt-gms.xml`.

### Lock screen

- **The network name no longer reads "No service" while Wi-Fi calling
  connects.** On Verizon the lock screen showed "No service" under full
  bars until Wi-Fi calling was set up.
  `patches/kompakt/frameworks_opt_telephony/0007`.
- **The lock screen can no longer stay drawn on the always-on display.** A
  sleeping phone that ends up in the lock screen state is moved to the
  always-on state within half a second, whatever led there. Locking with the
  PIN pad open did it. `patches/kompakt/frameworks_base/0162`.
- **Locking with an inverted app in front gives the always-on display**,
  not the sleep screen. Android turns the always-on display off while colour
  inversion is on. `patches/kompakt/frameworks_base/0160`.
- **A notification arriving as the phone locks no longer restarts the
  system interface.** A heads-up notification appearing during the lock
  animation could crash SystemUI, which blanked the screen and restarted it.
  `patches/kompakt/frameworks_base/0159`.
- **A stuck screen can no longer freeze the phone.** Unlocking took a
  screenshot that waited on the display; when the display hung in a power
  change, the whole phone froze white until it restarted. There is no
  screenshot any more. `patches/kompakt/frameworks_base/0120`.
- **No black page when unlocking from the always-on display.** The panel keeps
  the always-on display until home is drawn, as it already did from the sleep
  screen, without stalling the lock screen's drawing while it waits.
  `patches/kompakt/frameworks_base/0121`,
  `patches/kompakt/frameworks_native/0002`.
- **Per-app invert no longer turns the lock screen black.** Invert turns off
  when the phone locks and comes back when you unlock into the app.
  `KompaktService` `OfflineWatcherService.kt`.
- **A media card on the lock screen,** after Katapult's music widget: the
  track on top; the cover in the bottom corner beside previous, play/pause,
  next and stop. Sized and outlined like a notification. The same card takes
  the media notification's place in the notifications shade too (Dual shade),
  so there is one player everywhere; quick settings shows none. Off on the
  lock screen with Settings → Sound & vibration → Media → Show media on lock
  screen.
  `patches/kompakt/frameworks_base/0134`.
- **Locking goes straight to the always-on display,** with no sleep picture
  first and so no ghost of it under the clock. The panel flashes clean once
  as you lock, before the always-on display is drawn. Needs the 1.3 kernel
  and vendor. `patches/kompakt/frameworks_base/0139`.
- **Refresh on unlock flashes before home, not after.** The screen goes from
  the lock screen, always-on display or sleep screen to black, then to home.
  It used to show home, flash, and show home again. The window manager draws
  the flash now; the Kompakt app only tells it which unlocks want one.
  `patches/kompakt/frameworks_base/0165`, `KompaktService` `UnlockRefresh.kt`.
- **Turning auto-rotate off always goes back to portrait.** Turned off while
  the phone was sideways (in a car mount, for example), it stayed locked in
  landscape, tapping it again did not help, and a restart kept it.
  `patches/kompakt/frameworks_base/0166`.
- **Quick settings can be kept off the lock screen.** Settings → Display →
  Lock screen → Quick settings on lock screen: off, quick settings open only
  after you unlock; notifications still open from the lock screen.
  `patches/kompakt/frameworks_base/0138`,
  `patches/kompakt/packages_apps_Settings/0008`.
- **A stray tap beside the PIN pad no longer closes it.** The false touch
  detector rated taps on the empty space above 0.9 and sent the phone back to
  the lock screen. Back and swiping down still close it.
  `patches/kompakt/frameworks_base/0157`.

### Speed

- **Apps open without a splash screen.** Android drew a blank page with the
  app's icon before every app; the screen you were on now stays until the
  app has drawn, which is one full redraw less on every launch. An app can
  look slower to open. It isn't: the phone goes straight to the app instead
  of showing the icon first.
  `patches/kompakt/frameworks_base/0164`.
- **The phone is usable straight after a restart.** Apps that do not need to
  start at boot (most downloaded apps and several system parts) are no longer
  all started at once: each starts when you first open it, or a couple of
  minutes after boot. Clock, calendar reminders, Google Play services and
  emergency alerts still start at once. `patches/kompakt/frameworks_base/0122`.
- **Fewer apps start at once after a restart.** Apps that wait for their boot
  message are no longer woken by anything else in the background either, until
  you open them or their turn comes. Calls, SMS, alarms and reminders are not
  held. `patches/kompakt/frameworks_base/0122`.
- **Apps are closed far less often.** The kernel keeps a larger free-memory
  reserve, as LineageOS does on the Moto G Pure, and the memory manager no longer
  closes apps just because free memory dipped: idle apps are compressed into
  memory instead, and apps are closed only when the phone is really short. In a
  boot test, apps closed in the first three minutes went from 33-45 to 7, and
  Settings opened in about 2 s instead of 6-15. Each app may also grow a little
  less. `vendor/kompakt/overlay` (`config_extraFreeKbytesAbsolute`), `kompakt.mk`.
- **Apps you leave are frozen.** A few seconds after
  you leave an app it is frozen: it uses no processor until you come back.
  Android has done this since 12, but the feature switched itself off at
  every boot ("Freezer disabled"): this phone's kernel lacked the binder half
  of it and Mudita's vendor pointed Android's freezer profile at a file this
  phone does not have. Needs boot 279 and vendor 322. KompaktDevice
  `kernel/patches/0040` and `vendor/scripts/apply-freezer-profiles.sh`.
- **One less app running for nothing.** QcRilAm, a Qualcomm in-call audio
  helper that came with the GSI, ran from boot and could never be closed,
  though a MediaTek phone has no Qualcomm audio to help.
  `patches/kompakt/device_phh_treble/0015`.
- **The SD card is scanned five minutes after boot,** not while you open your
  first apps. Files already on the card show as before; new ones appear after
  the scan. `patches/kompakt/packages_providers_MediaProvider/0001`.

### E-ink

- **The sleep picture no longer turns into black shapes now and then in the
  Fast modes.** A Fast mode draws in black and white only, and some of the
  panel's own redraws cut the picture's greys instead of dithering them,
  about one lock in twenty. In a Fast mode the phone now hands the panel a
  copy of the picture already dithered to black and white, so every redraw
  shows the same dots; Text and Quality keep all 16 greys.
  `vendor/kompakt/KompaktService` (`SleepImage.kt`, `Hardware.kt`).
- **Advanced settings consolidated into fewer options that each make a
  difference.** Kompakt app → ⋮ → Advanced. Two speed rows replace Temperature
  offset and Fast speed. Each step is the number of times the panel pushes
  the ink for one change; fewer is quicker and less clean.
  - **Fast mode speed:** 11, 9, 8, 7, 6 or 5. 11 is what MuditaOS runs.
  - **Text / Quality speed:** 46, 38, 33 or 28. 38 is the default.
  - Every step now does something. The old +20, +30 and +40 offsets were one
    speed, 0 and +5 were slower than MuditaOS, and Fast speed 9, 8 and 7 were
    the same at +11.
  - Saved settings carry over: +20 or more becomes 28, and Fast speed keeps
    the count it really ran.
  Needs the 1.3 vendor. `vendor/kompakt/KompaktService`.
- **Dither pattern and Partial updates open a sheet.** One row each with its
  current value; the sheet lists the choices with a line on each and Reset to
  default. Partial updates is the old Updates per full refresh: 6, 12, 24 or
  48 before a full refresh, 24 by default. Dither brightness is in the Dither
  pattern sheet, shown only for Pattern, Hybrid and Noise. Dither pattern sits
  under Fast mode speed, the mode it belongs to.
- **An app's e-ink mode follows the app in front more reliably.** The
  per-app modes were switched by an accessibility service that saw window
  events, and a missed event left the previous app's mode on the screen. They
  now follow the system's own task changes, and the unlock re-apply reads the
  app in front from the system. The Per-app e-ink mode accessibility service
  is gone, so accessibility is no longer switched on. `EinkAppWatcher.kt`,
  `OfflineWatcherService.kt`.
- **Adaptive brightness is made for a frontlight.** It used to follow a
  phone screen's curve, going to full in bright light. It now stays low: 2%
  of full light in the dark, 3% in a dim room, 4% under a lamp, 3% in a lit
  room, and off from about 100 lux, a bright room, where the panel needs no light.
  `vendor/kompakt/overlay/frameworks/base/core/res/res/values/kompakt_brightness.xml`,
  `patches/kompakt/frameworks_base/0146`.
- **The front light learns from you.** With auto brightness on, move the
  brightness slider to the light you want: from then on, in that much light,
  the front light comes up at that level by itself, and between the lights it
  has learned it slides from one to the next. The last choice for a light
  wins. Kompakt app, Display, Sleep screen & frontlight, Auto brightness
  curve shows what it has learned and what the light sensor sees now; Reset
  forgets it. It is kept per user and survives a restart.
  `KompaktService` (`LightCurve.kt`, `LearnReceiver.kt`),
  `patches/kompakt/frameworks_base/0146`.
- **A change of room fades, it does not jump.** The automatic brightness used
  to cross the front light's whole range in a fifth of a second, and the
  kernel had only five levels in the few percent the light runs at, so every
  change of light was a step you saw. And the ramp itself never ran on this
  phone, twice over: it is an animator, and the phone keeps animations off;
  and the display code skips it while the screen's colour fade is not fully
  in, which on a phone without a colour fade is always. The fade is not a
  screen animation, it repaints nothing, so it now runs regardless: a change
  of row takes about a quarter of a second, lamp light to off about three,
  walking every number between the rows, and boot 280's kernel gives dim
  light twenty levels where it had five, so the walk has steps too small to
  see. The slider still answers at once. Needs boot
  280; a curve saved before it is replaced once at boot, since the old numbers
  would be near dark.
  `patches/kompakt/frameworks_base/0146`,
  `vendor/kompakt/overlay/frameworks/base/core/res/res/values/kompakt_brightness.xml`,
  `KompaktService` (`LightCurve.kt`).
- **The light answers in about half a second.** The automatic brightness
  believed a change of light only once its ten-second average of the sensor
  had crossed, 3 to 4 seconds after the sensor itself had reported it. The
  averages are now two seconds and half a second. And it ignored any new
  level less than a tenth brighter or a fifth dimmer than the current one,
  so the light stuck on a row's number between rows and many taps on the
  curve page did nothing; every change now applies.
  `patches/kompakt/frameworks_base/0146`,
  `vendor/kompakt/overlay/frameworks/base/core/res/res/values/kompakt_brightness.xml`.
- **The always-on display repaints as often as you choose.** Kompakt app,
  Display, Always-on display refresh: Auto, 1, 5, 10 or 60 minutes, on the
  clock (5 minutes repaints at 6:05, 6:10). Auto is as before: the clock every
  minute and a notification at once. With a number, a notification waits for
  the next repaint too. Each repaint wakes the phone for about 2 seconds, so
  fewer repaints are less drain.
  `KompaktService` (`KompaktActivity.kt`),
  `patches/kompakt/frameworks_base/0156`.
- **No Auto mode.** It ghosted badly after scrolling; a phone or app set to
  Auto starts on Fast + dither. Its tile is gone too. `KompaktService`
  (`Hardware.kt`, `Tiles.kt`).
- **Quality redraws faster and cleans the whole screen half as often.** The
  Quality mode leaves unchanged pixels undriven (the gu16 waveform) and runs a
  full clean every 48 partial refreshes instead of 24, the combination that
  tested best for reading. Text uses it too, so a small change no longer
  re-flashes the text around it.
  Needs our vendor. `KompaktService` (`Hardware.kt`).
- **A mode or a speed changed in the Kompakt app gets
  a black refresh,** as a mode picked on a tile does. `KompaktService`
  (`KompaktActivity.kt`).
- **The manual refresh reaches full black at any Fast mode speed:** below 7 it
  runs at 7 and the speed comes back after. `KompaktService` (`Flash.kt`).
- **Dither pattern settings.** Kompakt app → ⋮ → Advanced.
  - **Dither pattern:** Normal (Mudita's), Pattern, Hybrid or Noise (blue
    noise) for Fast + dither.
  - **Dither brightness:** 0 to +3, lightens the dark greys of Pattern,
    Hybrid and Noise so photos keep their shadows; text keeps its weight.
    Shown only while one of those is the pattern.
  - **A dither pattern per app**, a row in the app's sheet under its mode,
    shown only for modes with dots. Default follows Advanced.
  - **The app's e-ink sheet** reads top to bottom: Follow master mode, the
    modes, Dither pattern, then Invert colours.
  - The speed rows and Dither pattern each have **Reset to default**.
  - On Advanced the ⋮ button becomes **×**, which closes it, so the page no
    longer passes for the tab it was opened from.
  - Both need our vendor and come back after a restart.
  `KompaktService` (`Hardware.kt`, `KompaktActivity.kt`).
- **The screenshot preview has an outline,** and the copied text preview too.
  The frame was the page colour and did not show on a white screen.
  `vendor/kompakt/overlay-static` (SystemUI).

### Settings

- **Paging back returns to the same page.** Swiping down and up in a settings
  list moved it a row each time, so a setting could slide onto the next page.
  The same fix is in Contacts, Phone, Calendar's agenda, Music, Files, Camera
  settings and the other Settings pages.
  `patches/kompakt/packages_apps_Settings/0007`, `packages_apps_Contacts/0008`,
  `packages_apps_Dialer/0006`, `packages_apps_Etar/0009`, `packages_apps_Twelve/0014`,
  `packages_apps_DocumentsUI/0006`, `packages_apps_Aperture/0006`,
  `frameworks_base/0125`.
- **Frame rate cap:** Kompakt app → ⋮ → Advanced → Frame rate: 60, 30, 15 or 10 fps;
  60 by default.
  A lower rate makes apps draw no more often than that, which saves processor
  work the panel cannot show. Touch is still read 60 times a second, so swipes behave as at
  60 fps. Restarts the phone. By Jackson Goode.
  Scrolling a page at 10 fps took about a quarter less battery than at 60
  (235 against 317 mA) with the same 6 panel updates a second; 15 fps saved
  about a fifth.
  `patches/kompakt/frameworks_base/0130`, `KompaktService`.
- **Updates per full refresh:** Kompakt app → ⋮ → Advanced →
  Updates per full refresh sets how many small updates the screen takes before it
  redraws the whole page once: 6, 12, 24 or 48. 24 by default, for every mode (Text
  and Quality used to run at 48). It clears ghosts in Text and Quality; the Fast
  modes need the flash.
  `KompaktService`.
- **One row for every setting in the Kompakt app.** Every setting is an icon,
  its name in a heavier weight, one line under it saying what it does, and its
  switch, value or arrow at the right, with nothing drawn around it. Only what
  you pick or press keeps an outline: the mode circles, the chips, the buttons.
  Headings are small bold capitals with inkOS's dashes running to the right edge, and the longer
  explanations are behind the info icon. The per-app list shows each app's
  monochrome icon, the symbol alone in ink, with its mode under the name. Display
  width is a sheet with a Reset to default. Same text edge, same spacing, on
  every page and in every sheet. `KompaktService` (`KompaktActivity.kt`).
- **The notification expand arrow stands alone,** without its pill and padding,
  and the first line of a notification has more room. `patches/kompakt/frameworks_base/0129`.
- **Holding a Kompakt tile opens the Kompakt app** instead of its App info.
  `KompaktService` (`AndroidManifest.xml`).

### Recents

- **"No recent items" shows only on its white background**, never over the
  home screen before it, or left behind when the background does not come.
  `patches/kompakt/packages_apps_Launcher3/0006`.
- **Swiping a task card up in Recents moves nothing.**
  `patches/kompakt/packages_apps_Launcher3/0007`, `patches/kompakt/build_release/0001`.
  - The card stays put and its outline turns to dashes in eight steps, from the
    bottom edge up.
  - Let go when it is all dashes, or flick up, to dismiss it; earlier, it turns back.
  - No spring, no zoom-out of Recents while you drag.

### Notification light

- **The light's colour is picked on one bar of named colours.** The colour
  square is gone. The bar holds 36 hues; a light slider of the same height
  below goes from the pure colour to white, and the picked colour is named
  above. Brightness keeps its own setting.
  `patches/kompakt/packages_apps_LineageParts/0006`.

### Sound

- **A car AUX cable no longer opens the voice assistant or rewinds.** A car
  AUX input looked like a headset with its button held down, so plugging it in
  with a media app open started the assistant and skipped back. A button press
  that starts as the cable goes in is now ignored; a real headset button works
  as before.
  `patches/kompakt/frameworks_base/0127`.
- **No chime on a screenshot.** `patches/kompakt/frameworks_base/0158`.

### Buttons and gestures

- **Both flashlights at once.** A Both flashlights lock screen shortcut,
  beside Warm flashlight, and Both for the power button light (Kompakt app →
  Settings → Power button light) and the fingerprint actions. Either light on
  turns both off. `patches/kompakt/frameworks_base/0148`,
  `vendor/kompakt/KompaktService`.
- **Short up swipes on the fingerprint sensor stay short.** A short swipe that
  went deep counted as a long one; an up swipe now has to be fast too.
  `vendor/kompakt/KompaktService` (`FingerScroll.kt`).

### Apps

- **Katapult 1.7 update:** Google's At a Glance weather shows again.
  `vendor/kompakt/prebuilt/Katapult.apk`.
- **inkOS 0.7 update,** the 14 November build. `vendor/kompakt/prebuilt/inkOS.apk`.
- **inkOS ships compiled,** as Katapult does. It ran from its APK, interpreted
  until Android compiled it overnight on the charger, so the home screen was slow
  after every update. Its two optional libraries are now declared, which lets the
  build precompile it. `vendor/kompakt/Android.mk`.
- **Music follows LineageOS's latest Twelve**, with its new album and
  playlist actions (shuffle, add to queue, play next, play all) as four
  outlined buttons. `patches/kompakt/packages_apps_Twelve`,
  `vendor/kompakt/overlay-static` (Twelve), `local_manifests/overrides.xml`.
- **Clock: the settings icon shows in light mode.** It was white on the
  white header. `patches/kompakt/packages_apps_DeskClock/0007`.
- **Messaging: a Show avatars switch** in its settings, on by default. Off, no
  avatar is drawn in the conversation list or in a conversation. In a
  conversation the avatar is smaller (36dp instead of 48dp), and sent messages
  have a dashed outline where received ones are solid.
  `patches/kompakt/packages_apps_Messaging/0004`,
  `vendor/kompakt/overlay-static` (Messaging).
- **Camera: the frame on screen matches the photo or video.** In 720p and
  1080p video the screen showed a 4:3 picture while the file was 16:9, so the
  video lost what the frame showed above and below. The preview now has the
  shape of what is saved. `patches/kompakt/packages_apps_Aperture/0007`.
- **Camera: photos are always full size.** A 16:9 photo was the camera's
  largest native 16:9 size, 1920×1088 (2 MP), not the full photo cut down.
  Photos are now always 4:3 at 3264×2448 and the aspect ratio button is gone.
  `patches/kompakt/packages_apps_Aperture/0007`.
- **Camera: video stabilization is off.** The camera has no optical
  stabilization (OIS), and the processor cannot run electronic
  stabilization (EIS) without dropping frames: videos with it jumped. Its
  switch is gone from the settings. The recording timer also redraws once
  a second instead of about 16 times.
  `patches/kompakt/packages_apps_Aperture/0008`.
- **The emergency dialer follows dark mode.** It took its colours from the
  lock screen wallpaper, so a dark wallpaper made it black in light mode while
  the emergency information it opens stayed white. It is now white in light
  mode and black in dark mode, with a solid background and an outlined call
  button instead of the green one. The emergency information box is outlined
  in both modes, with no grey fill, and takes less height, so the call button
  no longer sits on the 0. `patches/kompakt/packages_services_Telephony/0001`.

## 1.2 (2026-10-20)

System build 379, with boot 275 and vendor 297 (Global) / 297-usa (USA).

### Modem

- **Every package carries its region's modem firmware**, as MuditaOS updates do.
  - Global: V236.P8. USA: V236.P6 (MuditaOS 1.6.1, unmodified).
  - The phone keeps one modem per A/B slot. Global MuditaOS shipped P6 until
    1.4.0, so many Global phones still had P6 in one slot.
  - An install landing on that slot ran Global software on the old modem, and
    calls failed (IMS never registered).
  - The build checks the modem in each finished package against its vendor's
    region.

### Calls

- **Call volume goes properly quiet, in six steps.** `patches/kompakt/device_phh_treble/0014`,
  `vendor/kompakt/kompakt.mk`, KompaktDevice's vendor.
  - Six steps (five before): -28, -21, -15, -8, -2 and +5 dB. The loudest is
    unchanged; a new phone starts on the fourth.
  - phh's MtkInCallService is gone. It pushed the volume to MediaTek's audio
    HAL on a scale this phone does not have, fighting the HAL's own volume.
- **One volume slider during a call.** The second, unlabelled media slider is
  gone. `patches/kompakt/frameworks_base/0106`.
- **Call button labels are whole** (Record call, Add call, Hold).
  `patches/kompakt/packages_apps_Dialer/0004`.
- **Create IMS APN adds nothing when the carrier already has an IMS APN.** A
  second one could break calls and data. `patches/kompakt/treble_app/0004`.

### Mobile network

- **The modem hears what MuditaOS told it.** `patches/kompakt/frameworks_opt_telephony/0002`,
  `vendor/kompakt/mtkradioex`.
  - MuditaOS runs MediaTek's own telephony layer, which keeps the modem
    informed and answers its requests.
  - The modem's data retry count is reset at each new attempt, so it cannot
    run out and block an APN.
  - Android acts when the modem reports that reset or asks for the attach APN
    again.
  - The modem gets the service state, mobile data, roaming and the data SIM.
  - Aimed at networks lost on Verizon, T-Mobile US and Orange France.
- **Verizon: data, SMS and calls work.** `patches/kompakt/packages_apps_CarrierConfig/0001`.
  - No wait for VoLTE provisioning, as on MuditaOS.
  - A new carrier config version, so a phone updating from 1.1 loads it
    without clearing Phone Services storage.
- **Orange France** attaches with IPv4 and IPv6, not IPv6 only.
- **The modem's power saving matches MuditaOS**: it no longer switches with every
  screen and charger change. `patches/kompakt/frameworks_opt_telephony/0004`.
- **Mobile data reconnects when the network ends it**, on Wi-Fi too, so MMS
  goes out. The modem's report that a connection ended now reaches Android, as
  on MuditaOS; before, the connection stayed shown as connected until mobile
  data was turned off and on. `patches/kompakt/frameworks_opt_telephony/0005`.
- **Mobile data after Wi-Fi**: when mobile data takes over and its connection has
  gone dead underneath, it reconnects by itself instead of staying dead until
  mobile data is turned off and on. It is checked again every 30 seconds while
  in use, so a connection that dies in use reconnects too.
  `patches/kompakt/frameworks_opt_telephony/0003`.
  `patches/kompakt/vendor_apn/0002`.
- **SIMs opens with no SIM inserted.** The row reads No SIM and opens the
  SIMs page, where the SIM 2 slot switch and Add eSIM are; before, it jumped
  into the eSIM download or was greyed out, so the eSIM could not be selected
  without a physical SIM. `patches/kompakt/packages_apps_Settings/0004`.
- **eSIM on the SIMs page, in MuditaOS's words.** A row reads **Switch to eSIM
  mode** (or **Switch to SIM 2 mode**) and asks before it restarts the phone. In
  eSIM mode one row, **Add eSIM** or **eSIM** with the carrier, opens OpenEUICC. Android's Add SIM row is gone: it
  appeared only on some visits, stayed after an eSIM was on, and left a new
  eSIM off. `patches/kompakt/packages_apps_Settings/0005`.
- **A downloaded eSIM is turned on.** OpenEUICC enables the new profile when its
  download finishes, as Android's own flow does. `patches/openeuicc`.

### Sound

- **Quieter lowest steps for ring and notifications.** Step 1 goes 45.7 dB
  below full volume (Mudita's curve: 29.7 dB). Full volume is unchanged.
  KompaktDevice's vendor.
- **30 media volume steps** instead of 15. The lowest step is half as loud.
  `ro.config.media_vol_steps` in `vendor/kompakt/kompakt.mk`.

### Notification light

- **The notification light is LineageOS's own.** `patches/kompakt/hardware_lineage_interfaces/0001`,
  `0002`, `lineage_sdk/0002`, `packages_apps_LineageParts/0004`, `0005`,
  `vendor/kompakt/KompaktService/NOTIFICATION-LED.md`.
  - Settings → Notifications → Notification light: colour per app,
    brightness, pulse length and speed.
  - Colours mix (orange shows as orange, not red), and a solid light is solid.
  - The brightness preview lights the LED at the level it shows.
  - Brightness dims "Always on" only. A pulsing light runs at full
    brightness: the PMIC's breath mode cannot be dimmed on this LED.
  - LineageOS drives the LED through its lights HAL; the Kompakt app no
    longer does. LED colours set in the Kompakt app on 1.1 are gone.
  - Needs KompaktDevice's 1.2 boot and vendor images.

### Lockscreen and always-on display

- **The AOD clock is the lockscreen clock**: same font style, no animation
  when tapped or when a charger is plugged in. `patches/kompakt/frameworks_base/0048`.
- **The lockscreen clock digits are sharp.** Google Sans Flex's roundness was
  turned up by default, which blurred the digits. `patches/kompakt/frameworks_base/0091`.
- **AOD shows what is current when it starts.** `patches/kompakt/frameworks_base/0062`.
  - A missing notification icon or the quick access buttons could stay until
    the next minute.
  - AOD now refreshes the whole lockscreen when it starts.
- **AOD updates when its content changes**, at most every 10 seconds: a late
  notification icon, a battery step, an expired fingerprint message.
  `patches/kompakt/frameworks_base/0063`.
- **The lockscreen shows only the notifications that fit.** The next one was a
  thin sliver with a small box holding a dot. `patches/kompakt/frameworks_base/0054`.
- **Lockscreen notifications have round bottom corners.** `patches/kompakt/frameworks_base/0076`.
- **4x4 and larger patterns unlock.** The lock screen always drew a 3x3 grid.
  `patches/kompakt/frameworks_base/0077`, `0078`.
- **The big clock no longer fades** when a notification arrives and the small
  clock takes its place, or back. `patches/kompakt/frameworks_base/0089`.
- **With no lock screen, its clock no longer shows over the home screen** for a
  moment on every wake. `patches/kompakt/frameworks_base/0112`.
- **The PIN pad and the lockscreen switch without animation.** The status bar,
  shortcuts and Emergency button came back late, and the message faded.
  `patches/kompakt/frameworks_base/0090`.
- **Black lockscreen text on any mostly light wallpaper.**
  `persist.wallpapercolors.threshold=50`, `max_dark_area=100` in `vendor/kompakt/kompakt.mk`.
  - Android allowed dark text only when under 5% of the wallpaper is dark, so
    ink drawings got white text.
  - Set the wallpaper again once after updating.
- **No widget hub on the lockscreen.** Its Add widgets button did nothing.
  `patches/kompakt/vendor_lineage/0003`.
- **Prevent accidental wake-up** (Settings → Display), on by default.
  `patches/kompakt/frameworks_base/0052`, `0056`, `0057`, `vendor/kompakt/overlay`.
  - A covered proximity sensor keeps Home from waking the phone, and AOD stays
    on. Turn it off in the same place.
  - Back and Recents no longer vibrate while the screen is off.
- **Warm flashlight.** `patches/kompakt/frameworks_base/0100`, `0101`, `vendor/kompakt/KompaktService`.
  - A Warm flashlight lock screen shortcut (Wallpaper & style → Lock screen →
    Shortcuts), beside the cold flashlight.
  - The power button's torch can switch the warm light: Kompakt app →
    Settings → Power button light.
- **An unlock can no longer freeze the home screen.** If Android is never told
  an unlock finished, it ends by itself after 3 seconds.
  `patches/kompakt/frameworks_base/0103`.

### Notifications and the shade

- **The shade turns pages.** `patches/kompakt/frameworks_base/0082`-`0084`, `0086`.
  - The list stays still under the finger and jumps a page on release,
    breaking between notifications.
  - No shelf: the next notification shows past the edge, and Clear all,
    history and settings stay pinned at the bottom.
  - Dragging down on a notification turns the page; the chevron expands it.
- **Lock screen notifications that fit are shown.** A grouped notification
  (Google's weather, a Signal group) under another one was hidden although
  there was room. `patches/kompakt/frameworks_base/0113`.
- **The shade stays at the top after a notification is closed over the lock
  screen.** It dropped to the middle, with Clear all under the rows.
  `patches/kompakt/frameworks_base/0114`.
- **The PIN pad is quicker.** A key no longer turns black when pressed, and a
  digit shows as a dot at once instead of a shape that turns into one.
  `patches/kompakt/frameworks_base/0116`.
- **The PIN pad opens whole on a swipe.** The keys no longer show over the
  lock screen before the white background. `patches/kompakt/frameworks_base/0117`.
- **The last lock screen notification shows when all of them fit.** It was
  hidden whenever nothing overflowed, so two or three notifications showed one
  fewer. `patches/kompakt/frameworks_base/0118`.
- **Lock screen notifications appear in place on a wake.** They showed under
  the always-on icons first and then moved up under the clock.
  `patches/kompakt/frameworks_base/0115`.
- **The shade opens whole.** `patches/kompakt/frameworks_base/0079`-`0081`, `0096`.
  - The notifications and Clear all arrive together.
  - The first pull after unlocking no longer grows and reorders the list.
- **Swiping a notification away moves nothing.** `patches/kompakt/frameworks_base/0085`,
  `vendor/kompakt/overlay` (`config_showNotificationGear`).
  - The card stays put and its outline turns to dashes in eight steps.
  - Let go when it is all dashes to dismiss it; earlier, it turns back.
  - No fade, no magnetic swipe, no gear and snooze menu behind the card (long
    press still opens its settings).
- **Notifications open to show their buttons** (Reply, Mark as read, Dismiss).
  The top notification still does not open by itself. `patches/kompakt/frameworks_base/0060`.
- **The expand and reply arrows are visible**: a white pill with an ink
  outline, and a solid send arrow. `patches/kompakt/frameworks_base/0065`.
- **Monochrome notification icons** where the app has a monochrome icon.
  `patches/kompakt/frameworks_base/0066`.
- **A heads-up sits 16dp from the top**, the same as from the sides; it was 8dp, which
  looked cramped where the status bar is hidden.
- **No lines above a heads-up.** Hidden notifications behind it left their
  outlines. `patches/kompakt/frameworks_base/0083`.
- **The Media settings are gone.** They only applied to the shade's media
  player, which was already off in 1.1. `patches/kompakt/packages_apps_Settings/0003`.
- **Borders are one weight: 2 px**, in quick settings, the brightness slider,
  the footer buttons and Messaging. A selected message bubble is 4 px.
  `patches/kompakt/frameworks_base/0097`, `packages_apps_Messaging/0001`,
  `vendor/kompakt/overlay-static` (Messaging).

### Status bar and Quick Settings

- **The status bar starts and ends 16dp from the edges**, like the
  lockscreen (was 26dp and 28dp). `device_phh_treble/0013`, `frameworks_base/0073`,
  `vendor/kompakt/overlay`.
- **The status bar stays still when the shade opens or closes.**
  `patches/kompakt/frameworks_base/0069`-`0072`, `0093`, `0094`, `0105`.
  - It no longer empties out and comes back in steps.
  - The shade header draws the clock, icons and battery where the status bar
    does, at the same clock weight, after a boot too.
  - The header, its Wi-Fi icon and Clear all arrive with the panel.
- **Camera and microphone show only the dot.** `patches/kompakt/frameworks_base/0107`,
  `system_animation_ongoing_dot.xml` in the SystemUI overlay.
  - No chip sliding in first.
  - Black in light mode, white in dark mode, with a thin ring of the other
    ink so it shows on the camera's viewfinder.
  - A little further from the edge.
- **A Quick Settings tile per e-ink mode.** `vendor/kompakt/KompaktService`.
  - Fast, Fast soft, Fast + dither, Text, Quality, Auto, beside the E-ink tile
    that steps through them.
  - A tap switches to that mode; the current mode's tile is on.
- **The e-ink mode tiles have their own group** in the tile editor, E-ink
  modes. `patches/kompakt/frameworks_base/0108`.
- **The tile editor's header is one compact row.** The title sat in a 64dp
  bar with padding, and the hint centred in 48dp below it: air above and
  below both. `patches/kompakt/frameworks_base/0109`.
- **A Bars battery style**, as on MuditaOS: up to four bars, one per 25%. It
  takes the Dotted circle slot in Battery status style.
  `patches/kompakt/frameworks_base/0088`, `vendor/kompakt/overlay-static` (LineageParts).

### Volume dialog

- **The older volume dialog is back.** `patches/kompakt/frameworks_base/0061`, `0064`, `0067`, `0068`.
  - One outlined pill with a pill slider, instead of Android 16's boxed slider.
  - The empty part of the slider is outlined, not filled, with no shadow.
  - A sixth smaller, with a longer slider.

### E-ink

- **The same default temperature as MuditaOS (+11).** `vendor/kompakt/KompaktService`.
  - The temperature correction defaults to +11, the driver's and MuditaOS's
    value. 1.1 set 0 at every boot.
  - A phone with 0 saved moves to +11 once.
  - A changed offset applies straight away and is kept after a reboot.
- **Every lock clears the panel**, as on stock; it ran at every eighth lock,
  leaving imprints on the sleep screen. `LockFlash.kt`.
- **A custom sleep picture is back right after a reboot**, not only after the
  first unlock. `SleepImage.kt`.

### Animations

- **Animations off covers more.** `patches/kompakt/frameworks_base/0049`, `0053`,
  `0058`, `packages_apps_Launcher3/0002`, `vendor/kompakt/overlay-static` (Dialer).
  - SystemUI and Recents animations built on androidx animators.
  - Older view animations in every app: the dialpad, sliding menus, pages
    that snap into place.
- **Animations are off and cannot be turned on.** The Remove animations switch
  and the three animation speed options in Developer options are gone, and the
  window manager ignores any speed above zero, from any app or from adb.
  `patches/kompakt/frameworks_base/0161`, `patches/kompakt/packages_apps_Settings/0010`.
- **Going home no longer flashes black** with animations off.
  `patches/kompakt/frameworks_base/0098`.
- **No touch ripples**, in any app. D-pad focus is a black or white outline
  and shows only when moving with the D-pad. `patches/kompakt/frameworks_base/0051`, `0059`.
- **No wallpaper zoom** when the shade, Recents or an app opens.
  `config_wallpaperMaxScale` in `vendor/kompakt/overlay`.
- **Recents no longer leaves an app card on the home screen.**
  `patches/kompakt/packages_apps_Launcher3/0005`.

### Speed

- **Precompiled apps are used again.** `vendor/kompakt/kompakt.mk`.
  - The GSI compiled for the userfaultfd GC, which the 4.19 kernel cannot
    run, so ART threw that code away and apps ran interpreted.
  - The build now compiles for the collector the phone uses.
  - Settings, Phone, Contacts, Messaging, the keyboard, Calendar, Clock and the
    Kompakt app are compiled in full.
  - SystemUI is about a quarter faster, and apps launch 5-15% faster.
- **Swiping and scrolling are smoother.** KompaktDevice's vendor
  (`vendor/scripts/apply-power-hints.sh`).
  - Each touch holds the CPU at 1.075 GHz or more for a second, as MuditaOS
    does while scrolling.
  - Swiping in Settings: the CPU was below that 46% of the time, now 11%;
    janky frames 26% before, 20% now.

### Battery

- **Battery usage shows real numbers.** `vendor/kompakt/overlay` (`power_profile.xml`).
  - Mudita's vendor ships Android's placeholder profile, so the page was
    empty on stock too.
  - The profile uses the Infinix X626's figures for the same chip and this
    phone's gauge for the screen and sleep.
  - Capacity 3037 mAh, what the phone charges the cell to (rated 3300 mAh at
    4.45 V, charged to 4.34 V).
- **Battery saver no longer turns on dark theme.** `vendor/kompakt/overlay`
  (`config_batterySaver_full_enableNightMode`).

### Fonts

- **A system font choice.** `patches/kompakt/frameworks_base/0087`, `vendor/kompakt/fonts`.
  - Google Sans (the default), Roboto, Manrope, Noto Serif, Source Serif, Lato
    or JetBrains Mono.
  - Kompakt app → Style → Font. The phone restarts to apply.
  - The Font list shows each name in its own font.
  - Settings, the shade and every app without its own font follow it.
  - Google Sans is now Google Sans everywhere, not LineageOS's mix of Google
    Sans and Roboto.
  - Titles keep the title weight, body text stays regular.
  - Letters a font lacks come from the font it replaces.
  - The lock screen clock follows it, and the clock's width slider (Wallpaper &
    style → Clock) sets its weight in every font: each step picks the nearest
    weight the font has. `patches/kompakt/frameworks_base/0111`.
  - Lato is Lato 2 with Medium and SemiBold. Source Serif 4 is the text cut.
    Noto Serif gains Medium and SemiBold.
  - Greek and Cyrillic: Google Sans is not offered, and Roboto is the default.
  - Chinese, Japanese, Korean, Arabic, Hindi and other languages no font
    covers: the Font row is hidden and Android's own fonts are used.
- **TrebleDroid's Font family option is gone.** It changed only some screens.
  `patches/kompakt/treble_app/0005`.

### Emoji

- **Black and white emoji by default**: Google's Noto Emoji, following the
  text colour in dark mode. `patches/kompakt/frameworks_base/0074`,
  `external_noto-fonts/0001`, `vendor/kompakt/fonts`.
  - Colour emoji: Kompakt app → Style → Emoji. The phone restarts to apply.
  - Symbols like ☺️ ❤️ ☀️ are black and white too (all 371).
    `vendor/kompakt/fonts/add-emoji-vs.py`.
  - Flags and the newest emoji stay in colour; the black and white font lacks
    them.

### Settings

- **Every page turns a page per swipe**: the Compose pages (All apps), the
  LineageOS pages, Default apps, Device diagnostics and the emergency alert
  settings. `patches/kompakt/frameworks_base/0099`, `0104`.
- **Every page has a fixed header**, no growing title.
  `patches/kompakt/frameworks_base/0102`.
- **The main page's pages line up.** The same space above the first row on
  every page, the last one included. `vendor/kompakt/overlay-static`,
  `patches/kompakt/packages_apps_Settings/0001`.
- **A search result opens at its setting**, at the top of the page.
  `patches/kompakt/packages_apps_Settings/0001`.
- **Monochrome app icons** in All apps, app info, battery usage and the other
  app lists, where the app has one. `patches/kompakt/frameworks_base/0095`,
  `packages_apps_Settings/0001`.
- **All apps scrolls** without tapping the search box first.
  `patches/kompakt/frameworks_base/0055`.
- **The search bar has a 2px outline.** `vendor/kompakt/overlay-static` (Settings, `search_bar.xml`).
- **"Passwords & accounts"** fits one line. `vendor/kompakt/overlay-static`.
- **Hidden: Night Light and Extra dim** (they only turned whites grey) and
  **Lift to wake** (the sensor hub has no lift algorithm).
  `vendor/kompakt/overlay`, `patches/kompakt/packages_apps_Settings/0002`.
- **Hidden on the Lock screen page: Widgets on lock screen** (the feature is
  gone) and the **When to show** heading, which had no rows under it.
  `patches/kompakt/vendor_lineage/0004`,
  `patches/kompakt/packages_apps_Settings/0006`.

### Dialogs

- **Material dialogs get the dialog border** (Calendar and other Material 3
  apps). `patches/kompakt/frameworks_base/0050`.
- **Permission prompts in dark mode** are black with a white icon.
  `vendor/kompakt/KompaktPermissionControllerOverlay`.

### Apps

- **Phone:** `vendor/kompakt/overlay-static` (Dialer), `patches/kompakt/packages_apps_Dialer/0001`, `0003`, `0005`.
  - Mute, Speaker and the other call buttons show when they are on.
  - The answer button and the dialpad button are outlined, with no shadow;
    the dialpad button is a rounded square, as the Calendar and Messaging
    buttons.
  - The selected tab's name is black; the search hint is solid.
  - Recents, Contacts and search results turn a page per swipe.
- **Contacts:** `patches/kompakt/packages_apps_Contacts/0002`-`0007`, `vendor/kompakt/overlay-static`.
  - The add button is a rounded square, as in Calendar and Messaging.
  - The list turns a page per swipe.
  - A contact opens full screen, with a status bar in the page colour.
  - Without a photo: the placeholder icon is drawn in ink, so the name and buttons stay readable.
  - Over a photo: the name on a white strip, outlined icon circles.
  - The menu: no grey, no separators, the selected item a pill.
  - Letter avatars and dialogs follow the mode.
- **Messaging:** `patches/kompakt/packages_apps_Messaging/0002`, `0003`.
  - Dialog buttons are visible in both modes.
  - Start chat is the same outlined square as Calendar's add button.
- **Calendar:** `patches/kompakt/packages_apps_Etar/0002`-`0008`, `vendor/kompakt/overlay-static` (Etar).
  - Dialogs and pickers are white or black, not grey.
  - Events are black (white in dark mode), not the account colour.
  - A swipe changes the month, week or day without scrolling; up or down in day and
    week views moves the hours a page.
  - The agenda turns a page per swipe; past days are not grey.
  - The menu is full width and opens and closes without animation.
- **Clock:** `patches/kompakt/packages_apps_DeskClock/0003`-`0006`, `vendor/kompakt/overlay-static`.
  - The alarm screen is readable in light mode.
  - Repeat days, the alarm label, the sound picker and settings are black and
    white.
  - A paused stopwatch no longer blinks.
  - The selected tab has a pill; the add button is outlined.
- **Camera:** `patches/kompakt/packages_apps_Aperture/0002`-`0005`, `vendor/kompakt/overlay-static` (Aperture).
  - Styles: Normal, B&W or Film for photos; Normal, B&W or VHS for videos.
    Applied after saving; the original is kept if a style fails.
  - VHS videos are 4:3 at 480 lines.
  - Save to SD card (Camera settings).
  - The status bar hides again after a swipe.
  - Labels follow the system font.
  - The settings page has paged scrolling under a fixed header.
- **Music:** `patches/kompakt/packages_apps_Twelve/0002`-`0011`, `0013`, `vendor/kompakt/overlay-static` (Twelve).
  - Outlined buttons, covers and mini player, with no shadows.
  - Paged scrolling in every list, the Activity rows of covers included (a
    sideways swipe); tabs change without sliding.
  - The settings page has paged scrolling under a fixed header.
  - Album and playlist covers hide on a swipe up and return at the top.
  - The player's title, artist and album use the full width.
  - Settings → Floating buttons hides Play random and the play buttons.
  - No visualizer.
  - Albums, Artists, Genres and Playlists are the tabs at the bottom, and the
    header names the page; search and a menu button for settings; the
    provider and Activity are in Settings.
  - Albums is a list with small covers, four to a page.
  - Settings → Dither covers shows album art in black and white with an
    ordered dither; covers that are not square fill their square.
  - The mini player sits right above the tabs, which get shorter while it
    shows; it appears without sliding.
  - Pages show as soon as they are built, complete, with the mini player in
    place in the same frame.
  - Coming back to the library shows the page of the lit tab; it showed
    Albums under another tab.
  - Pages change in one step, with nothing of the old page under the new one.
  - The playing song on an album page shows its title and a playing icon;
    both were white.
  - Genre, artist and playlist pages (Favorites too) have a plain header with
    no cover image, and list their albums, playlists and songs as rows; album covers are shorter,
    with a stronger fade under the name.
  - The tab labels use the system font, as in the Clock app.
  - Thinner 2px outlines, less space around the sort filter, and a thin line
    for the rest of the progress bar.
    `patches/kompakt/packages_apps_Twelve/0013`.
- **Files:** `patches/kompakt/packages_apps_DocumentsUI/0002`-`0005`.
  - Turns a page per swipe; the path and filter chips hide on the first page
    down.
  - Files, folders and chips have a 2px outline.
  - The selected place in the menu is a pill.
- **Gallery:** the selected tab has a pill. `vendor/kompakt/overlay-static`.
- **Wallpaper & style:** `patches/kompakt/packages_apps_WallpaperPicker2/0001`-`0006`.
  - Lock and home previews side by side, outlined.
  - Tap a preview or its label for that screen's options.
  - Turns a page per swipe; the first swipe up collapses the previews.
  - Tapping the clock preview does nothing; it switched between the round and
    sharp digits (pinned to sharp) and crashed the picker.
    `patches/kompakt/packages_apps_ThemePicker/0001`.
  - A swipe anywhere on the page turns a page, not only on the options.
    `patches/kompakt/packages_apps_WallpaperPicker2/0007`.
  - The Shortcuts page has no previews, and the shortcuts are four to a row.
    `patches/kompakt/packages_apps_ThemePicker/0002`.
- **Keyboard:** emoji pages stay put on a swipe, and the emoji tabs are in
  full ink. `patches/kompakt/packages_inputmethods_LatinIME/0002`.
- **eSIM manager (OpenEUICC):** the add button is the rounded square of the
  other apps, outlined, with no shadow; it was the Material accent disc with a
  shadow. `patches/openeuicc/0001`.

- **Katapult 1.7** (versionCode 8, same signing key). `vendor/kompakt/prebuilt/Katapult.apk`.
- **inkOS 0.7, build 101015** (same signing key). `vendor/kompakt/prebuilt/inkOS.apk`.

### Kompakt app

- **A new layout**, like the system apps.
  - Four tabs: Display, Offline, Style, Settings.
  - Style holds Font, Emoji and Display width.
  - The ⋮ menu opens Advanced: Temperature offset and Diagnostics.
  - An app's e-ink sheet marks Follow master mode when it has no mode of its own.
- **Hold Recents for quick settings** (Settings tab, off by default). Holding
  it again closes them. `patches/kompakt/frameworks_base/0092`, `0110`.
- **Brightness on/off for fingerprint gestures**: switch the front light off
  and back to its last level, shared with inkOS's brightness gesture.
- **Fingerprint Switch mode goes through every enabled mode**, not only the
  top two.
- **Refresh on unlock works reliably.** The flash lasts longer (it was 180 ms
  and often did not show); the long-press refresh uses it too.
- **Security & privacy no longer flags Per-app e-ink mode.** It declares
  itself an accessibility tool.
- **The app shows the current e-ink mode when brought back.** A mode changed
  from a Quick Settings tile or the fingerprint sensor while the app was in the
  background left the old mode highlighted; the page is rebuilt on resume.
  `KompaktActivity.kt`.
- **An app's own e-ink mode comes back after an unlock.** meink switches to A2
  on every wake and the screen-on re-apply used the main mode, while the
  per-app watcher saw the same app again and did nothing, so a reader in Text
  stayed in Fast until it was reopened. A fingerprint unlock sends `USER_PRESENT`
  before `SCREEN_ON`, so both now ask `isKeyguardLocked`: locked gets the main
  mode, unlocked the app in front its own. The refresh flash (long press home, refresh on unlock) is
  a window of ours that the watcher took for an app switch, leaving the app in
  the Kompakt app's mode; the watcher now ignores it. `EinkAppWatcher.kt`,
  `OfflineWatcherService.kt`, `Flash.kt`.
- **An app keeps its own e-ink mode while the keyboard is open.** The watcher
  took the newest window for the app in front, and the keyboard's window (its
  package has no mode of its own) switched the browser from Fast dither to Text
  three seconds after it opened, as the log showed. The app in front is now the
  top activity, so the keyboard or a dialog of another app is not an app switch;
  per-app invert had the same flaw. `EinkAppWatcher.kt`.
- **Fingerprint taps and holds keep the screen on.** Swipes are injected input
  and count as use, but the tap, double-tap, triple-tap and hold actions (and
  brightness swipes) ran without input, so the screen timeout kept counting.
  They now call `PowerManager.userActivity` (`DEVICE_POWER`). `FingerScroll.kt`.

### Apps that check the bootloader

- **Securize is on by default**, so banking apps see a locked bootloader.
  `vendor/kompakt/etc/init/kompakt-securize.rc`.
  - 1.0 and 1.1 switched it off.
  - Switch it off in TrebleDroid Settings → Misc.

## 1.1 (2026-10-03)

System build 288, with boot 269 and vendor 264 (Global) / 264-usa (USA).

### Calls

- **Wi-Fi calling.** An IMS or XCAP APN without `network_type_bitmask` goes to
  the modem with every network type, and an IMS APN without `profile_id` as
  profile 2. The MediaTek modem read the empty bearer bitmap as no network and
  refused the IMS PDN over Wi-Fi.
  `patches/kompakt/frameworks_opt_telephony/0001`.
- **IMS data call through the RIL.** `config_wlan_data_service_package` is
  `com.android.phone`, so the modem builds the tunnel through its own ePDG
  daemon instead of Google Iwlan. `patches/kompakt/device_phh_treble/0012`.
- **IMS and XCAP APNs** from the MuditaOS list for carriers that had none:
  955 entries, IMS for 641 networks, XCAP for 340.
  `patches/kompakt/vendor_apn/0001`.
- **4G calling forced on by default** in the Treble app, so VoLTE and Wi-Fi
  calling are available from the first boot. `patches/kompakt/treble_app/0003`.
- **Create IMS APN** shows a toast for each outcome.
  `patches/kompakt/treble_app/0002`.
- **Airplane mode keeps the radio off.** KompaktService's offline switch no
  longer powers the radio on while airplane mode is on.
  `vendor/kompakt/KompaktService`.

## 1.0

System build 281, with boot 269 and vendor 263 (Global) / 263-usa (USA).

- First release.

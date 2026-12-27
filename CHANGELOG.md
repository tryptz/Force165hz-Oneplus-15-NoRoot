# Changelog

## 1.1.6 (preview)

### Added

- Save groups of apps as presets with one shared refresh setting or a separate
  setting for each app. Switch between presets or turn one off to disarm its apps.
- Select matching apps in bulk and remember separate sort orders for each list.
- Choose **Hold 165 Hz** for a continuous request or **165 Hz on motion** for
  an experimental temporary request. Armer renews Hold when you return to the app.
- Filter the home screen by **Unarmed** to see the apps you haven't armed (issue #50).

### Changed

- **Arm all** asks before turning off an active preset in the app and the widget.
- **Presets** and **Sort** sit below search. The watchdog status takes less space.

### Fixed

- Apps you install or remove while Armer is open now update the home list and
  **Add apps** without a restart (issue #36).

## 1.1.5

### Added

- **Floating Hz counter.** Show the estimated refresh rate in any corner.
  Choose an update interval from 100 to 1000 ms, adjust the text size,
  color and opacity, or import a TTF or OTF font. The counter is off by
  default and needs **Display over other apps**. It works without Usage
  access or Accessibility.
- **Notification shade and Quick Settings.** Choose a refresh rate for
  both in **Settings → System refresh rates**. Detection requires the
  optional **165 Armer • Notification shade** Accessibility service.
- **Standard refresh rate setup.** A one-time prompt and a shortcut in
  Settings help you choose **Standard** in the phone's display settings.

### Changed

- **Lock screen and camera controls.** The combined 120 Hz switch is now
  two independent settings. You can choose a rate or **Auto** for each.
  The camera setting takes priority over **Arm all**. Camera detection
  still needs **Usage access**.
- **Wake and unlock animations.** Armer keeps the selected lock screen
  rate ready for wake and requests it for 900 ms after you unlock. If
  Android reports a lower rate during that transition, Armer repeats
  the request once. Always-On Display follows the phone's settings.

## 1.1.4

### Added

- **Split view and floating windows at the armed rate** (issue #32). With
  two apps on screen, in split view or with one as a floating window, the
  phone dropped to 120 Hz whatever was armed, on Standard and High alike.
  While two apps are on screen and one is armed, the app now holds the
  screen at the highest armed rate among them, and lets go when you are back
  to one app. Needs usage access to see both apps. While it holds, a still
  screen does not idle down, so it costs a little battery for as long as the
  split lasts.

### Changed

- **Help page rewritten.** Six short cards on using the app (getting
  started, lock screen and camera, usage access, battery, checking it works,
  troubleshooting) instead of eighteen on its internals. The internals are in
  the README and `tool/tx-tables.md`. The Usage access rows in Settings now
  also say it is used for the camera, split view and floating windows.

## 1.1.3

### Fixed

- **Screen-off animation at 120 Hz** (issue #31). With *Lock screen and
  camera at 120 Hz* on, the animation of the screen going off (most visible
  as the clock moving into the Always-On display) still ran at 60. The hold
  only began once the screen was fully off. It now begins as the screen
  starts going off, as soon as the panel changes mode.

## 1.1.2

### Added

- **Camera at 120 Hz** (issue #28). On Standard the camera's buttons and
  menus ran at 60 (its viewfinder is 60 on either mode). The lock-screen
  switch now covers the camera too, renamed **Lock screen and camera at
  120 Hz**: the same 120 Hz hold while the camera is on screen, released when
  you leave it. The camera half needs usage access to see the camera.

## 1.1.1

### Added

- **Lock screen at 120 Hz** (issue #26), in Settings. On ColorOS the phone's
  own *Screen refresh rate* option caps SystemUI (app switching, the shade)
  at 120 on High, and drops the lock screen to 60 on Standard. With the phone
  on Standard and this on, the app holds a 120 Hz display vote while the phone
  is locked and releases it on unlock. No adb, no permission.

### Changed

- **165 Hz idles to 33 Hz on ColorOS 17** (55 on ColorOS 16). The watchdog,
  the note on the main screen and Help now use the floor of the phone's own
  build, so motion between 33 and 65 Hz is no longer read as a still screen.

## 1.1.0

### Added

- **185 Hz.** New option in the selector, per-app picker and widget. Runs at
  185 on the OnePlus 16; on phones that top out at 165 it runs at 165.
- **简体中文.** Full Simplified Chinese translation.
- **Language switcher** in Settings: System default, English or 简体中文.
- **OnePlus 15R** (`CPH2767`) recognised as a 165 Hz phone.
- **Update checker.** Checks GitHub for a newer release once a day, or
  from **Settings → Updates**, and offers the download.

## 1.0.8

### Added

- **Home-screen widget.** The hero card — armed count, rate breakdown, fill bar
  and the rate selector — with **Arm all** and **Clear** top left and the
  measured panel rate opposite them. Resizable, and it follows the wallpaper
  like the card it mirrors. Tapping a rate sets what a sweep will arm at;
  tapping the count opens the app.

### Fixed

- The widget failed to inflate on first release of it: a plain `View` divider
  and a `setSelected` call, neither of which RemoteViews allows.

## 1.0.7

### Fixed

- Games stopped being forced: once an engine re-pinned its own frame rate, the
  watchdog never voted again on a quiet screen. It re-lands the vote every pass.
- Arm all didn't work while arming one app did. Above 8 armed apps the sweep
  cycled background packages — ~7 minutes before reaching your game, and each
  burst dropped the pin. Only the app on screen is voted now.
- The watchdog couldn't see what was on screen unless the vendor already tracked
  it as a game. Usage access fixes that (needed only above 8 armed apps).
- Disarm left an app pinned until reboot (#10).

### Changed

- Games are never parked — no ramping down the rate you picked.
- Our vote re-lands the moment the panel shows an engine took it back, and at
  most 1 s behind otherwise.
- The app on screen is registered with oiface before it's voted, so builds that
  only apply game rates to recognised games apply ours.
- Usage access row + switch in Settings, with both grant routes.
- Removed the FPS overlay's leftover "Display over other apps" permission.

### Known issue

On some builds the vote is accepted but the panel stays at 120. The log prints
`extreme=`, `vendorGame=` and `registerGame(...) added=` to show whether the
vote lost or was never eligible.

## 1.0.6

See the [release notes](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases/tag/1.0.6).

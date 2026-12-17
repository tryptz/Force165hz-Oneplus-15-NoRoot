# 165 Armer

[![latest release](https://img.shields.io/github/v/release/tryptz/Force165hz-Oneplus-15-NoRoot?label=latest&style=flat-square)](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases/latest)
[![downloads](https://img.shields.io/github/downloads/tryptz/Force165hz-Oneplus-15-NoRoot/total?style=flat-square)](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases)

Rootless per-app refresh-rate unlock for OnePlus phones: **60 / 90 / 120 / 144 /
165 / 185 Hz**. No root, no Magisk, no bootloader unlock.

### [Download the latest APK](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases/latest/download/arm165.apk)

[Release notes and older builds](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases) · [Changelog](CHANGELOG.md)

<p align="center">
  <img src="screenshot.png" width="320" alt="165 Armer app screenshot">
  <br>
  <img src="widget.png" width="320" alt="165 Armer home-screen widget">
</p>

## Features

- Pin a refresh rate per app, or arm everything at once
- Search, and filters for armed, games, user and system apps
- Home-screen widget: arm all, clear and pick the rate
- Watchdog that keeps the rate held, and restores armed apps after a reboot
- [Independent system refresh rates](#system-refresh-rates) for the lock screen, camera controls and notification shade
- Split view and floating windows kept at the armed rate
- Optional [floating Hz counter](#floating-hz-counter) with custom fonts, colors and opacity
- Smoothness test and a live log
- English and 简体中文, with a language switcher in Settings

## How to use

1. Install the APK.
2. Tap **Open display settings** and choose **Screen refresh rate → Standard**.
   If you skipped the prompt, use the first card in Armer Settings.
   Standard may show 60 Hz. Armed apps can still request higher rates.
3. Return to Armer and pick a rate at the top.
4. Tap an app to arm it, or press **Arm all**.

Usage access is only needed when more than eight apps are armed, for split
view and floating windows, or for camera detection.

## Floating Hz counter

Open **Settings → Hz counter**, turn it on and allow **Display over other
apps** for 165 Armer. Only the counter needs this permission. It works
without Usage access or Accessibility. Turn the switch off to hide it.

The **165 Hz** shown in Settings is a sample. The floating number estimates
the screen refresh rate from Android frame timing. It can differ from the
physical panel rate, especially at idle. A dash means there is no recent
reading.

- **Position and timing.** Pick any corner. The default interval is 200 ms.
  You can also choose 100, 500 or 1000 ms. Faster updates may use more power.
- **Font and size.** Pick a built-in font or import a TTF or OTF file up to
  16 MB. Armer saves a private copy. Choose 6–96 sp. Large text scales down
  to fit the screen.
- **Color and opacity.** Choose a swatch, adjust the RGB sliders or enter
  a six-digit hex color. Counter opacity affects the whole badge. Background
  opacity affects only the area behind the text.

The counter ignores touches and hides when the screen locks. Android may
limit opacity or hide the counter on sensitive screens.

## Supported phones

| Phone | Highest rate |
|---|---|
| OnePlus 16 (`PYB110`) | 185 Hz |
| OnePlus 15 (`CPH2747`, `CPH2749`, `PLK110`) | 165 Hz |
| OnePlus 15R (`CPH2767`) | 165 Hz |
| OnePlus Nord 6 (`CPH2793`) | 165 Hz |

185 Hz is offered on every phone. Where the panel tops out at 165 Hz, it
runs at 165 Hz.

Other OnePlus/OPPO phones may work if they have the `oplusscreenmode`
service. The app finds the right vendor call for each firmware at launch, and
**Settings** shows how it found it.

## Idle behaviour (LTPO)

| Selected rate | Still screen drops to |
|---|---|
| 60 / 90 / 120 Hz | ≈1 Hz |
| 144 Hz | ≈1 Hz (parks at 120 Hz while idle) |
| 165 Hz | ≈55 Hz on ColorOS 16, ≈33 Hz on ColorOS 17 |

Measured on the OnePlus 15. The OnePlus 15R has an LTPS panel, not LTPO, so a
still screen stays at 60 Hz or above whatever rate is selected.

## System refresh rates

In **Settings → System refresh rates**, tap a row to choose Auto or a supported rate.
Auto removes the request for that surface. An explicitly disabled legacy switch
keeps all three rows on Auto until you choose a rate.

| Surface | Default request | Detection |
|---|---|---|
| Lock screen, wake, unlock and screen-off animations | 165 Hz | Keyguard and display state, no extra access |
| Camera controls | 120 Hz | Foreground activity via Usage access and Android camera availability |
| Notification shade and Quick Settings | 165 Hz | Optional Accessibility service, off until enabled in Android |

The camera control rate takes precedence over Arm all for camera packages.
Its display-wide request needs both a foreground camera activity and a camera
reported busy. Armer only observes availability, never opens a camera or reads
frames. Leaving the activity or freeing the last lens drops this request.
With the camera set to Auto, the regular per-app selection applies.

The lock screen takes priority. When unlocked, the shade takes priority over
the camera, then split view. Closing a surface restores the next applicable
request. When the display is fully off, Armer keeps the requested lock rate
ready for the wake animation without polling or waking the phone. It releases
that request during non-interactive DOZE and DOZE_SUSPEND, then requests it
again as the device wakes. Armer keeps the lock rate for 900 ms after unlock
to cover the transition to the launcher or the previous app, then resumes
normal per-app handling. If Android reports a drop during that window, Armer
repeats the request once without releasing it first. Auto disables this behavior. Some firmware may
still control the earliest frames, especially when waking from Always-On Display.

For the shade, tap the Accessibility link and enable **165 Armer • Notification shade**.
Android requires window content access to enumerate windows. The service checks
the type, focus, bounds and title of system windows locally. It does not traverse
view trees, read notification text or issue gestures. Unrecognized titles or
layouts leave the underlying rate in effect. Choosing Auto stops detection.
You can revoke the service in Android Accessibility settings at any time.

On the OnePlus 15, High can limit system animations to 120 Hz. Armer checks
the phone setting when you return to Armer Settings. If the mode is hidden,
check it manually. Armer never writes this setting.
The live log shows the requested rate and the vendor reply. An accepted
`requestRefreshRateWithToken` call does not prove the physical panel reached that
rate. Check the device refresh indicator while interacting with each surface.
See [the vendor transaction table](tool/tx-tables.md).

## Notes

- Higher rates use more battery and run warmer.
- If a video app judders, arm it at 60 Hz.
- The camera viewfinder runs at 60 Hz on any setting; only its buttons and
  menus follow the refresh rate.
- An OxygenOS update can close the interface this app uses.
- If an app stays pinned after disarming, reboot.

## How it works

The app calls OnePlus's undocumented
`IOplusScreenMode.requestGameRefreshRate(package, rateId)`. No permission is
needed. Transaction numbers differ between firmware builds, so the app
reads them from the phone at launch. Known tables are in
[`tool/tx-tables.md`](tool/tx-tables.md).

## Without the app (adb / Termux)

- [`setrate.sh`](setrate.sh) pins one app or all of them over adb:
  `setrate.sh <package> [rate]`, `--clear <package>`, `--all`.
- [`install.sh`](install.sh) sets up Termux:Boot to re-pin the apps in
  `boot/apps.txt` after every reboot.
- [`tool/`](tool) holds the helper dex, the probes, and `oplus_tx_table.py`,
  which reads the transaction table out of an OTA.

## Building

```sh
cd armer-app
./gradlew assembleRelease
```

Needs JDK 17+ and the Android SDK (platform 36). The release build comes out
unsigned. Sign it with your own key using `apksigner`.

---

**Use at your own risk.** This uses an undocumented vendor interface.

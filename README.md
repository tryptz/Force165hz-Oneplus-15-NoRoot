# 165 Armer

Set a refresh rate for each app on your OnePlus. No root required.

[![latest release](https://img.shields.io/github/v/release/tryptz/Force165hz-Oneplus-15-NoRoot?label=latest&style=flat-square)](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases/latest)
[![downloads](https://img.shields.io/github/downloads/tryptz/Force165hz-Oneplus-15-NoRoot/total?style=flat-square)](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases)

**[Download APK](https://github.com/tryptz/Force165hz-Oneplus-15-NoRoot/releases/latest/download/arm165.apk)** · [1.1.6 preview notes](release-notes/1.1.6.md) · [Changelog](CHANGELOG.md)

**60 · 90 · 120 · 144 · 165 · 185 Hz**

Up to **165 Hz** on the OnePlus 15, 15R and Nord 6. Up to **185 Hz** on the OnePlus 16.

## Quick start

1. Install the APK and open **165 Armer**.
2. Tap **Open display settings** and select **Screen refresh rate → Standard**. Armed apps can still reach 165 Hz even if Standard shows 60 Hz.
3. Pick a rate and tap an app to arm it. Tap its rate badge to change the rate or tap the app again to disarm it.

## 1.1.6 preview

### Presets

Below search, open **Presets → ＋ New preset**, name the group and tap **＋ Add apps**. Choose **Global** for one behavior across the group or **Per app** to set each app separately. Tap **Save preset**, then **Use**.

**Add all** selects every app matching the current search and filter. **Deselect all** clears those matches. Tap **Done** to return to the editor. Existing per-app settings stay intact. Sort the home list, presets, members and app picker independently.

Only one preset can be active. Switching disarms apps left out of the new group. Shared apps take the new settings. **Turn off** disarms every app in the preset and keeps the preset saved. Manually armed apps outside the group keep their settings.

**Arm all** asks before turning off an active preset, including from the widget. Cancel to keep the preset running.

### 165 Hz on motion

Long-press an app and select **165 Hz on motion** for a temporary 165 Hz hold without an overlay. Grant **Usage access**. A manually selected **165 AUTO** badge stays selected through Arm all outside a preset. Motion detection is experimental. Some firmware reports little or no activity for non-game apps.

### Hold 165 Hz

Long-press an app or tap its rate badge and choose **Hold 165 Hz**. Grant **Usage access** and **Display over other apps**. A small green dot redraws every frame while the app is in front to help keep the screen at 165 Hz, even on still pages. This uses more battery and works independently of the Hz counter.

Armer renews the hold when you return to the app. **Arm all** keeps manual holds outside a preset, including from the widget. Choose a regular rate to restore adaptive refresh, or disarm the app to remove its hold. **Clear** removes all holds.

## Optional permissions

| Enable | For |
| --- | --- |
| Usage access | 165 Hz on motion, Hold 165 Hz, camera controls, split view, floating windows or more than eight armed apps |
| Display over other apps | Hold 165 Hz and the floating Hz counter |
| Accessibility | Notification shade and Quick Settings |

Regular rates allow LTPO to slow down on still screens. Firmware limits and apps that block overlays can prevent a steady 165 Hz.

## License

Copyright (C) 2026 tryptz

165 Armer is free software under the [GNU General Public License, version 3](LICENSE) (GPL-3.0-only). You can use, change and share it. If you share your own version, share its source code under the same license. It comes with no warranty.

Some parts come from other projects. See [third-party notices](THIRD_PARTY_NOTICES.md).

<p align="center">
  <img src="screenshot.png" width="320" alt="165 Armer app screenshot">
</p>

## Widget

<p align="center">
  <img src="widget.png" width="320" alt="165 Armer home-screen widget">
</p>

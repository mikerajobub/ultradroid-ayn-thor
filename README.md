# ULTRADROID for AYN Thor: dual-screen kit

**Made for the AYN Thor.** Puts a live radar, level map, HUD and settings on the Thor's bottom screen while
ULTRADROID (the unofficial Android port of ULTRAKILL) runs on the top screen.

**Based on ULTRADROID by Jamie8945.** The Android port is their work; this kit only adds the second-screen
features on top of it. ULTRAKILL itself is by Arsi "Hakita" Patala and New Blood Interactive.

| | |
|---|---|
| Device | **AYN Thor** (the only device it has been run on; other dual-screen handhelds are untested) |
| Game | the `ultrakill-v8c2.apk` port, package `com.aarongamingdev.ULTRAKILLF` |
| Loader | LemonLoader 0.6.5.1 |

**This repository contains no game.** You need your own copy of ULTRAKILL and the port. The build script takes
what it needs (HUD font, boot video) from your copy. Unofficial: not affiliated with New Blood Interactive or the
port's author. Please support the developers.

## What you get
- Bottom screen: whole-level map, radar with a different marker per enemy tier, health, stamina, speed, weapon
- Boot and loading animations, a spinning pentagram while loading and on the scoreboard
- **SETTINGS** on the bottom screen (while paused or in a menu): aim assist strength, and separate left/right
  and up/down look speed
- Aim assist that turns the camera smoothly toward enemies instead of locking the guns on (it narrows the game's
  own auto-aim), plus punch assist
- Full-resolution picture while using in-level computers and on the scoreboard, so the small text is readable
- The top face button (X on the Thor) swaps weapons; hold it for the weapon wheel
- Orange menu theme, on-screen touch buttons hidden

## You need (Windows PC)
- JDK 17
- Android SDK with build-tools 36.0.0 and platform-tools
- Python 3, then `pip install UnityPy Pillow av`
- `lemoninstaller-win-x64.zip` from https://github.com/LemonLoader/MelonLoader/releases (0.6.5.1)
- USB debugging enabled on the Thor

## Install
**Back up your saves first.** Installing over a different signature, and patching, both erase the game's data.

Run these in PowerShell from this folder. If scripts are blocked: `Set-ExecutionPolicy -Scope Process Bypass`.

1. Build your APK: `.\build.ps1 -GameApk C:\path\ultrakill-v8c2.apk`
2. `adb uninstall com.aarongamingdev.ULTRAKILLF`, then `adb install dist\ultradroid-dual-screen.apk`
3. Run the LemonLoader installer, pick ULTRAKILL and patch it.
4. Launch the game once and wait at the menu. The first start is slow.
5. `.\install-mods.ps1`, then launch the game again.
6. `adb shell pm grant com.aarongamingdev.ULTRAKILLF android.permission.WRITE_SECURE_SETTINGS`

## If something is wrong
- A smooth pentagram instead of a pixelated one, or no map in a level: the mod did not load. Close the game and
  open it again.
- Log file: `/sdcard/MelonLoader/com.aarongamingdev.ULTRAKILLF/MelonLoader/Latest.log`

## Status and known limits
- The features run on the author's Thor. A fresh install following the steps above has not been tried yet.
- Aim assist feel and the automatic sharp picture at computers and the scoreboard still want more play testing.
- The map is flat: stacked floors merge into one shape. Sand and water are left out.
- Variation switching is no longer on the controller, because the top button now swaps weapons.
- The companion's settings screen accepts developer test commands from other apps on the device.

## What is where
| Folder | Contents |
|---|---|
| `build.ps1`, `install-mods.ps1`, `tools/` | build your APK and copy the mod |
| `device/` | the built mod, slider panel and level map layouts (outlines generated from the game's level files) |
| `app/`, `mod/`, `third_party/` | built companion app, script and Frida Gadget merged into your APK |
| `source/` | source of the mod, companion app and script (building the mod needs reference DLLs from your own game) |

Third-party software: Apktool (Apache 2.0), Frida Gadget (wxWindows Library Licence).
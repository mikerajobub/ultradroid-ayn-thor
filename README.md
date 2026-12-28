# ULTRADROID for AYN Thor: dual-screen kit

**Made for the AYN Thor.** Puts a live radar, level map, HUD and settings on the Thor's bottom screen while
ULTRADROID (the unofficial Android port of ULTRAKILL) runs on the top screen.

**Based on ULTRADROID by Jamie8945.** The Android port is their work; this kit only adds the second-screen
features on top of it. ULTRAKILL itself is by Arsi "Hakita" Patala and New Blood Interactive. The enemy pictures on the
radar (`device/enemyicons`) are ULTRAKILL's own art and remain theirs.

| | |
|---|---|
| Device | **AYN Thor** (the only device it has been run on; other dual-screen handhelds are untested) |
| Game | the `ultrakill-v8c2.apk` port, package `com.aarongamingdev.ULTRAKILLF` |
| Loader | LemonLoader 0.6.5.1 |

**This repository contains no game.** You need your own copy of ULTRAKILL and the port. Unofficial: not
affiliated with New Blood Interactive or the port's author. Please support the developers.

> **The no-PC install is new.** It has run on one AYN Thor, with the game patched from a PC. LemonLoader's
> on-device installer has not been tried with it yet. Treat it as a test release, and please report what happens.

## What you get
- Bottom screen: whole-level map, radar with a different marker per enemy tier, health, stamina, speed, weapon
- Loading animations (plus the boot video with the PC build), a spinning pentagram while loading and on the scoreboard
- **Map memory**: the minimap starts dark and shows only what you have been near (inside the pentagram's ring).
  Start and exit are marked; secret places stay off the map until you find them; terminals, checkpoints, weapons,
  items and taken secrets get icons. Tap the middle of the map for the whole explored area (drag to move around it), or **i** for help.
  Unexplored ground is a gray mass of moaning faces that fades into black, closed doors stop the reveal, and floors at other heights stay out of focus
  until you land at that level. Pits show as hazard stripes, and the unfolded map
  zooms by pinching or with its + and - buttons.
- A quick 3, 2, 1 countdown after leaving the pause menu, and a slower weapon wheel (half the game's speed for it)
- **SETTINGS** on the bottom screen (while paused or in a menu): aim assist strength, and separate left/right
  and up/down look speed, map zoom, map rotation, enemy dot size,
  and the target marker's size, shape and color
- Aim assist that turns the camera smoothly toward enemies instead of locking the guns on (it narrows the game's
  own auto-aim), plus punch assist
- Below 80% on the aim slider the help gets looser: the first lock can land off the mark and the view trails
  moving enemies. At 80% and above it follows exactly
- The aim help never pulls through walls, stays with its target (a quarter second before switching unless it
  dies), and marks it with three closing points. It is gentler during the chainsaw and jackhammer melee attacks
- Full-resolution picture while using in-level computers and on the scoreboard, so the small text is readable
- The top face button (X on the Thor) swaps weapons; hold it for the weapon wheel, or double press to keep the wheel open.
  Either stick chooses; with the wheel held open, push toward a weapon and let go
- Orange menu theme, on-screen touch buttons hidden

## Install on the Thor (no PC)
**Back up your saves first.** Patching erases the game's data.

You need your copy of the port installed, an internet connection for the first start, and two downloads:

- `com.lavagang.melonloader.installer.apk` from
  [LemonLoader 0.6.5.1](https://github.com/LemonLoader/MelonLoader/releases/tag/0.6.5.1)
- `thor-mods.zip` from [this repository's releases](../../releases)

1. Install and open the LemonLoader installer, pick ULTRAKILL and patch it.
2. Launch the game once. Allow the file permission it asks for and wait at the menu; the first start is slow.
   If it closes, open it again.
3. Close the game. With a file manager, unzip `thor-mods.zip` into
   `/sdcard/MelonLoader/com.aarongamingdev.ULTRAKILLF/Mods/` (the `.dll`, the two `.dex` files and the `floors` and `enemyicons`
   folder go directly inside `Mods`).
4. Launch the game again. The bottom screen should light up.

Compared with the PC build, this has no boot video or startup warning pictures, and no separate companion
settings screen. The HUD font is copied from your installed game on first start.

## Install with a PC (the older way)
Includes the boot video. Do not add `companion.dex` to `Mods` with this build.

You need JDK 17, the Android SDK (build-tools 36.0.0 and platform-tools), Python 3 with
`pip install UnityPy Pillow av`, `lemoninstaller-win-x64.zip` from the same LemonLoader release, and USB
debugging on the Thor. Run in PowerShell from this folder.

1. Build your APK: `.\build.ps1 -GameApk C:\path\ultrakill-v8c2.apk`
2. `adb uninstall com.aarongamingdev.ULTRAKILLF`, then `adb install dist\ultradroid-dual-screen.apk`
3. Run the LemonLoader installer, pick ULTRAKILL and patch it.
4. Launch the game once and wait at the menu.
5. `.\install-mods.ps1`, then launch the game again.

## If something is wrong
- A smooth pentagram instead of a pixelated one, a blank bottom screen, or no map in a level: close the game and
  open it again.
- Log file: `/sdcard/MelonLoader/com.aarongamingdev.ULTRAKILLF/MelonLoader/Latest.log`
## Status and known limits
- The features run on the author's Thor with the PC build. The on-device patching step has not been tried.
- Aim assist feel and the automatic sharp picture at computers and the scoreboard still want more play testing.
- The map is flat: stacked floors merge into one shape. Sand and water are left out.
- Variation switching is no longer on the controller, because the top button now swaps weapons.
- The companion's settings screen accepts developer test commands from other apps on the device.

## What is where
| Folder | Contents |
|---|---|
| `build.ps1`, `install-mods.ps1`, `tools/` | build your APK and copy the mod |
| `device/` | the built mod, companion code, slider panel and level map layouts (outlines generated from the game's level files) |
| `app/`, `mod/`, `third_party/` | built companion app, script and Frida Gadget merged into your APK |
| `source/` | source of the mod, companion app and script (building the mod needs reference DLLs from your own game) |

Third-party software: Apktool (Apache 2.0), Frida Gadget (wxWindows Library Licence).
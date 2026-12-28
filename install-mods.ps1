# Copies the mod, map layouts and boot frames to the Thor. Run after LemonLoader patching and one launch of the game.
param([string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")
$mods = "/sdcard/MelonLoader/com.aarongamingdev.ULTRAKILLF/Mods"
& $Adb shell "am force-stop com.aarongamingdev.ULTRAKILLF; mkdir -p $mods"
& $Adb push "$PSScriptRoot\device\ThorCompanionMod.dll" "$mods/"
& $Adb push "$PSScriptRoot\device\thorpanel.dex" "$mods/"
& $Adb push "$PSScriptRoot\device\floors" "$mods/"
& $Adb push "$PSScriptRoot\device\enemyicons" "$mods/"
if (Test-Path "$PSScriptRoot\device\splash") { & $Adb push "$PSScriptRoot\device\splash" "$mods/" }
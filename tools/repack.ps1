<#
.SYNOPSIS
  Rebuild the ULTRADROID APK with the Frida Gadget + companion script baked in. No root needed.

.DESCRIPTION
  1. apktool decodes the ORIGINAL apk (with smali; the folder you already have was decoded with -s, which drops code)
  2. adds libgadget.so + libgadget.config.so + libhook.js.so to lib/arm64-v8a (armeabi-v7a is dropped: the Thor is arm64)
  3. patches UnityPlayerActivity.onCreate to System.loadLibrary("gadget") first thing
  4. apktool rebuilds, zipalign, apksigner signs with a local debug key

  The new signature differs from the installed one, so the installed port must be UNINSTALLED first.
  That erases the game's local data (settings/saves) - back up anything you care about first.

.EXAMPLE
  .\tools\repack.ps1 -OriginalApk C:\path\ultrakill-v8c2.apk -ApktoolJar C:\path\apktool.jar
#>
param(
    [Parameter(Mandatory)] [string] $OriginalApk,
    [Parameter(Mandatory)] [string] $ApktoolJar,
    [string] $JavaHome = "C:\Program Files\Java\jdk-17",
    [string] $Sdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string] $BuildTools = "36.0.0",
    [string] $OutApk = "",
    # The companion app built by Gradle; its code/manifest entries are merged INTO the game (one app, one package).
    [string] $CompanionApk = ""
)
$ErrorActionPreference = "Stop"
$here = if ($PSScriptRoot) { $PSScriptRoot } else { Split-Path -Parent $MyInvocation.MyCommand.Path }
$root = Split-Path $here
if (-not $OutApk) { $OutApk = Join-Path $root "dist\ultradroid-thor.apk" }
if (-not $CompanionApk) { $CompanionApk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk" }
$java = Join-Path $JavaHome "bin\java.exe"
$keytool = Join-Path $JavaHome "bin\keytool.exe"
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$gadget = Join-Path $root "third_party\frida-gadget\libgadget.so"
$config = Join-Path $root "mod\libgadget.config.so"
$script = Join-Path $root "mod\dist\libhook.js.so"

foreach ($f in @($OriginalApk, $ApktoolJar, $CompanionApk, $gadget, $config, $script, $java, $keytool, "$bt\zipalign.exe", "$bt\apksigner.bat")) {
    if (-not (Test-Path $f)) { throw "Missing: $f  (libgadget.so: run .\gradlew unpackGadget;  libhook.js.so: cd mod; npm run build)" }
}

# Short path: the game has deep asset paths and Windows' 260-char limit bites apktool.
$work = Join-Path $env:TEMP "thor-repack"
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
New-Item -ItemType Directory -Force (Split-Path $OutApk) | Out-Null

Write-Host "== decode"
& $java -jar $ApktoolJar d $OriginalApk -o $work -f
if ($LASTEXITCODE) { throw "apktool decode failed" }

Write-Host "== add gadget"
$abi = Join-Path $work "lib\arm64-v8a"
if (-not (Test-Path $abi)) { throw "Original APK has no lib/arm64-v8a" }
Copy-Item $gadget (Join-Path $abi "libgadget.so") -Force
Copy-Item $config (Join-Path $abi "libgadget.config.so") -Force
Copy-Item $script (Join-Path $abi "libhook.js.so") -Force
$v7 = Join-Path $work "lib\armeabi-v7a"
if (Test-Path $v7) { Remove-Item $v7 -Recurse -Force }

Write-Host "== patch UnityPlayerActivity.onCreate"
$smali = Get-ChildItem $work -Recurse -Filter "UnityPlayerActivity.smali" | Where-Object FullName -match "com\\unity3d\\player" | Select-Object -First 1
if (-not $smali) { throw "UnityPlayerActivity.smali not found - was the APK decoded without code?" }
$lines = [System.Collections.Generic.List[string]](Get-Content $smali.FullName)
$i = $lines.FindIndex({ param($l) $l -match '^\.method .*onCreate\(Landroid/os/Bundle;\)V' })
if ($i -lt 0) { throw "onCreate(Bundle) not found in $($smali.FullName)" }
if ($lines[$i..($i+12)] -match 'System;->loadLibrary\(Ljava/lang/String;\)V.*|"gadget"') { Write-Host "already patched" }
else {
    $j = $i + 1
    while ($j -lt $lines.Count -and $lines[$j] -notmatch '^\s*\.(locals|registers)\s+\d+') { $j++ }
    if ($lines[$j] -match '^\s*\.registers') { throw "onCreate uses .registers; patch by hand (needs a free register)" }
    $n = [int]($lines[$j] -replace '\D', '')
    if ($n -lt 1) { $lines[$j] = "    .locals 1" }
    $lines.Insert($j + 1, '    const-string v0, "gadget"')
    $lines.Insert($j + 2, '    invoke-static {v0}, Ljava/lang/System;->loadLibrary(Ljava/lang/String;)V')
    # No BOM: Windows PowerShell's "-Encoding utf8" adds one and smali rejects it.
    [System.IO.File]::WriteAllLines($smali.FullName, $lines, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "patched $($smali.Name) line $j"
}

Write-Host "== merge companion app (manifest + resources)"
$utf8 = New-Object System.Text.UTF8Encoding($false)
$mf = Join-Path $work "AndroidManifest.xml"
$m = [System.IO.File]::ReadAllText($mf)
if ($m -notmatch 'dev\.thorcompanion\.MainActivity') {
    $perms = @(
        "android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
        "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION", "android.permission.POST_NOTIFICATIONS",
        "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.WRITE_SETTINGS",
        "android.permission.WRITE_SECURE_SETTINGS")
    $permXml = ($perms | Where-Object { $m -notmatch [regex]::Escape($_) } |
        ForEach-Object { "    <uses-permission android:name=`"$_`" />" }) -join "`n"
    $theme = 'android:theme="@android:style/Theme.DeviceDefault.NoActionBar"'
    $cfg = 'android:configChanges="orientation|screenSize|screenLayout|density|fontScale|smallestScreenSize"'
    $comp = @"

        <activity android:name="dev.thorcompanion.MainActivity" android:label="Thor Companion" android:exported="true" android:taskAffinity="dev.thorcompanion" $theme $cfg />
        <!-- No launcher icon on purpose: the companion starts with the game. Settings open from its notification. -->
        <activity android:name="dev.thorcompanion.RemapActivity" android:exported="false" android:taskAffinity="dev.thorcompanion" $theme $cfg />
        <activity android:name="dev.thorcompanion.RegionEditorActivity" android:exported="false" android:taskAffinity="dev.thorcompanion" $theme />
        <service android:name="dev.thorcompanion.TelemetryService" android:exported="false" android:foregroundServiceType="specialUse">
            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Local socket server receiving game telemetry from the on-device mod" />
        </service>
        <service android:name="dev.thorcompanion.CaptureService" android:exported="false" android:foregroundServiceType="mediaProjection" />
        <service android:name="dev.thorcompanion.RemapService" android:exported="true" android:label="@string/thor_remap_service_label" android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data android:name="android.accessibilityservice" android:resource="@xml/thor_accessibility_service_config" />
        </service>
        <receiver android:name="dev.thorcompanion.BootReceiver" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
            </intent-filter>
        </receiver>
"@
    $idx = $m.IndexOf("<application")
    if ($idx -lt 0 -or $m.IndexOf("</application>") -lt 0) { throw "Unexpected manifest layout (no <application>)" }
    $m = $m.Insert($idx, $permXml.TrimStart() + "`n    ")
    $end = $m.IndexOf("</application>")
    $m = $m.Insert($end, $comp + "    ")
    [System.IO.File]::WriteAllText($mf, $m, $utf8)

    $sv = Join-Path $work "res\values\strings.xml"
    $s = [System.IO.File]::ReadAllText($sv)
    $s = $s.Replace("</resources>", "    <string name=`"thor_remap_service_label`">Thor Companion button filter</string>`n    <string name=`"thor_remap_service_description`">Lets Thor Companion block controller buttons you have disabled. It does not read screen content.</string>`n</resources>")
    [System.IO.File]::WriteAllText($sv, $s, $utf8)

    $xmlDir = Join-Path $work "res\xml"
    New-Item -ItemType Directory -Force $xmlDir | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $xmlDir "thor_accessibility_service_config.xml"), @"
<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagRequestFilterKeyEvents"
    android:canRequestFilterKeyEvents="true"
    android:description="@string/thor_remap_service_description"
    android:notificationTimeout="100" />
"@, $utf8)
    Write-Host "manifest + resources merged"
} else { Write-Host "companion entries already present" }

Write-Host "== merge companion code (decoded to smali, built together with the game)"
$compDir = Join-Path $env:TEMP "thor-companion-smali"
if (Test-Path $compDir) { Remove-Item $compDir -Recurse -Force }
& $java -jar $ApktoolJar d $CompanionApk -o $compDir -f --no-res
if ($LASTEXITCODE) { throw "apktool could not decode the companion APK" }
# Companion assets (the game's HUD font, etc.) go into the game's assets folder.
$compAssets = Join-Path $root "app\src\main\assets"
if (Test-Path $compAssets) {
    New-Item -ItemType Directory -Force (Join-Path $work "assets") | Out-Null
    Copy-Item (Join-Path $compAssets "*") (Join-Path $work "assets") -Recurse -Force
    Write-Host "companion assets copied"
}
$gameDirs = @(Get-ChildItem $work -Directory -Filter "smali*").Count
$next = $gameDirs + 1
foreach ($d in (Get-ChildItem $compDir -Directory -Filter "smali*" | Sort-Object Name)) {
    $target = Join-Path $work ("smali_classes" + $next)
    Move-Item $d.FullName $target
    Write-Host ("{0} -> smali_classes{1}" -f $d.Name, $next)
    $next++
}
Write-Host "== build"
$unsigned = Join-Path $env:TEMP "thor-unsigned.apk"
& $java -jar $ApktoolJar b $work -o $unsigned
if ($LASTEXITCODE) { throw "apktool build failed" }

Write-Host "== align + sign"
$aligned = Join-Path $env:TEMP "thor-aligned.apk"
if (Test-Path $aligned) { Remove-Item $aligned }
& "$bt\zipalign.exe" -p -f 4 $unsigned $aligned
if ($LASTEXITCODE) { throw "zipalign failed" }

$ks = Join-Path $here "debug.keystore"
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -keystore $ks -storepass thordebug -keypass thordebug -alias thor -keyalg RSA -keysize 2048 `
        -validity 10000 -dname "CN=Thor Companion Debug"
}
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:thordebug --key-pass pass:thordebug --out $OutApk $aligned
if ($LASTEXITCODE) { throw "apksigner failed" }
Write-Host "== done: $OutApk"
Write-Host "Install:  adb uninstall com.aarongamingdev.ULTRAKILLF ; adb install `"$OutApk`""

# Builds ultradroid-thor.apk from YOUR copy of the port.  usage: .\build.ps1 -GameApk C:\path\ultrakill-v8c2.apk
param([Parameter(Mandatory)][string]$GameApk, [string]$JavaHome = "C:\Program Files\Java\jdk-17",
      [string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk")
$ErrorActionPreference = "Stop"
$GameApk = (Resolve-Path $GameApk).Path
python "$PSScriptRoot\tools\prepare.py" $GameApk
if ($LASTEXITCODE) { throw "Could not read the game APK (pip install UnityPy Pillow av)" }
& "$PSScriptRoot\tools\repack.ps1" -OriginalApk $GameApk -ApktoolJar "$PSScriptRoot\tools\apktool_3.0.3.jar" `
    -CompanionApk "$PSScriptRoot\app\companion.apk" -JavaHome $JavaHome -Sdk $Sdk -OutApk "$PSScriptRoot\dist\ultradroid-dual-screen.apk"
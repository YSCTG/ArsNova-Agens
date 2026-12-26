# Environment for driving the Android emulator / adb inside this workspace.
# Dot-source it:  . .\tools\env.ps1
#
# Portable since 2026-12-26: no hard-coded machine paths. The toolchain is found from
# $env:DSHS_TOOLCHAIN, <repo>/toolchain, or a sibling dsh-mobile/toolchain; the SDK and
# JDK can also come from $env:ANDROID_HOME / $env:JAVA_HOME.
#
# Why TMP/ANDROID_EMULATOR_HOME point into the workspace: the harness file sandbox can
# deny writes to %TEMP%, and the emulator + adb server both want to write there.

$PSRoot = Split-Path -Parent $PSScriptRoot

$TcCandidates = @()
if ($env:DSHS_TOOLCHAIN) { $TcCandidates += $env:DSHS_TOOLCHAIN }
$TcCandidates += @((Join-Path $PSRoot "toolchain"), (Join-Path (Split-Path -Parent $PSRoot) "dsh-mobile\toolchain"))
$Tc = $null
foreach ($c in $TcCandidates) { if (Test-Path (Join-Path $c "android-sdk")) { $Tc = $c; break } }

if ($Tc) { $PSSdk = Join-Path $Tc "android-sdk" } elseif ($env:ANDROID_HOME) { $PSSdk = $env:ANDROID_HOME } else { $PSSdk = '' }
if (-not $PSSdk -or -not (Test-Path $PSSdk)) {
    Write-Warning "Android SDK not found (set ANDROID_HOME or DSHS_TOOLCHAIN, or keep toolchain/ next to the repo)."
}

if ($PSSdk) {
    $env:ANDROID_SDK_ROOT = $PSSdk
    $env:ANDROID_HOME     = $PSSdk
}
$env:ANDROID_EMULATOR_HOME  = Join-Path $PSRoot "build\emuhome"
$env:ANDROID_AVD_HOME       = Join-Path $PSRoot "build\avd"
$env:TMP                    = Join-Path $PSRoot "build\tmp"
$env:TEMP                   = $env:TMP

foreach ($d in @($env:ANDROID_EMULATOR_HOME, $env:TMP)) {
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}

$ADB = if ($PSSdk) { Join-Path $PSSdk "platform-tools\adb.exe" } else { "adb" }
$EMU = if ($PSSdk) { Join-Path $PSSdk "emulator\emulator.exe" } else { "emulator" }

$JDK = $null
if ($env:JAVA_HOME -and (Test-Path $env:JAVA_HOME)) {
    $JDK = $env:JAVA_HOME
} elseif ($Tc) {
    $jdkDir = Get-ChildItem $Tc -Directory | Where-Object { $_.Name -like 'jdk-*' } | Select-Object -First 1
    if ($jdkDir) { $JDK = $jdkDir.FullName }
}
if ($JDK) { $env:JAVA_HOME = $JDK }

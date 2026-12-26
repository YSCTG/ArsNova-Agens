# ============================================================
#  tools/test/consistency-check.ps1 -- 不需要 Android 工具链的静态检查（CI / 本地）
#  跑法： pwsh -NoProfile -File tools/test/consistency-check.ps1
#  1) 关键 PowerShell 脚本能在 PowerShell 7 下解析
#  2) AndroidManifest.versionName == update.json.version == AbTools.java 里的 release URL tag
#  3) AbTools.EXPECT_SHA256 == android/assets/abt.zip 的 SHA-256
# ============================================================
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) {
    throw 'consistency-check.ps1 needs PowerShell 7+. Run: pwsh -NoProfile -File tools/test/consistency-check.ps1'
}
$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Split-Path -Parent (Split-Path -Parent $Here)
$script:fail = 0
function Check($name, $ok, $detail) {
    if ($ok) { Write-Host "  OK   $name" }
    else { Write-Host "  FAIL $name -- $detail" -ForegroundColor Red; $script:fail++ }
}

# 1) scripts parse
foreach ($rel in @('build-apk.ps1', 'tools/release.ps1', 'tools/test/run-tests.ps1',
                   'tools/test/consistency-check.ps1', 'tools/fetch-lok.ps1', 'tools/env.ps1')) {
    $p = Join-Path $Root ($rel -replace '/', [System.IO.Path]::DirectorySeparatorChar)
    if (-not (Test-Path $p)) { Check "parse $rel" $false 'missing file'; continue }
    $tokens = $null; $errs = $null
    [void][System.Management.Automation.Language.Parser]::ParseFile($p, [ref]$tokens, [ref]$errs)
    Check "parse $rel" (@($errs).Count -eq 0) (($errs | ForEach-Object { $_.Message }) -join '; ')
}

# 2) version consistency
$man = Get-Content (Join-Path $Root 'android/AndroidManifest.xml') -Raw -Encoding UTF8
$upd = Get-Content (Join-Path $Root 'update.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$abt = Get-Content (Join-Path $Root 'android/src/com/arsnova/agens/AbTools.java') -Raw -Encoding UTF8
$ver = if ($man -match 'android:versionName="([^"]+)"') { $Matches[1] } else { '' }
Check 'manifest versionName present' ($ver -ne '') 'not found'
Check 'update.json.version == manifest versionName' ("$($upd.version)" -eq "$ver") "update.json=$($upd.version) manifest=$ver"
$wantTag = 'releases/download/v' + [regex]::Escape($ver) + '/abt\.zip'
Check 'AbTools.java release URL tag == version' ($abt -match $wantTag) "expected v$ver in AbTools.java URLS"

# 3) AbTools.EXPECT_SHA256 == android/assets/abt.zip
if ($abt -match 'EXPECT_SHA256\s*=\s*"([0-9a-fA-F]{64})"') {
    $want = $Matches[1].ToLowerInvariant()
    $zip = Join-Path $Root 'android/assets/abt.zip'
    if (Test-Path $zip) {
        $got = (Get-FileHash -Algorithm SHA256 -Path $zip).Hash.ToLowerInvariant()
        Check 'abt.zip sha256 == AbTools.EXPECT_SHA256' ($got -eq $want) "file=$got want=$want"
    } else {
        Check 'android/assets/abt.zip present' $false 'missing'
    }
} else {
    Check 'AbTools.EXPECT_SHA256 constant' $false 'not found'
}

# 4) bundled-asset manifest (android/assets/SHA256SUMS) — tracked files must match; gitignored tools.zip is optional here
$amPath = Join-Path $Root 'android/assets/SHA256SUMS'
if (Test-Path $amPath) {
    $amBad = 0; $amChecked = 0
    foreach ($ln in (Get-Content $amPath -Encoding UTF8)) {
        $t = "$ln".Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        $parts = $t -split '\s+', 2
        if ($parts.Count -ne 2) { Check "assets/SHA256SUMS line" $false $t; $amBad++; continue }
        $want = $parts[0].ToLowerInvariant(); $rel = $parts[1].Trim()
        $fp = Join-Path $Root ("android/assets/" + $rel)
        if (-not (Test-Path $fp)) {
            if ($rel -eq 'tools.zip') { continue }
            Check "asset $rel present" $false 'missing'; $amBad++; continue
        }
        $got = (Get-FileHash -Algorithm SHA256 -Path $fp).Hash.ToLowerInvariant()
        if ($got -ne $want) { Check "asset $rel sha256" $false "file=$got manifest=$want"; $amBad++ }
        else { $amChecked++ }
    }
    Check "bundled asset manifest ($amChecked files match)" ($amBad -eq 0) "$amBad mismatched"
} else {
    Check 'android/assets/SHA256SUMS present' $false 'missing'
}
# versionCode in update.json must match AndroidManifest (when present)
if ($upd.PSObject.Properties.Name -contains 'versionCode') {
    $mVe = if ($man -match 'android:versionCode="(\d+)"') { [int]$Matches[1] } else { -1 }
    Check 'update.json.versionCode == manifest versionCode' ([int]$upd.versionCode -eq $mVe) "update.json=$($upd.versionCode) manifest=$mVe"
}

if ($script:fail -gt 0) {
    Write-Host ""
    Write-Host "  $($script:fail) consistency check(s) FAILED" -ForegroundColor Red
    exit 1
}
Write-Host ""
Write-Host "  all consistency checks passed"
exit 0

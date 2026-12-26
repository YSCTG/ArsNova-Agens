# ============================================================
#  DSH Android -- manual APK build
#  No Gradle, no AndroidX: aapt2 -> javac -> d8 -> zipalign -> apksigner
#  Reuses JDK 17 + Android SDK from dsh-mobile/toolchain
#  Keep this file ASCII-only: Windows PowerShell 5.1 reads BOM-less
#  files as ANSI and mangles non-ASCII, which breaks parsing.
# ============================================================

param(
    # Release builds must reuse the existing signing key. If dshs.keystore is missing we fail
    # instead of silently generating a new identity (old installs could not upgrade over it).
    # Pass -AllowNewKey only for a throwaway dev build.
    [switch]$AllowNewKey,
    # Optional toolchain dir (contains jdk-* and android-sdk). Default search: -Toolchain,
    # $env:DSHS_TOOLCHAIN, <root>\toolchain, sibling dsh-mobile\toolchain, then $env:JAVA_HOME + $env:ANDROID_HOME.
    [string]$Toolchain = '',
    # Development only: allow building with missing bundled assets (liblo / lodex / tools.zip).
    [switch]$AllowMissing
)

$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) {
    throw "build-apk.ps1 needs PowerShell 7+ (UTF-8 source). Run: pwsh -NoProfile -File build-apk.ps1"
}
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Proj = Join-Path $Root "android"
$Out  = Join-Path $Root "build\apk"

$TcCandidates = @()
if ($Toolchain -ne '') { $TcCandidates += $Toolchain }
if ($env:DSHS_TOOLCHAIN) { $TcCandidates += $env:DSHS_TOOLCHAIN }
$TcCandidates += @(
    (Join-Path $Root "toolchain"),
    (Join-Path (Split-Path -Parent $Root) "dsh-mobile\toolchain")
)
$Tc = $null
foreach ($c in $TcCandidates) { if (Test-Path (Join-Path $c "android-sdk")) { $Tc = $c; break } }
if (-not $Tc -and $env:JAVA_HOME -and $env:ANDROID_HOME -and (Test-Path $env:JAVA_HOME) -and (Test-Path $env:ANDROID_HOME)) {
    # External JDK + SDK via env vars: build a temp toolchain view with two junctions
    $Tc = Join-Path ([System.IO.Path]::GetTempPath()) ("arsnova-tc-" + $PID)
    New-Item -ItemType Directory -Force -Path $Tc | Out-Null
    $extJdk = Join-Path $Tc "jdk-ext"
    if (-not (Test-Path $extJdk)) { New-Item -ItemType Junction -Path $extJdk -Target $env:JAVA_HOME | Out-Null }
    $extSdk = Join-Path $Tc "android-sdk"
    if (-not (Test-Path $extSdk)) { New-Item -ItemType Junction -Path $extSdk -Target $env:ANDROID_HOME | Out-Null }
}
if (-not $Tc) { throw "Android toolchain not found. Pass -Toolchain <dir>, set DSHS_TOOLCHAIN, or set JAVA_HOME + ANDROID_HOME (need JDK 17 + android-sdk)." }

$Sdk = Join-Path $Tc "android-sdk"
$Jdk = Get-ChildItem $Tc -Directory | Where-Object { $_.Name -like 'jdk-*' } | Select-Object -First 1
if (-not $Jdk) { throw "JDK not found" }
$env:JAVA_HOME = $Jdk.FullName
$env:ANDROID_HOME = $Sdk

$BuildTools = Join-Path $Sdk "build-tools\34.0.0"
if (-not (Test-Path $BuildTools)) {
    $alt = Get-ChildItem (Join-Path $Sdk "build-tools") -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $alt) { throw "build-tools not found" }
    $BuildTools = $alt.FullName
}
$Aapt2     = Join-Path $BuildTools "aapt2.exe"
$D8        = Join-Path $BuildTools "d8.bat"
$Zipalign  = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"

$AndroidJar = Join-Path $Sdk "platforms\android-35\android.jar"
if (-not (Test-Path $AndroidJar)) {
    $p = Get-ChildItem (Join-Path $Sdk "platforms") -Directory | Select-Object -First 1
    if (-not $p) { throw "android.jar not found" }
    $AndroidJar = Join-Path $p.FullName "android.jar"
}

$MinSdk = 26
# targetSdk 28：targetSdk>=29 的 W^X 禁止从应用 dataDir execve，
# 内置的 git/curl/jq/node 就跑不起来。Termux 也是这么干的。
$TgtSdk = 28

$Gen = Join-Path $Out "gen"
$Cls = Join-Path $Out "classes"
$Dex = Join-Path $Out "dex"
Remove-Item $Out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $Out, $Gen, $Cls, $Dex | Out-Null

$Javac   = Join-Path $Jdk.FullName "bin\javac.exe"
# 第三方 jar：Shizuku API（执行 shell 的桥）
$LibsAll = @() | ForEach-Object { Join-Path $Root $_ } | Where-Object { Test-Path $_ }
$LibsCp   = ($LibsAll -join ";")
$LibsJars = @($LibsAll)
$Keytool = Join-Path $Jdk.FullName "bin\keytool.exe"

# ---- 1. signing key ----
$Keystore = Join-Path $Root "dshs.keystore"
$KsPass = $env:DSHS_KS_PASS
if (-not $KsPass) { $KsPass = 'dshandroid' }
if (-not (Test-Path $Keystore)) {
    if (-not $AllowNewKey) {
        throw "dshs.keystore not found. Refusing to auto-generate a new signing key (installs signed with the old key could not upgrade). Restore the keystore, or pass -AllowNewKey for a throwaway dev build."
    }
    Write-Host "[1/7] generate signing key (-AllowNewKey)"
    & $Keytool -genkeypair -keystore $Keystore -alias dshandroid -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass $KsPass -keypass $KsPass `
        -dname "CN=DSH Android, OU=Mobile, O=DSH, L=Local, ST=Local, C=CN" 2>&1 | Out-Null
} else {
    Write-Host "[1/7] reuse signing key"
}

# ---- 1b. abt.zip hash guard (H-5) ----
# AbTools.EXPECT_SHA256 must match android/assets/abt.zip; both the in-APK assets
# path and the release fallback download are verified against this constant at runtime.
$AbZip = Join-Path $Proj "assets\abt.zip"
$AbToolsSrc = Join-Path $Proj "src\com\arsnova\agens\AbTools.java"
if ((Test-Path $AbZip) -and (Test-Path $AbToolsSrc)) {
    $abSrc = Get-Content $AbToolsSrc -Raw -Encoding UTF8
    if ($abSrc -match 'EXPECT_SHA256\s*=\s*"([0-9a-fA-F]{64})"') {
        $wantSha = $Matches[1].ToLowerInvariant()
        $gotSha = (Get-FileHash -Algorithm SHA256 -Path $AbZip).Hash.ToLowerInvariant()
        if ($gotSha -ne $wantSha) {
            throw "abt.zip SHA-256 mismatch: file=$gotSha  AbTools.EXPECT_SHA256=$wantSha (update the constant when replacing android/assets/abt.zip)"
        }
        Write-Host "  [ok] abt.zip sha256 matches AbTools.EXPECT_SHA256"
    } else {
        throw "AbTools.java has no EXPECT_SHA256 constant"
    }
}

# ---- 1b2. bundled-asset manifest (Low, 2026-12-27) ----
# android/assets/SHA256SUMS lists every prebuilt binary/blob we ship (esbuild, npm_site,
# py_*, cordis, tools.zip, ...). Mismatch = stop; gitignored tools.zip is covered by 1c below.
$AssetManifest = Join-Path $Proj "assets\SHA256SUMS"
if (-not (Test-Path $AssetManifest)) { throw "missing android/assets/SHA256SUMS (bundled asset hash manifest)" }
$assetChecked = 0
foreach ($ln in (Get-Content $AssetManifest -Encoding UTF8)) {
    $t = "$ln".Trim()
    if ($t -eq '' -or $t.StartsWith('#')) { continue }
    $parts = $t -split '\s+', 2
    if ($parts.Count -ne 2) { throw "bad line in assets/SHA256SUMS: $t" }
    $want = $parts[0].ToLowerInvariant()
    $rel = $parts[1].Trim()
    $fp = Join-Path (Join-Path $Proj "assets") ($rel -replace '/', '\')
    if (-not (Test-Path $fp)) {
        if ($rel -eq 'tools.zip') { continue }   # gitignored; 1c 已经报缺件
        throw "bundled asset missing: assets/$rel (listed in assets/SHA256SUMS)"
    }
    $got = (Get-FileHash -Algorithm SHA256 -Path $fp).Hash.ToLowerInvariant()
    if ($got -ne $want) {
        throw "bundled asset SHA-256 mismatch: assets/$rel  file=$got  manifest=$want (update assets/SHA256SUMS when replacing it deliberately)"
    }
    $assetChecked++
}
Write-Host "  [ok] bundled asset manifest: $assetChecked files match assets/SHA256SUMS"

# ---- 1c. bundled-asset guard (supply chain) ----
# tools.zip / LibreOffice engine / lodex are gitignored (fetched by tools/fetch-*).
# A clean clone that forgot to fetch them used to build a silently reduced APK and report [OK].
$missingAssets = @()
if (-not (Test-Path (Join-Path $Proj "assets\tools.zip"))) { $missingAssets += "assets/tools.zip (node/python toolchain)" }
if (-not (Test-Path (Join-Path $Proj "native\arm64-v8a\liblo-native-code.so"))) { $missingAssets += "liblo-native-code.so (tools/fetch-lok.ps1)" }
if (-not (Test-Path (Join-Path $Proj "lodex\classes2.dex"))) { $missingAssets += "lodex/classes2.dex (tools/fetch-lok.ps1)" }
if ($missingAssets.Count -gt 0) {
    Write-Host ''
    Write-Host '  [WARN] bundled assets missing:' -ForegroundColor Yellow
    foreach ($m in $missingAssets) { Write-Host ('      - ' + $m) -ForegroundColor Yellow }
    if (-not $AllowMissing) {
        throw "Missing bundled assets. Fetch them first (tools/fetch-lok.ps1 etc.), or pass -AllowMissing for a dev-only reduced APK."
    }
    Write-Host '  [WARN] -AllowMissing: building a reduced APK (do NOT release this).' -ForegroundColor Yellow
}

# —— 守卫：dex 包要调宿主的 *Pub 方法，包私有会 IllegalAccessError ——
$bad = @()
foreach ($f in Get-ChildItem android\src\com\arsnova\agens\*.java) {
    $ln = 0
    foreach ($line in Get-Content $f.FullName) {
        $ln++
        if ($line -notmatch '\w+Pub\s*\(') { continue }
        if ($line -match '^\s*(public|private|protected)\b') { continue }   # 已声明可见性
        if ($line -match '\.\s*\w+Pub\s*\(') { continue }                # 是调用 obj.fooPub(...)
        if ($line -match '^\s*(if|for|while|switch|return|else)\b') { continue }
        $bad += ($f.Name + ':' + $ln + '  ' + $line.Trim())
    }
}
if ($bad.Count -gt 0) {
    Write-Host ''
    Write-Host '  [X] 这些 *Pub 方法没有声明 public，dex 包调用会 IllegalAccessError：' -ForegroundColor Red
    foreach ($b in $bad) { Write-Host ('      ' + $b) -ForegroundColor Red }
    throw 'Pub method visibility'
}

# —— 守卫二：这些宿主类的方法/构造器会被 dex 包直接调用，包私有会 IllegalAccessError ——
#   4 空格 = 类的成员；8 空格 = 嵌套类的成员（Skin.TicksView 就是这么崩的）。
#   8 空格只认"构造器 / 方法声明"的形状，避免把匿名类和语句行误报。
$dexFacing = @('LlmCfg.java','Kernel.java','DossierDialog.java','SettingsActivity.java',
               'Plugin.java','Skill.java','Prefs.java','Skin.java','Market.java','Mcp.java',
               'UiPlugins.java','PluginHooks.java','EnvSetup.java','Audit.java','Tools.java',
               'Todo.java','Ext.java','VScreen.java')
$bad2 = @()
$warn2 = @()
foreach ($f in $dexFacing) {
    $path = Join-Path "android\src\com\arsnova\agens" $f
    if (-not (Test-Path $path)) { continue }
    $ln = 0
    foreach ($line in Get-Content $path) {
        $ln++
        $isMember = ($line -match '^\s{4}\S')
        $isNestedMember = ($line -match '^\s{8}\S')
        if (-not $isMember -and -not $isNestedMember) { continue }
        $indent = if ($isMember) { 4 } else { 8 }
        $pad = '^\s{' + $indent + '}'
        if ($line -match ($pad + '(public|private|protected|\.\.\.|//|\*|/\*|@|\}|case |default)')) { continue }
        if ($line -match ($pad + '(if|for|while|switch|return|else|try|catch|finally|new|throw|synchronized)\b')) { continue }
        # 单行方法（整行写完，如 'void f() { ... }'）也要查：旧规则要求行尾是 '{'，会把它们整行跳过
        $hasBlock = ($line -match '\{\s*$') -or ($line -match '\)\s*\{')
        if (-not $hasBlock) { continue }
        if ($line -match '=\s*new\s|->\s*\{\s*$') { continue }   # 匿名类 / lambda 赋值不是方法声明
        if ($isNestedMember) {
            # 嵌套类里只报：以大写字母开头的构造器，或带类型的方法声明（必须区分大小写，否则 synchronized ( 会被当成构造器）
            $looksLikeCtor = $line -cmatch '^\s{8}[A-Z]\w*\s*\('
            $looksLikeMethod = $line -cmatch '^\s{8}(void|boolean|int|long|String|View|JSONObject|File|Object)\s+\w+\s*\('
            if (-not $looksLikeCtor -and -not $looksLikeMethod) { continue }
        } else {
            if ($line -notmatch '\(') { continue }
        }
        $bad2 += ($f + ':' + $ln + '  ' + $line.Trim())
    }
}

if ($bad2.Count -gt 0) {
    Write-Host ''
    Write-Host '  [X] 这些方法/构造器是包私有，dex 包调用会 IllegalAccessError：' -ForegroundColor Red
    foreach ($b in $bad2) { Write-Host ('      ' + $b) -ForegroundColor Red }
    throw 'dex-facing visibility'
}

# ---- 2. resources ----
Write-Host "[2/7] aapt2 compile"
$compiled = Join-Path $Out "compiled.zip"
& $Aapt2 compile --dir (Join-Path $Proj "res") -o $compiled
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[3/7] aapt2 link"
$unaligned = Join-Path $Out "app-unaligned.apk"
$assetsDir = Join-Path $Proj "assets"
$assetsArg = @()
# 注意：aapt2 在 Windows 上会把 -A 目录里的路径用反斜杠写进 zip，
# 结果 AssetManager 按 "scaffold/index.html" 永远找不到（列表里是 scaffold\index.html）。
# 传正斜杠路径可以让它写出正确分隔符。
if (Test-Path $assetsDir) {
    $assetsArg = @("-A", ($assetsDir -replace '\\', '/'))
}
& $Aapt2 link -o $unaligned -I $AndroidJar `
    --manifest (Join-Path $Proj "AndroidManifest.xml") `
    --java $Gen `
    --min-sdk-version $MinSdk --target-sdk-version $TgtSdk `
    @assetsArg `
    $compiled
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# ---- 3. java ----
Write-Host "[4/7] javac"
$sources = @()
$sources += (Get-ChildItem $Gen -Recurse -Filter *.java -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
$sources += (Get-ChildItem (Join-Path $Proj "src") -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$srcList = Join-Path $Out "sources.txt"
$sources | Set-Content -Path $srcList -Encoding UTF8
& $Javac -source 8 -target 8 -nowarn -bootclasspath $AndroidJar -classpath "$AndroidJar;$LibsCp" `
    -d $Cls -encoding UTF-8 "@$srcList" 2>&1 | ForEach-Object { Write-Host "   $_" }
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# ---- 4. dex ----
Write-Host "[5/7] d8"
# Too many .class files blow Windows' command-line limit, so pack them into one jar first.
$clsJar = Join-Path $Out "classes.jar"
$Jar = Join-Path $Jdk.FullName "bin\jar.exe"
& $Jar cf $clsJar -C $Cls .
& $D8 --lib $AndroidJar --min-api $MinSdk --output $Dex $clsJar @LibsJars 2>&1 |
    Where-Object { $_ -notmatch '^   Warning' } | ForEach-Object { Write-Host "   $_" }
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# ---- 4b. 可选包 dex（不属于主 dex） ----
# 每个包单独一个 dex：assets/pkgdex/<名字>.dex。
# 关掉这个包时它不会被加载；装在独立进程里跑，关掉后进程可被回收。
$pkgDex = Join-Path $Out "pkgdex"
New-Item -ItemType Directory -Force -Path $pkgDex | Out-Null
# 要拆成独立 dex 的包（加一项就多一个可选包）
$optPkgs = @(
    @{ Name = "PkgGoal";     Dex = "goal" },
    @{ Name = "PkgSchedule"; Dex = "schedule" },
    @{ Name = "PkgCore";     Dex = "core" },
    @{ Name = "PkgFs";       Dex = "fs" },
    @{ Name = "PkgShell";    Dex = "shell" },
    @{ Name = "PkgWeb";      Dex = "web" },
    @{ Name = "PkgMedia";    Dex = "media" },
    @{ Name = "PkgOffice";   Dex = "office"; Extra = @("OfficeImpl","DocxRich","PptxRich","XlsxRich") },
    @{ Name = "PkgApp";      Dex = "app" },
    @{ Name = "PkgUi";       Dex = "ui" },
    @{ Name = "PkgAgent";    Dex = "agent" },
    @{ Name = "PkgTeam";     Dex = "team" },
    @{ Name = "PkgDev";      Dex = "dev"; Extra = @("SelfCheck","Tests") },
    @{ Name = "PkgAuthor";   Dex = "author" },
    @{ Name = "PkgLab";      Dex = "lab" },
    @{ Name = "PkgMcp";      Dex = "mcp" },
    @{ Name = "PkgStore";    Dex = "store" },
    @{ Name = "PkgSkills";   Dex = "skills" },
    @{ Name = "PkgLoop";     Dex = "loop" },
    @{ Name = "PkgImport";   Dex = "import" },
    # PkgRelay（relay.dex，电脑协同）已移出默认发行版 → extras/pc-bridge/
    @{ Name = "PkgVScreen";  Dex = "vdisplay" },
    @{ Name = "PkgGuard";   Dex = "guard" },
    @{ Name = "PkgMode";     Dex = "modesel" },
    @{ Name = "PkgPlugins";  Dex = "plugins" },
    @{ Name = "PkgAbout";    Dex = "about" },
    @{ Name = "PkgEnv";      Dex = "env" },
    @{ Name = "PkgAppearance"; Dex = "appearance" },
    @{ Name = "PkgChat";     Dex = "chat" },
    @{ Name = "PkgLlm";      Dex = "llm" }
)
foreach ($pk in $optPkgs) {
    $optSrc = Join-Path $Out ("optpkg_" + $pk.Dex)
    $optPkgDir = Join-Path $optSrc "com\arsnova\agens"
    New-Item -ItemType Directory -Force -Path $optPkgDir | Out-Null
    $tmpOut = Join-Path $Out ("optout_" + $pk.Dex)
    New-Item -ItemType Directory -Force -Path $tmpOut | Out-Null

    $moved = @()
    # 只搬这个包自己的类：PkgApp.class / PkgApp$Inner.class，
    # 不能写成 PkgApp* —— 那会把 PkgAppearance 也搬走（踩过）。
    $pat = "^" + $pk.Name + "(\$|\.class$)"
    if ($pk.Extra) {
        $pat = "^(" + $pk.Name + "|" + ($pk.Extra -join "|") + ")(\$|\.class$)"
    }
    foreach ($f in (Get-ChildItem $Cls -Recurse -Filter "*.class" | Where-Object { $_.Name -match $pat })) {
        $dest = Join-Path $optPkgDir $f.Name
        Move-Item $f.FullName $dest -Force
        $moved += $dest
    }
    if ($moved.Count -eq 0) { continue }

    # 主 dex 必须在剔除之后重打
    & $Jar cf $clsJar -C $Cls .
    & $D8 --lib $AndroidJar --min-api $MinSdk --output $Dex $clsJar @LibsJars 2>&1 |
        Where-Object { $_ -notmatch '^   Warning' } | ForEach-Object { Write-Host "   $_" }
    if ($LASTEXITCODE -ne 0) { throw "d8 (main, minus optional) failed" }

    $optJar = Join-Path $Out ("optpkg_" + $pk.Dex + ".jar")
    & $Jar cf $optJar -C $optSrc .
    & $D8 --lib $AndroidJar --min-api $MinSdk --classpath $clsJar --output $tmpOut $optJar 2>&1 |
        Where-Object { $_ -notmatch '^   Warning' } | ForEach-Object { Write-Host "   $_" }
    if ($LASTEXITCODE -ne 0) { throw ("d8 optional " + $pk.Dex + " failed") }
    Move-Item (Join-Path $tmpOut "classes.dex") (Join-Path $pkgDex ($pk.Dex + ".dex")) -Force
    Write-Host ("   + assets/pkgdex/" + $pk.Dex + ".dex")
}

# ---- 4c. vshelper dex（后台虚拟屏的特权 helper；app_process 里跑，零宿主依赖） ----
# 源码在 android/src-vshelper（不在宿主 javac 的源集里，单独编）。
$vsHelperDex = $null
$vsHelperSrc = Join-Path $Proj "src-vshelper"
if (Test-Path $vsHelperSrc) {
    $vsCls = Join-Path $Out "vshelper-classes"
    $vsDexDir = Join-Path $Out "vshelper-dex"
    New-Item -ItemType Directory -Force -Path $vsCls, $vsDexDir | Out-Null
    $vsFiles = @(Get-ChildItem $vsHelperSrc -Recurse -Filter *.java | ForEach-Object { $_.FullName })
    if ($vsFiles.Count -gt 0) {
        & $Javac -source 8 -target 8 -nowarn -bootclasspath $AndroidJar -classpath $AndroidJar `
            -d $vsCls -encoding UTF-8 $vsFiles 2>&1 | ForEach-Object { Write-Host "   $_" }
        if ($LASTEXITCODE -ne 0) { throw "vshelper javac failed" }
        $vsJar = Join-Path $Out "vshelper.jar"
        & $Jar cf $vsJar -C $vsCls .
        & $D8 --lib $AndroidJar --min-api $MinSdk --output $vsDexDir $vsJar 2>&1 |
            Where-Object { $_ -notmatch '^   Warning' } | ForEach-Object { Write-Host "   $_" }
        if ($LASTEXITCODE -ne 0) { throw "vshelper d8 failed" }
        $vsHelperDex = Join-Path $vsDexDir "classes.dex"
        Write-Host ("   + assets/vscreen/helper.dex (" + [math]::Round((Get-Item $vsHelperDex).Length/1KB,1) + " KB)")
    }
}


# ---- 5. package ----
Write-Host "[6/7] package"
Add-Type -AssemblyName System.IO.Compression.FileSystem
# aapt2 在 Windows 上会把 assets 子目录写成 "assets\\dir\\file"（反斜杠），
# 运行时 AssetManager 找不到。这里把条目名统一改成正斜杠。
$zipFix = [System.IO.Compression.ZipFile]::Open($unaligned, [System.IO.Compression.ZipArchiveMode]::Update)
$bad = @()
foreach ($e in $zipFix.Entries) {
    if ($e.FullName.Contains('\')) { $bad += $e.FullName }
}
foreach ($name in $bad) {
    $e = $zipFix.GetEntry($name)
    if ($e -eq $null) { continue }
    $newName = $name.Replace('\', '/')
    $stream = $e.Open()
    $ms = New-Object System.IO.MemoryStream
    $stream.CopyTo($ms)
    $stream.Dispose()
    $e.Delete()
    $ne = $zipFix.CreateEntry($newName)
    $ns = $ne.Open()
    $ms.Position = 0
    $ms.CopyTo($ns)
    $ns.Dispose()
    $ms.Dispose()
}
$zipFix.Dispose()
if ($bad.Count -gt 0) { Write-Host "   fixed $($bad.Count) asset paths" }

$zip = [System.IO.Compression.ZipFile]::Open($unaligned, [System.IO.Compression.ZipArchiveMode]::Update)
foreach ($dex in (Get-ChildItem $Dex -Filter "classes*.dex")) {
    $e = $zip.GetEntry($dex.Name); if ($e) { $e.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dex.FullName, $dex.Name) | Out-Null
}
# LibreOffice 引擎自带的 dex（org.libreoffice.* 那层胶水）：作为 classes2/3.dex 打进包，
# 我们的代码用反射调用，不参与编译。
$loDex = Join-Path $Proj "lodex"
if (Test-Path $loDex) {
    foreach ($d in (Get-ChildItem $loDex -Filter "classes*.dex")) {
        $e = $zip.GetEntry($d.Name); if ($e) { $e.Delete() }
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $d.FullName, $d.Name) | Out-Null
        Write-Host "   + $($d.Name) ($([math]::Round($d.Length/1MB,1)) MB)"
    }
}

# 原生库：Python 解释器与依赖。放在 lib/ 下，安装时会被解到 nativeLibraryDir，
# 那里是唯一允许 execve 的应用私有目录（dataDir 在 targetSdk>=29 上被 W^X 拦住）。
$nativeDir = Join-Path $Proj "native\arm64-v8a"
if (Test-Path $nativeDir) {
    foreach ($nf in (Get-ChildItem $nativeDir -File)) {
        $entryName = "lib/arm64-v8a/" + $nf.Name
        $e = $zip.GetEntry($entryName); if ($e) { $e.Delete() }
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
            $zip, $nf.FullName, $entryName,
            [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
        Write-Host "   + $entryName"
    }
}
# 可选包 dex 作为 assets 塞进包（不走 aapt2，避免构建顺序依赖）
foreach ($p in (Get-ChildItem $pkgDex -Filter "*.dex" -ErrorAction SilentlyContinue)) {
    $entry = "assets/pkgdex/" + $p.Name
    $e = $zip.GetEntry($entry); if ($e) { $e.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, $p.FullName, $entry,
        [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    Write-Host "   + $entry"
}
# 虚拟屏 helper（app_process 里跑的 dex）
if ($vsHelperDex -and (Test-Path $vsHelperDex)) {
    $entry = "assets/vscreen/helper.dex"
    $e = $zip.GetEntry($entry); if ($e) { $e.Delete() }
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, $vsHelperDex, $entry,
        [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    Write-Host "   + $entry"
}
$zip.Dispose()

$aligned = Join-Path $Out "app-aligned.apk"
& $Zipalign -f 4 $unaligned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# ---- 6. sign ----
Write-Host "[7/7] apksigner"
$final = Join-Path $Root "ArsNovaAgens.apk"
Remove-Item $final -ErrorAction SilentlyContinue
& $ApkSigner sign --ks $Keystore --ks-pass ("pass:" + $KsPass) --key-pass ("pass:" + $KsPass) `
    --ks-key-alias dshandroid --min-sdk-version $MinSdk `
    --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
& $ApkSigner verify $final 2>&1 | ForEach-Object { Write-Host "   $_" }
if ($LASTEXITCODE -ne 0) {
    Remove-Item $final -ErrorAction SilentlyContinue
    throw "apksigner verify failed (exit $LASTEXITCODE) - refusing to keep an unverified APK"
}
# Signer identity check: dev builds (-AllowNewKey) may use another key, release builds must not.
$ExpectedCert = "775f56eefea617bdf143cf96867fae8e26fb54266f2df66d5a15fc0bd12258e7"
$certOut = (& $ApkSigner verify --print-certs $final 2>&1 | Out-String)
if ($certOut -match "certificate SHA-256 digest:\s*([0-9a-fA-F]{64})") {
    $certSha = $Matches[1].ToLower()
    Write-Host "   signer cert SHA-256: $certSha"
    if (-not $AllowNewKey -and $certSha -ne $ExpectedCert) {
        Remove-Item $final -ErrorAction SilentlyContinue
        throw "APK is NOT signed with the release key (cert $certSha != $ExpectedCert)"
    }
} else {
    Remove-Item $final -ErrorAction SilentlyContinue
    throw "could not read signer cert digest from apksigner --print-certs"
}

$f = Get-Item $final

# —— 产物指纹：只打印 + 存到 build/，**不改**仓库里的发布元数据 ——
# 2026-12-08 踩过的坑：发布 v101.96 之后本地又构建了一次（101.99），旧逻辑把
# update.json 的 sha256 换成了这个没发布的包，而 apk 地址还指着已发布的 v101.96。
# 于是每个用户点"检查更新"都会：下 199 MB → 哈希不符 → 删包拒装。
# 现在的分工：构建只报哈希；要改 update.json / SHA256SUMS，走 tools/release.ps1
# （上传后拿 GitHub 线上摘要回写，回写前先比对本地文件）。
$hash = (Get-FileHash -Path $final -Algorithm SHA256).Hash.ToLower()
Set-Content -Path (Join-Path $Out "SHA256SUMS") -Value ($hash + "  ArsNovaAgens.apk") -Encoding ascii

$uj = Join-Path $Root "update.json"
if (Test-Path $uj) {
    try {
        $doc = Get-Content $uj -Raw | ConvertFrom-Json
        if ($doc.sha256 -and ($doc.sha256.ToLower() -ne $hash)) {
            Write-Host "  [i] update.json 记的是已发布的 $($doc.sha256.Substring(0,12))…（版本 $($doc.version)），" -ForegroundColor DarkYellow
            Write-Host "      与本次构建不同。要发这个包，用 tools/release.ps1 -Tag v<版本>。" -ForegroundColor DarkYellow
        }
    } catch {
        Write-Host "  update.json 读不出来（不影响构建）：$_" -ForegroundColor Yellow
    }
}

Write-Host ""
Write-Host "  [OK] $final" -ForegroundColor Green
Write-Host "       $([math]::Round($f.Length/1024,1)) KB" -ForegroundColor Green
Write-Host "       sha256 $hash" -ForegroundColor Green

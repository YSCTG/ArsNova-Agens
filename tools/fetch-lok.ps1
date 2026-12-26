# 拉取 LibreOffice 引擎（LOK），并拆出可打包的部件。
#
# 来源：F-Droid 官方仓库里的 LibreOffice Viewer（MPL 2.0）
#   https://f-droid.org/repo/org.documentfoundation.libreoffice_<verCode>.apk
# 只取三样东西：
#   liblo-native-code.so + 它依赖的 nss/sqlite 等 .so（引擎本体）
#   classes2.dex（org.libreoffice.kit.* 的 JNI 胶水，运行时按名反射调用）
#   assets/{unpack,share,program}（字体、滤镜、注册表）
#
# 用法：pwsh tools/fetch-lok.ps1 [-Proxy http://127.0.0.1:7890]
param([string]$Proxy = "")
$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$root = Split-Path -Parent $PSScriptRoot
$apkUrl = "https://f-droid.org/repo/org.documentfoundation.libreoffice_135.apk"
# 2026-12-26 (H-5)：固定版本 + SHA-256 / 大小校验（取自 F-Droid 官方索引 index-v1.json）。
# 这个 APK 里的 .so 与 classes2.dex 会直接打进我们的 APK，下载/缓存被换过就必须停下。
$apkSha256 = "E921BFB14170824572EB1E33643538803681226427948C245084F5E6356C3775"
$apkSize   = 87531289
$work = Join-Path $root "build\lok-src"
New-Item -ItemType Directory -Force -Path $work | Out-Null
$apk = Join-Path $work "viewer.apk"

if (-not (Test-Path $apk)) {
    Write-Host "下载 $apkUrl"
    if ($Proxy -ne "") {
        Invoke-WebRequest -Uri $apkUrl -Proxy $Proxy -OutFile $apk -TimeoutSec 1800 -UseBasicParsing
    } else {
        Invoke-WebRequest -Uri $apkUrl -OutFile $apk -TimeoutSec 1800 -UseBasicParsing
    }
}
$gotSize = (Get-Item $apk).Length
$gotHash = (Get-FileHash -Algorithm SHA256 -Path $apk).Hash
if ($gotSize -ne $apkSize -or $gotHash -ne $apkSha256) {
    Remove-Item -Force $apk -ErrorAction SilentlyContinue
    throw "LOK APK 校验失败：size=$gotSize (want $apkSize) sha256=$gotHash (want $apkSha256)；已删除缓存，重跑会重新下载"
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($apk)

$nat = Join-Path $root "android\native\arm64-v8a"
$dex = Join-Path $root "android\lodex"
$assets = Join-Path $root "android\assets"
New-Item -ItemType Directory -Force -Path $nat, $dex, $assets | Out-Null

foreach ($e in $zip.Entries) {
    $n = $e.FullName
    if ($n -like "lib/arm64-v8a/*.so") {
        $dst = Join-Path $nat (Split-Path $n -Leaf)
        if (-not (Test-Path $dst)) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dst)
            Write-Host "  + $(Split-Path $n -Leaf)"
        }
    } elseif ($n -eq "classes2.dex") {
        $dst = Join-Path $dex "classes2.dex"
        if (-not (Test-Path $dst)) {
            [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dst)
            Write-Host "  + classes2.dex"
        }
    } elseif ($n -like "assets/unpack/*" -or $n -like "assets/share/*" -or $n -like "assets/program/*") {
        $rel = $n.Substring("assets/".Length).Replace("/", "\")
        $dst = Join-Path $assets $rel
        $dir = Split-Path $dst -Parent
        if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
        if (-not (Test-Path $dst)) { [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dst) }
    }
}
$zip.Dispose()
Write-Host "完成。现在 ./build-apk.ps1 会把引擎一起打进 APK。"

<#
  tools/release.ps1 —— 发版，以及"发布产物与 update.json 是否一致"的核对

  为什么要有这个脚本
  update.json 是更新器唯一相信的东西（Updater.MANIFESTS 从 master 取），它必须描述
  **线上那一个 APK**。2026-12-08 出过一次事故：发完 v101.96 之后本地又构建了一次
  （101.99），build-apk.ps1 把 update.json 的 sha256 换成了这个没发布的包，而 apk
  地址还指着 v101.96 —— 于是每个用户点"检查更新"都：下 199 MB → 哈希不符 → 删包拒装。

  这个脚本把顺序钉死：**先上传，再拿线上摘要回写**，中间不一致就停手。

  用法
    .\tools\release.ps1 -Verify                    # 核对 update.json / SHA256SUMS 与线上产物
    .\tools\release.ps1 -Verify -Download          # 再把 APK 下回来真算一遍（慢，最硬的证据）
    .\tools\release.ps1 -Tag v101.99 -Notes notes.md -Title "ArsNova Agens 101.99"
                                                   # 发版 → 核摘要 → 回写清单（不 commit、不 push）

  退出码：0 = 一致 / 成功；1 = 不一致或失败。
#>

[CmdletBinding(DefaultParameterSetName = 'Verify')]
param(
    [Parameter(ParameterSetName = 'Verify')]
    [switch]$Verify,

    # 核对时把 APK 从 release 下回来重算哈希（约 190 MB，1–3 分钟）
    [Parameter(ParameterSetName = 'Verify')]
    [switch]$Download,

    # 发版：release tag，例如 v101.99
    [Parameter(ParameterSetName = 'Create', Mandatory = $true)]
    [string]$Tag,

    # 发版说明（markdown 文件路径），可省
    [Parameter(ParameterSetName = 'Create')]
    [string]$Notes,

    # release 标题，可省（默认 ArsNova Agens <versionName>）
    [Parameter(ParameterSetName = 'Create')]
    [string]$Title,

    # 要上传的 APK，默认仓库根的 ArsNovaAgens.apk
    [Parameter(ParameterSetName = 'Create')]
    [string]$Apk = ''
)

$ErrorActionPreference = 'Stop'
# gh api 的输出是 UTF-8 JSON，带中文的 release 说明在 GBK 控制台下 ConvertFrom-Json 会解析失败
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$Root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
if (-not (Test-Path (Join-Path $Root 'update.json'))) {
    throw "找不到 $Root\update.json —— 这个脚本要在 ArsNova Agens 仓库里跑"
}

function Ok($m)   { Write-Host "  OK   $m" -ForegroundColor Green }
function Bad($m)  { Write-Host "  FAIL $m" -ForegroundColor Red }
function Info($m) { Write-Host "  ·    $m" -ForegroundColor DarkGray }
function Die($m)  { Write-Host "  FAIL $m" -ForegroundColor Red; exit 1 }

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) { Die '没有 gh CLI（gh auth login 后会带着 repo 权限）' }

Push-Location $Root
$Slug = (& gh repo view --json nameWithOwner -q .nameWithOwner 2>$null)
if (-not $Slug) { Pop-Location; Die '取不到仓库名（gh 未登录？）' }

$UpdateJson = Join-Path $Root 'update.json'
$Sums       = Join-Path $Root 'SHA256SUMS'
$Manifest   = Join-Path $Root 'android\AndroidManifest.xml'

function Get-Asset($tag, $name) {
    # 用 --jq 只取三列 ASCII 安全的 TSV（name / size / digest），不把带中文的整份 JSON 交给 ConvertFrom-Json
    try {
        $lines = & gh api "repos/$Slug/releases/tags/$tag" --jq '.assets[] | [.name, (.size|tostring), (.digest // "")] | @tsv' 2>$null
        foreach ($l in @($lines)) {
            $p = "$l".Split("`t")
            if ($p.Length -ge 3 -and $p[0] -eq $name) {
                return [pscustomobject]@{ name = $p[0]; size = [int64]$p[1]; digest = $p[2] }
            }
        }
    } catch { }
    return $null
}

function Get-LocalVersion {
    if (-not (Test-Path $Manifest)) { return '' }
    $m = Select-String -Path $Manifest -Pattern 'android:versionName="([^"]+)"' | Select-Object -First 1
    if ($m) { return $m.Matches[0].Groups[1].Value }
    return ''
}

# ───────────────────────── 核对 ─────────────────────────
if ($PSCmdlet.ParameterSetName -eq 'Verify') {
    Write-Host "发布一致性核对（$Slug）" -ForegroundColor Cyan
    if (-not (Test-Path $UpdateJson)) { Die 'update.json 不存在' }

    $u = Get-Content $UpdateJson -Raw | ConvertFrom-Json
    Info "update.json  version=$($u.version)  size=$($u.size)  sha256=$($u.sha256)"

    if (-not $u.apk)   { Die 'update.json 里没有 apk 字段' }
    if (-not $u.sha256 -or $u.sha256.Length -ne 64) { Die 'update.json 的 sha256 不是 64 位十六进制' }

    # 从下载地址里拆出 tag 与文件名
    $mm = [regex]::Match($u.apk, 'releases/download/(?<tag>[^/]+)/(?<file>[^/?#]+)')
    if (-not $mm.Success) { Die "apk 地址不是 release 直链，没法核对：$($u.apk)" }
    $tag  = $mm.Groups['tag'].Value
    $file = $mm.Groups['file'].Value
    Info "线上应为此 tag 的产物：$tag / $file"

    # 版本号：清单里的 version 必须就是 tag 的版本
    if ("v$($u.version)" -ne $tag) {
        Bad "版本不一致：update.json 说 $($u.version)，apk 地址里的 tag 是 $tag"
        $fail = $true
    } else { Ok "版本一致：$($u.version) ↔ $tag" }

    $asset = Get-Asset $tag $file
    if (-not $asset) { Die "线上找不到资产 $file（tag $tag）" }
    Info "线上资产 size=$($asset.size) digest=$($asset.digest)"

    if ($asset.size -ne [int64]$u.size) {
        Bad "大小不一致：清单 $($u.size)，线上 $($asset.size)"
        $fail = $true
    } else { Ok "大小一致：$($asset.size)" }

    $onlineHash = ''
    if ($asset.digest -and $asset.digest -match 'sha256:(?<h>[0-9a-fA-F]{64})') { $onlineHash = $Matches['h'].ToLower() }
    if ($onlineHash) {
        if ($onlineHash -ne $u.sha256.ToLower()) {
            Bad "SHA-256 不一致：清单 $($u.sha256)，线上 $onlineHash"
            Bad '  这就是"下完 199 MB 却说校验失败"的那种状态'
            $fail = $true
        } else { Ok "SHA-256 一致（GitHub 服务端摘要）" }
    } else {
        Info '线上资产没有 digest 字段（老版本上传），只能靠 -Download 核对'
    }

    # 仓库里的 SHA256SUMS 应与清单同源
    if (Test-Path $Sums) {
        $line = (Get-Content $Sums | Where-Object { $_ -match 'ArsNovaAgens\.apk' } | Select-Object -First 1)
        $sumHash = ($line -split '\s+')[0]
        if ($sumHash -and ($sumHash.ToLower() -ne $u.sha256.ToLower())) {
            Bad "SHA256SUMS 与 update.json 不是同一个包：$sumHash vs $($u.sha256)"
            $fail = $true
        } else { Ok 'SHA256SUMS 与 update.json 一致' }
    } else { Info '仓库里没有 SHA256SUMS（可选）' }

    if ($Download) {
        $dir = Join-Path $Root 'build\release'
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
        # gh release download -p 按资产原名落盘（ArsNovaAgens.apk），不是 <tag>-<file>
        $out = Join-Path $dir $file
        Write-Host "  下载线上产物（可能 1–3 分钟）…" -ForegroundColor Cyan
        & gh release download $tag -p $file -D $dir --clobber
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path $out)) { Die "下载失败：$tag/$file" }
        $realHash = (Get-FileHash -Path $out -Algorithm SHA256).Hash.ToLower()
        $realSize = (Get-Item $out).Length
        if ($realHash -ne $u.sha256.ToLower() -or $realSize -ne [int64]$u.size) {
            Bad "下载回来的包与清单不符：$realSize / $realHash"
            $fail = $true
        } else { Ok "下载回来的包与清单一致（$realSize / $realHash）" }
    }

    Write-Host ''
    if ($fail) { Write-Host '结论：不一致 —— 更新器会下载、然后拒装。' -ForegroundColor Red; exit 1 }
    Write-Host '结论：一致 —— 更新器可以正常下载并校验通过。' -ForegroundColor Green
    if (-not $Download) { Info '想要最硬的证据再加 -Download（把包下回来重算一遍）' }
    exit 0
}

# ───────────────────────── 发版 ─────────────────────────
if (-not $Apk) { $Apk = Join-Path $Root 'ArsNovaAgens.apk' }
if (-not (Test-Path $Apk)) { Die "找不到 APK：$Apk（先跑 .\build-apk.ps1）" }

$version = Get-LocalVersion
if (-not $version) { Die '读不出 AndroidManifest.xml 的 versionName' }
if ($Tag -ne "v$version") {
    Bad "tag（$Tag）与 AndroidManifest 的 versionName（$version）不一致"
    Die '版本位要一起改：AndroidManifest.xml / update.json / AbTools.java'
}
if ($Title -eq '') { $Title = "ArsNova Agens $version" }

$localHash = (Get-FileHash -Path $Apk -Algorithm SHA256).Hash.ToLower()
$localSize = (Get-Item $Apk).Length
$file = Split-Path -Leaf $Apk

Write-Host "发版 $Tag（$Slug）" -ForegroundColor Cyan
Info "APK  $localSize / $localHash"

$exists = & gh api "repos/$Slug/releases/tags/$Tag" 2>$null
if ($LASTEXITCODE -eq 0 -and $exists) { Die "release $Tag 已经存在；要么删掉重发，要么换个版本号" }

# 先在本地产出 SHA256SUMS（上传的就是这个文件，不能事后改）
Set-Content -Path $Sums -Value ("$localHash  $file") -Encoding ascii
Info "已写 SHA256SUMS（本地）"

Write-Host '  上传（190 MB，视网络 1–5 分钟）…' -ForegroundColor Cyan
$ghArgs = @('release', 'create', $Tag, $Apk, $Sums, '-t', $Title, '-R', $Slug)
if ($Notes -and (Test-Path $Notes)) { $ghArgs += @('-F', $Notes) } else { $ghArgs += @('-n', $Title) }
& gh @ghArgs
if ($LASTEXITCODE -ne 0) { Die 'gh release create 失败' }

# 关键一步：拿线上摘要核对，而不是相信"我刚上传的就是这个"
# 刚创建完资产列表可能短暂还没出现 → 重试 6 次（每次隔 5 秒）
$asset = $null
for ($i = 0; $i -lt 6 -and -not $asset; $i++) {
    if ($i -gt 0) { Start-Sleep -Seconds 5 }
    $asset = Get-Asset $Tag $file
}
if (-not $asset) { Die "release 建好了，但取不到资产 $file" }
$onlineHash = ''
if ($asset.digest -and $asset.digest -match 'sha256:(?<h>[0-9a-fA-F]{64})') { $onlineHash = $Matches['h'].ToLower() }
if (-not $onlineHash) { Die '线上没有 digest，无法确认上传的是不是本地这个包（加 -Download 手工核）' }
if ($onlineHash -ne $localHash -or [int64]$asset.size -ne [int64]$localSize) {
    Bad "线上产物与本地不同：$($asset.size) / $onlineHash vs $localSize / $localHash"
    Die '不写 update.json —— 写了就是"下完说校验失败"'
}
Ok "线上摘要与本地一致：$onlineHash"

# 回写清单（此时线上事实已确认，改动才是安全的）
$notesText = $Title
if ($Notes -and (Test-Path $Notes)) {
    $first = (Get-Content $Notes | Where-Object { $_.Trim() -ne '' } | Select-Object -First 1)
    if ($first) { $notesText = $first.Trim() -replace '^#+\s*', '' }
}
$doc = [ordered]@{
    version = $version
    apk     = "https://github.com/$Slug/releases/download/$Tag/$file"
    notes   = $notesText
    sha256  = $onlineHash
    size    = [int64]$asset.size
}
($doc | ConvertTo-Json -Depth 5) | Set-Content -Path $UpdateJson -Encoding utf8
Ok "已回写 update.json（version=$version）"

Write-Host ''
Write-Host '下一步（脚本不替你 commit/push）：' -ForegroundColor Yellow
Write-Host "  git add update.json SHA256SUMS"
Write-Host "  git commit -m `"构建产物：更新 update.json 与 SHA256SUMS（$version）`""
Write-Host "  git push"
Write-Host "  .\tools\release.ps1 -Verify -Download    # 再核一遍"
exit 0

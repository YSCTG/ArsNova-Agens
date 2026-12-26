# ============================================================
#  tools/test/run-tests.ps1 -- 纯 JVM 测试（不装手机、不跑模拟器）
#
#  跑法（PowerShell 7）：  pwsh -NoProfile -File tools\test\run-tests.ps1
#  可选参数：             -AndroidJar <含 android.* 与 org.json 的桩 jar>  -Toolchain <目录>
#
#  只有一份 PolicyVsTest：把 Policy.java / ToolPolicy.java / Run.java / ProcRegistry.java /
#  MigratePolicy.java / Prefs.java 对着 android.jar（桩）编译，再在 JVM 上断言：
#  能力表 / 档位 / 三档模式与 neverAuto / 授权边界 / 危险命令与危险代码判定 /
#  取消登记（ProcRegistry）/ 迁移白名单与值清洗 / AbTools 哈希常量 / 工具能力声明源码级哨兵。
#  Context 相关的方法不测（需要真机）。
#  vstest.mjs 是真机 helper 的协议测试客户端（node tools/test/vstest.mjs <port> <token> '<json>'），
#  不在这个脚本里跑。
#
#  依赖定位（2026-12-26 起不绑定维护者本机）：
#    JDK：        $env:JAVA_HOME，或 -Toolchain / $env:DSHS_TOOLCHAIN / <repo>/toolchain / 同级 dsh-mobile/toolchain 里的 jdk-*
#    android.jar：-AndroidJar，或 $env:ANDROID_JAR，或 <toolchain|ANDROID_HOME>/platforms/*/android.jar
# ============================================================
param(
    [string]$AndroidJar = '',
    [string]$Toolchain = ''
)
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) {
    throw 'run-tests.ps1 needs PowerShell 7+. Run: pwsh -NoProfile -File tools/test/run-tests.ps1'
}
$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Split-Path -Parent (Split-Path -Parent $Here)
$Proj = Join-Path $Root 'android'
$Out  = Join-Path $Root (Join-Path 'build' 'test-classes')

$TcCandidates = @()
if ($Toolchain -ne '') { $TcCandidates += $Toolchain }
if ($env:DSHS_TOOLCHAIN) { $TcCandidates += $env:DSHS_TOOLCHAIN }
$TcCandidates += @((Join-Path $Root 'toolchain'), (Join-Path (Split-Path -Parent $Root) 'dsh-mobile\toolchain'))
$Tc = $null
foreach ($c in $TcCandidates) { if (Test-Path (Join-Path $c 'android-sdk')) { $Tc = $c; break } }

$Jdk = $null
if ($env:JAVA_HOME -and (Test-Path $env:JAVA_HOME)) { $Jdk = $env:JAVA_HOME }
if (-not $Jdk -and $Tc) {
    $j = Get-ChildItem $Tc -Directory | Where-Object { $_.Name -like 'jdk-*' } | Select-Object -First 1
    if ($j) { $Jdk = $j.FullName }
}
if (-not $Jdk) { throw 'JDK not found. Set JAVA_HOME (JDK 17) or pass -Toolchain <dir>.' }

if (-not $AndroidJar) {
    $Sdk = $null
    if ($Tc -and (Test-Path (Join-Path $Tc 'android-sdk'))) { $Sdk = Join-Path $Tc 'android-sdk' }
    elseif ($env:ANDROID_HOME -and (Test-Path $env:ANDROID_HOME)) { $Sdk = $env:ANDROID_HOME }
    if ($Sdk) {
        $AndroidJar = Get-ChildItem (Join-Path $Sdk 'platforms') -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'android.jar' } |
            Where-Object { Test-Path $_ } | Select-Object -First 1
    }
}
if (-not $AndroidJar -and $env:ANDROID_JAR -and (Test-Path $env:ANDROID_JAR)) { $AndroidJar = $env:ANDROID_JAR }
if (-not $AndroidJar) {
    throw 'android.jar not found. Pass -AndroidJar <stub jar>, set ANDROID_JAR / ANDROID_HOME, or keep a toolchain/ dir.'
}
# -AndroidJar may be a classpath list (PathSeparator-joined), e.g. android-stub.jar + json.jar for CI
$sep = [string][System.IO.Path]::PathSeparator
$jarParts = @($AndroidJar -split [regex]::Escape($sep) | Where-Object { $_ -ne '' })
$missingJar = @($jarParts | Where-Object { -not (Test-Path $_) })
if ($jarParts.Count -eq 0 -or $missingJar.Count -gt 0) {
    throw ('android.jar / classpath not found: ' + ($missingJar -join ', '))
}
$exe = if ($IsWindows -or $env:OS -eq 'Windows_NT') { '.exe' } else { '' }
$Javac = Join-Path (Join-Path $Jdk 'bin') ("javac$exe")
$Java  = Join-Path (Join-Path $Jdk 'bin') ("java$exe")

New-Item -ItemType Directory -Force -Path $Out | Out-Null
$src = Join-Path $Proj (Join-Path (Join-Path 'src' 'com') 'arsnova\agens')
if (-not (Test-Path (Join-Path $src 'Policy.java'))) { $src = Join-Path $Proj 'src/com/arsnova/agens' }
$files = @(
    (Join-Path $src 'Policy.java'),
    (Join-Path $src 'ToolPolicy.java'),
    (Join-Path $src 'Run.java'),
    (Join-Path $src 'ProcRegistry.java'),
    (Join-Path $src 'MigratePolicy.java'),
    (Join-Path $src 'Prefs.java'),
    (Join-Path $Here 'PolicyVsTest.java')
)
& $Javac -encoding UTF-8 -cp $AndroidJar -d $Out @files
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
# -Darsnova.src：给「每个 CONFIRM 能力都必须在 Policy 之外有声明」的源码级断言定位源码目录
$cp = $Out + [System.IO.Path]::PathSeparator + $AndroidJar
& $Java "-Darsnova.src=$src" -cp $cp PolicyVsTest
exit $LASTEXITCODE

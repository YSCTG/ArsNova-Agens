# ============================================================
#  tools/test/run-tests.ps1 -- 纯 JVM 测试（不装手机、不跑模拟器）
#
#  跑法（PowerShell 7）：  pwsh -NoProfile -File tools\test\run-tests.ps1
#
#  现在只有一份 PolicyVsTest：把 Policy.java + Prefs.java 对着 android.jar 的桩编译，
#  再在 JVM 上断言能力表 / 档位 / 授权边界 / 审计哈希链。Context 相关的方法不测（需要真机）。
#  vstest.mjs 是真机 helper 的协议测试客户端（node tools/test/vstest.mjs <port> <token> '<json>'），
#  不在这个脚本里跑。
# ============================================================
$ErrorActionPreference = 'Stop'
$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Split-Path -Parent (Split-Path -Parent $Here)
$Proj = Join-Path $Root 'android'
$Out  = Join-Path $Root 'build\test-classes'

$Tc = $null
foreach ($c in @((Join-Path $Root 'toolchain'), (Join-Path (Split-Path -Parent $Root) 'dsh-mobile\toolchain'))) {
    if (Test-Path (Join-Path $c 'android-sdk')) { $Tc = $c; break }
}
if (-not $Tc) { throw 'Android toolchain not found (need JDK + android-sdk)' }
$Sdk = Join-Path $Tc 'android-sdk'
$Jdk = Get-ChildItem $Tc -Directory | Where-Object { $_.Name -like 'jdk-*' } | Select-Object -First 1
if (-not $Jdk) { throw 'JDK not found' }
$AndroidJar = Get-ChildItem (Join-Path $Sdk 'platforms') -Directory |
    Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'android.jar' } |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $AndroidJar) { throw 'android.jar not found' }
$Javac = Join-Path $Jdk.FullName 'bin\javac.exe'
$Java  = Join-Path $Jdk.FullName 'bin\java.exe'

New-Item -ItemType Directory -Force -Path $Out | Out-Null
$src = Join-Path $Proj 'src\com\arsnova\agens'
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
& $Java "-Darsnova.src=$src" -cp ($Out + ';' + $AndroidJar) PolicyVsTest
exit $LASTEXITCODE
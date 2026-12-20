# AGENT-HANDOFF · ArsNova Agens

> 给**接手工作的 agent** 看的。目标：读完这一页就能开工，不用翻历史。
> 人类可读版在 `docs/08-handoff.md`（讲设计取舍），这份只讲**怎么动手**。

---

## 0 · 三十秒判断

这是一个 **Android 原生 Agent 运行时**（不是聊天壳）：真 shell、真文件、真界面操作、
113 个工具、29 个独立 dex 能力包。（电脑协同已移出默认发行版 → `extras/pc-bridge/`）

代码全在一个仓库里，**没有 Gradle**，构建是手搓 PowerShell 链。

```bash
git clone https://github.com/YSCTG/ArsNova-Agens.git && cd ArsNova-Agens
```

**接手前先做这一件事**：跑一次构建，确认你环境能出 APK（约 5–8 分钟）。

---

## 1 · 环境事实（照抄即可）

| 项 | 值 |
|---|---|
| 工作区 | `C:\Users\1\Documents\deepseek-harness\default-workspace\dshs` |
| 工具链 | `...\dsh-mobile\toolchain\android-sdk` · `jdk-17.0.21.1+2` |
| 环境变量 | 先 `. .\tools\env.ps1`（设置 `ANDROID_*`，并把 `TMP` 指到 `build\tmp`） |
| adb | `. .\tools\env.ps1` 后用 `$ADB`；实机序列号 `3BPUT24426007972` |
| 构建 | `.\build-apk.ps1` → `ArsNovaAgens.apk`（约 190 MB） |
| 版本 | `versionName 101.100` / `versionCode 387` |
| Python（做 docx 等） | `C:\Users\1\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe` |
| 分支 / 远端 | `master` · `https://github.com/YSCTG/ArsNova-Agens.git` |

**为什么 `TMP` 要改**：沙箱拒写 `%TEMP%`，adb 守护进程和模拟器都要写那里，不改就起不来。

---

## 2 · 三条命令开始干活

```powershell
. .\tools\env.ps1                                  # 1. 环境
.\build-apk.ps1                                    # 2. 构建（末尾打印 sha256）
adb -s 3BPUT24426007972 install -r ArsNovaAgens.apk # 3. 安装（永远用 -r）
```

**不要用 `adb uninstall`** —— 会清掉用户的会话、key 和授权记录。永远 `install -r`。

装完自检：

```powershell
adb -s 3BPUT24426007972 shell am start -n com.arsnova.agens/.MainActivity
adb -s 3BPUT24426007972 shell "pidof com.arsnova.agens || echo 挂了"
```

电脑协同（2026-12-18 起移出默认发行版，不进 APK；源码/文档在 `extras/pc-bridge/`）：

```bash
cd extras/pc-bridge
node selftest.mjs      # 9 项，不需要手机，必须全绿
```

---

## 3 · 仓库地图

```
android/src/com/arsnova/agens/   155 个类 / 46,422 行（口径见下）
  ├─ MainActivity.java   5,615  窗口 + 对话驱动
  ├─ Agent.java          2,112  循环、工具调度、压缩
  ├─ SettingsActivity    1,553  设置外壳（各节来自包）
  ├─ Kernel.java               注册表、工具分发、allowed 闸门
  ├─ Policy.java               29 条能力注册（28 个语义，ui.read/ui.inspect 同义；2026-12-20 加 adb.shell）
  ├─ PkgDex.java               dex 加载 + 内容哈希缓存
  └─ Pkg*.java         32 个    29 个 dex 入口 + PkgDex/Pkgs/PkgExt（非入口）
  └─ android/src-vshelper/     后台虚拟屏特权 helper 源码（app_process 里跑，单独编成 assets/vscreen/helper.dex）
android/AndroidManifest.xml      版本位之一
assets/pkgdex/*.dex          29 个包（构建产物）
assets/tools.zip             65 MB 终端/Node 工具链（需自行组装）
build-apk.ps1                构建脚本（dex 拆分表在这里）
extras/pc-bridge/            电脑协同（已移出默认发行版）：电脑端 + PkgRelay.java + 协议文档
docs/                        编号 01–08 八篇（03 = packages.md）；另有方案/验证类文档
```

**包内 / 宿主分界**：`14,182 行` 在包里（`Pkg*` + `Extra` 里声明的引擎类），
`32,240 行` 在宿主。宿主里**没有工具定义**。

**行数口径**：这三个数都是逐文件 `-split "\n"` 累计（**每个文件末尾的空行也算一行**）。
按 `Get-Content` 数行则是 46,267 / 14,147 / 32,120。引用时别混口径，差的就是「文件数」那么多。

---

## 4 · 会让改动静默失效的不变量

违反这些不会报错，只会"某个功能莫名其妙不工作"。

### 4.1 能力必须先在 `Policy` 注册

```java
// Policy.java 的表里必须有一行
put("your.cap", Tier.APP, Decision.AUTO, "说明");
```

没注册 = 未知能力 = `DENY` = 工具**调不起来也不报错**。踩过两次（`ui.inspect`、`net.listen`）。

### 4.2 包的工具体必须能被 `Kernel.register` 看见

`register(pkg)` 会自动把 `pkg.tools` 里的工具写进 `OWNER`。
**如果工具不在 `pkg.tools` 里**（例如自己 new 出来直接分发），`owner` 就是 `null`，
fail-closed 会把它拒掉。日志特征：

```
能力包已关，工具不注册：pc_ping（包 null）
```

### 4.3 跨加载器只能 `public`

每个包一个独立 `DexClassLoader`，**包看不见包**。`package-private` 一律
`IllegalAccessError` —— 已踩 11 次。

构建期守卫：4 空格缩进的成员必须 `public`（否则**构建失败**）；8 空格（嵌套类成员）**只警告**
—— 所以新增嵌套类并打算给包用时，**自己先把构造器写 `public`**。

### 4.4 工具的 `schema()` 不能抛异常

`ToolCatalog.fill` 是逐条 `try`。抛异常只丢它自己，但那条工具**对模型不可见**。
改 schema 后跑一次真机，看工具清单数有没有掉。

### 4.5 改了包就 bump `versionCode`

dex 缓存名是 `<包>-<versionCode>-<内容哈希前8位>.dex`，理论上能自愈，
但版本号不 bump 时升级路径不可靠。**改了接口的包，版本号一起改。**

### 4.6 闸门在分发口（`Kernel.call`）统一过，不靠工具自觉

**2026-12-18 起**：`Kernel.call` 在调 `t.call(args, ctx)` 之前，会用 `t.capability()` 统一调一次
`ctx.gate(cap, target)`（DENY / 确认 / 审计都走 `Agent.gate`）——忘了在工具里写 `ctx.gate`
不再等于没有闸门。工具内部再对**同一个能力**调 `ctx.gate()` 会被 `GatedCtx` 直接放行（不重复弹窗）；
对**别**的能力调 `ctx.gate()`（如 `net_fetch` 发 POST 时另过 `net.egress`）照常走原闸门。

后果：`capability()` 必须**如实**声明 ——
- 会写文件的工具不能声明成 `fs.read`（`video_audio` 曾这样，已改 `fs.write`）
- 外部来源的脚本执行归 `code.exec`（`.anp` 的 python 动作已从 `shell` 改过来）
- 确认框里"对象"默认由 `Kernel.gateTarget()` 从参数取（`path` / `url` / `command`），取不到用工具名

---

## 5 · 改动流程与验收标准

### 加一个工具

```java
// 某个 Pkg*.java 里
static final class MyTool extends Kernel.PkgTool {
    public String name()        { return "my_tool"; }
    public String capability()  { return "fs.read"; }   // 必须在 Policy 表里
    public String description() { return "一句话说清它干什么"; }
    public JSONObject schema() throws Exception { return ToolCatalog.schema(...); }
    public String call(JSONObject a, Kernel.Ctx ctx) throws Exception { ... }
}
// install() 里：
p.tools.add(new MyTool());
```

**验收**：构建通过 → 装 → 真机让模型调一次 → 日志里没有 `能力包已关` / `未声明的能力名`。

### 加一个包

1. 写 `PkgXxx.java`，`Kernel.Pkg` + `Kernel.register`
2. `Pkgs.java` 的 `dexPkgs` 表加一行
3. `build-apk.ps1` 的 `$optPkgs` 加一行（`Name` / `Dex` / 可选 `Extra`）
4. 构建 → 日志确认 `dex trace: 装载成功 xxx`

### 搬一块界面进包

判据：**它是在"渲染一个视图"，还是在"驱动一个 Activity"** —— 前者能搬，后者搬不动。

九步（详见 `docs/07-contributing.md`）：量依赖（>10 个别搬）→ 定 `XxxCtx` 接口 →
`this`→`c` → **宿主字段改方法内局部变量**（漏了会报"找不到符号"）→ 补 import →
被用到的成员改 `public` → 宿主留一行转发的门面 → bump 版本 → 真机验证。

### 改电脑协同协议（已移出默认发行版）

`relay` 包 / `arsnova://pair` 深链 / `MainActivity.handlePairLink` 已从默认构建删除（2026-12-18）。
电脑端源码、`PkgRelay.java` 与协议文档在 `extras/pc-bridge/`
（自检：`cd extras/pc-bridge && node selftest.mjs`，9 项）。恢复方法见 `extras/pc-bridge/README.md`。

### 发版（顺序是钉死的）

```powershell
.\build-apk.ps1                                     # 出包，记末尾 sha256
.\tools\release.ps1 -Tag v101.99 -Notes notes.md    # 上传 → 核线上 digest → 回写 update.json
git add update.json SHA256SUMS; git commit; git push
.\tools\release.ps1 -Verify -Download               # 下回来重算，和清单比对
```

**`build-apk.ps1` 不再改 `update.json`**（2026-12-08 就是这里出的事：本地构建把清单里的
哈希换成了没发布的包，地址还指着旧 release → 所有人更新时下完 190 MB 都"校验失败"）。
清单只能由 `release.ps1` 在**上传并核对线上摘要之后**写。

**同一份源码两次构建的 sha 不一样**（zip 条目带时间戳，包体大小可以完全相同）。
所以哈希必须取自"真正上传的那个文件"，不能隔一次构建再去算。

---

## 6 · 验证手册（别只看编译通过）

| 改动 | 怎么证明有效 |
|---|---|
| 任何 APK 改动 | `.\build-apk.ps1` 出 OK → `install -r` → 启动 → `pidof` 有进程 |
| 界面 | 截图（`adb exec-out screencap -p > x.png`）对照旧图 |
| 工具注册 | `adb logcat -d \| grep -E "工具清单候选\|能力包已关\|未声明的能力名"` |
| dex 装载 | `adb shell "grep -a 'dex trace' /sdcard/Download/pdftest.log \| tail -30"` |
| 电脑协同（extras） | `cd extras/pc-bridge && node selftest.mjs`（9 项） |
| 发布产物 | `.\tools\release.ps1 -Verify -Download`（把包从 release 下回来重算，和清单比对） |

**报告时把"已验证 / 未验证"分开写**，这是这个项目的习惯。

---

## 7 · 症状 → 原因 → 修法

| 症状 | 真实原因 | 修法 |
|---|---|---|
| 模型说"没有 X 这个工具" | `OWNER` 里没有它（包没登记）/ 或 `fill` 早期被一个异常吞掉后面全部 | 看日志 `（包 null）`；`register` 已自动登记；`fill` 已逐条 try |
| 工具永远调不起来且无报错 | 能力名没在 `Policy` 注册 | 补一行 `put(...)` |
| `AbstractMethodError: ChatUi.xxx` | 旧 dex 被复用 | 内容哈希缓存已修；仍要 bump 版本 |
| `IllegalAccessError` | 跨加载器调包私有成员 | 改 `public`；注意 8 空格守卫只警告 |
| 首启黑屏 | 包还没装载就渲染界面 | 先 `Kernel.attach` + `installAll` + `loadDex` |
| 大量"找不到符号" | 搬代码时引用了宿主**字段** | 改成方法内局部变量 |
| "变量可能已分配" | `final` 变量在 try/catch 双赋值 | 用 `final String[] out = new String[1]` |
| `ClassCastException` 当 Activity 用 | `c` 是 Context 不是 Activity | `((Activity) c).recreate()` |
| `adb devices` 空，但 Windows 有 ADB Interface | 手机侧 adbd 未应答 / HDB 协议 | 见 §8；不是代码问题 |
| MTP 复制 190 MB 崩 `0xC0000374` | PowerShell COM 堆损坏 | 让用户资源管理器里拖 |
| 点"检查更新"，下完 190 MB 说**校验失败** | `update.json` 描述的包和 `apk` 地址上的不是同一个（本地构建把哈希换了，地址还指着旧 release） | `.\tools\release.ps1 -Verify` 看是版本还是哈希对不上；别再手改清单，用 `release.ps1 -Tag …` |
| 同一份源码两次构建 `sha256` 不同、大小相同 | zip 条目带构建时间戳，属正常 | 哈希取"真正上传的那个文件"；`release.ps1` 已按线上 digest 回写 |

---

## 8 · 设备与 adb（这块最容易浪费时间）

实机 `3BPUT24426007972`（华为 ADA-AL10U）**经常掉线**。开工前先：

```powershell
adb devices -l
```

判读：

| 现象 | 含义 |
|---|---|
| `... device` | 正常，继续 |
| `... offline` | 残留条目，`adb kill-server; adb start-server` |
| 列表为空，但 `Get-PnpDevice` 有 `VID_12D1&PID_107E&MI_02` | **手机侧 adbd 没应答**，不是你代码的问题 |
| 没有 `MI_02` 接口 | 手机「USB 调试」关着，让用户去开发者选项打开并接受授权 |

已知无效的折腾（别重复）：换两个版本的 adb（37.0.3 / 34.0.5）、
杀 Phone Link、重启 adb server、改 TMP —— 都试过，都没能救回来。

**`adb shell input tap` 要小心**：盲点会落到系统控制中心或桌面。
点之前用 `dumpsys activity activities | grep mResumedActivity` 确认前台是自己。
另外 `input text` 不能带中文和 `;`/`&`。

---

## 9 · 当前状态快照

### 已验证（有证据）

- 构建链出 APK、签名、`install -r` 升级、启动
- 29 个包装载（2026-12-18 移出 relay 后 28，再加 vdisplay 为 29；**2026-12-20 真机复验**：华为 ADA-AL10U / Android 12 上 vdisplay.dex 装载、12 个工具可见，详见 `docs/虚拟屏设计-2026-12-18.md` §10–§11）
- 工具注册与清单（2026-12-20 真机：开内置 Android shell + 无障碍后 113 个工具全部可见；adb `action=shell` 走 `adb.shell` 确认框、后台会话硬拒；vdisplay 真机过 caps/open/launch/dump/screenshot/tap/type/input/gesture/handoff/close + 多会话 + FLAG_SECURE 敏感屏拦截与自动迁回主屏）
- 设置各节（模式/权限/模型服务/插件/环境；电脑协同节随 relay 移出）
- 配对链（已移出默认发行版）：出码 → 中继换配对串 → 握手 `pong`（`extras/pc-bridge/selftest.mjs` 9/9，2026-12-18）
- 长任务完成通知（`dumpsys notification` 里能查到 title/text）
- 2026-12-20 晚（101.99 之后的一批 High/Medium，随 101.100 发布）：
  - **H4/H5** `MainActivity`：后台线程一律走 `agentFor(Session)`（不读写共享 `session/agent` 字段，切会话竞态不再串会话）；
    `autoResumeIfNeeded` 捕获 sid、`onResumeTurn(sid)` 登记 `runningSessions`、写 `lastTurnEventAt`、按 sid 收尾；
    看门狗/续跑不再影响别的会话。真机：A 会话跑 python sleep 7 时立刻 ＋ 新会话发 hi，切回 A 回复与工具结果都在自己的会话里。
  - **H9** goal/schedule 不再托管到 `:plugin`（状态在宿主：目标文件按会话 id、定时任务写主进程 prefs+AlarmManager）→ 改回主进程 `PkgDex.loadOptional` 装载；
    目标每轮经 `Agent.withGoalNote` 附在最后一条 user 消息末尾（系统提示仍冻结，前缀缓存不破）。真机：goal_set 后下一轮模型能引用【当前目标】；新会话 `schedule_list` 能看到旧会话建的任务。
  - **H10** 市场插件 MCP 脚本要同意才起（与钩子同一份 `market_ok_<id>` 哈希；`PluginHooks.recordMarketConsent` 同时记 MCP 脚本）。
  - **F40** 危险命令免确认按命令族匹配（`Agent.userAskedForCommand`），`rm -rf /sdcard|/storage|/data|…` 也进 DANGEROUS。真机：消息含 "Remove" 时 `sh pm clear …` 仍弹「危险命令（不可回滚）」确认框，点「再想想」后模型不重试。
  - **F41** Session 索引：`index.json.tmp` + fsync + rename + `index.json.bak` 回退；**F44** 并行工具超时填可读文本；**F17/F79** 隐藏 WebView 本地页禁跨文件/跨源访问。
- 2026-12-20 深夜（vdisplay 健壮性 + 测试基建 + 发布链加固，随 101.100 发布）：
  - vdisplay：按命令读超时（30/20/15/10s）+ `sessionLost` 清本地会话表；`vdisplay_close` 先删本地再调 helper（helper 死了也能重开）；helper `launch` 解析 am start 错误并轮询 `am stack list` 确认任务真落在目标 display；会话槽默认 2 个；`vdisplay.read/capture/act` 改挂 `Tier.VD`（无后端时 8 个工具不进清单）；设置页 adb 对话框确认后 `Agent.rebuildActiveTools()`。
  - 测试：`tools/test/` 里旧的 com.dshs 时代 5 个测试已删（git 历史可查），换成 `PolicyVsTest.java` + `vstest.mjs` + `run-tests.ps1`（`pwsh -NoProfile -File tools\test\run-tests.ps1`，50/50）；pdftest 的 SelfCheck 改走 `PkgDev` 桥。
  - 发布链：`build-apk.ps1` 缺 `dshs.keystore` 默认报错（仅 `-AllowNewKey` 才生成新钥；口令可用 `DSHS_KS_PASS`），构建后核对签名证书 = 发布证书 `775f56ee…`；`tools/release.ps1` 发版前校验签名证书、APK 内 versionCode/versionName 与清单一致、版本号相对 update.json 递增，并把 `android/assets/abt.zip` 一起挂到 release；`AbTools.java` 兜底 URL 改到 `v101.100`（发 101.100 时 AbTools 必须同步到该 tag）。
- **发布链一致性**（2026-12-12 接手时补）：`update.json` / `SHA256SUMS` 与线上
  `v101.96` 资产的 `size` + `digest` 逐项一致（`tools\release.ps1 -Verify` 通过，
  反例也验过：喂旧清单会红、退出码 1）；`build-apk.ps1` 构建前后 `update.json` 哈希不变

### 当前的版本事实（别搞混）

| | 值 |
|---|---|
| 线上最新 release | `v101.100`（versionCode 387，2026-12-20 发布：并发/目标/定时/危险命令修复 + vdisplay 健壮性 + 发布链加固；上一版 101.99 = vdisplay + 安全收口） |
| 仓库源码 | `versionName 101.100` / `versionCode 387`（已发布；下一次改版本号再动） |
| `update.json` 应当描述 | 线上那一个包 = 101.100（`5f4051a8…` / 198,955,130；`tools/release.ps1 -Verify -Download` 通过；release 含 `abt.zip`） |

发版顺序（2026-12-20 实测）：先 commit+push 源码 → `tools\release.ps1 -Tag v<版本> -Notes <md> -Title …`
→ commit+push `update.json` / `SHA256SUMS` → `release.ps1 -Verify -Download`。
`release.ps1` 当天修过两处：`gh api` 带中文说明时 GBK 下 `ConvertFrom-Json` 失败（改 `--jq` 取 TSV）、
`-Download` 落盘名（`gh` 按资产原名，不带 tag 前缀）；上传后资产列表可能晚几秒，已加重试。

> 101.96 → 101.99 的升级注意：release 说明里有「电脑协同移出默认发行版」「无障碍服务重开一次」
> 「adb action=shell 每次确认」三条用户可见变化。

### 未验证（不要当成已完成）

- （历史）手机端扫码深链：随 `relay` 包 / `arsnova://pair` 深链在 2026-12-18 移出默认发行版而删除，不再需要真机验证。
- 无线调试、模拟器验证：都被环境挡住（见 §8、§10）
- 2026-12-12 这次的构建**没有装到真机**（`adb devices` 为空，见 §8）——
  只证明了"能出包并签名"，没证明"装上去能跑"

### 已知结构性缺口（不是 bug，是取舍）

- 审计链是**未加钥**的 SHA-256，能看出被动过但可被重算
- DEX 插件与宿主**同进程同权限** —— 所以"装插件"按"执行别人的代码"处理
- 原生库**只有 arm64-v8a** → 任何 x86_64 环境（含模拟器）装不上
- 工具链下载没有哈希校验（APK 有）

---

## 10 · 禁区

1. **不要 `adb uninstall`** —— 会丢用户数据
2. **不要清 API key**，除非用户明确要求
3. 不要 `git reset --hard` / `git checkout --` / force push / amend / rebase
4. 改文件前先读（尤其 `MainActivity`、`Agent`、`Kernel`）
5. 不要往宿主加工具（违反"一切皆插件"）
6. 模拟器：本机 VBS 开着与 WHPX 冲突，AVD 又只有 x86_64 镜像 —— 别在这上面耗
7. push 失败时先直接 `git push`，还不行再 `git -c http.proxy=http://127.0.0.1:7890 push`

---

## 11 · 常用命令全表

```powershell
# 环境
. .\tools\env.ps1

# 构建 / 安装 / 启动
.\build-apk.ps1
adb -s 3BPUT24426007972 install -r ArsNovaAgens.apk
adb -s 3BPUT24426007972 shell am force-stop com.arsnova.agens
adb -s 3BPUT24426007972 shell am start -n com.arsnova.agens/.MainActivity

# 调试入口
adb -s 3BPUT24426007972 shell am start -n com.arsnova.agens/.StartupActivity --ez showkey true

# 日志与现场
adb -s 3BPUT24426007972 logcat -d | Select-String 'ARN'
adb -s 3BPUT24426007972 shell screencap -p /sdcard/s.png

# 电脑端（已移出默认发行版，可选）
cd extras/pc-bridge; node arsnova-node.mjs     # 面板（浏览器自动打开）
cd extras/pc-bridge; node selftest.mjs         # 9 项自检

# 发版与发布核对
.\tools\release.ps1 -Verify                    # 清单 vs 线上 digest（秒级）
.\tools\release.ps1 -Verify -Download          # 再把 190 MB 下回来重算（最硬的证据）
.\tools\release.ps1 -Tag v101.99 -Notes notes.md   # 上传 → 核摘要 → 回写清单（不 commit）
```

**版本号四处一起改**：`AndroidManifest.xml`（versionName + versionCode）、
`update.json`（只由 `release.ps1` 写）、`AbTools.java`（工具链地址里的版本）。
改完先 `.\tools\release.ps1 -Verify` 看线上事实，别让清单指向一个没发布的包。

---

## 12 · 术语

| 词 | 含义 |
|---|---|
| 包 / Package | 一个独立 dex，声明自己的工具、设置节、提示词片段 |
| 桥 / Bridge | 宿主接口 + 静态持有者，包在 `install()` 注册实现。源码里 6 个 `*Bridge` 类（4 个由包注册），chat/ui 走 `Kernel.Service`；文档桥表列 7 行 |
| 能力 / capability | 工具声明的权限单位，决定档位与默认决策 |
| 档位 / Tier | `APP` / `A11Y` / `ADB` |
| 范围 / scope | 资源级授权的对象（目录、主机），8 小时 TTL |
| 工作区 | 手机上一个目录，被当作 Agent 的全权区域 |
| HANDOFF.md | 手机与电脑共享工作区里的交接文件 |

---

## 13 · 深一点的材料

| 想了解 | 看 |
|---|---|
| 为什么这样分层、哪些搬不动 | `docs/08-handoff.md` |
| 能力表与权限模型 | `docs/04-security.md` |
| 电脑协同（已移出） | `extras/pc-bridge/README.md` · `extras/pc-bridge/docs/05-pc-bridge.md` |
| 构建、发布、校验 | `docs/06-build.md` |
| 搬代码的九步清单 | `docs/07-contributing.md` |
| 包与工具全表（脚本生成） | `docs/packages.md` |

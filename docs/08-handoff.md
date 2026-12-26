# 08 · 技术交接

写给接手的人：这个项目**是什么、怎么搭起来的、哪些地方是硬的、哪里埋过雷**。

不谈路线图，只谈现状与技术特点。

---

## 一、一句话

**跑在 Android 手机上的 Agent 运行时**：真终端、真文件、真界面操作、可插拔的能力包。（可选的电脑协同已于 2026-12-18 移出默认发行版，见 `extras/pc-bridge/`。）

不是聊天套壳。对话是控制台，真正干活的是 113 个工具调用。

---

## 二、硬约束（改动前必须知道）

### 1. 一切皆插件

**行为住在包里，宿主只负责开窗、跑循环、守闸门。**

| 层 | 职责 | 体量 |
|---|---|---|
| 宿主 | 窗口、Agent 循环、策略闸门、包加载器、运行时（Python/Node/Shell/WebOffice） | 34,305 行 / 124 个类（另有 `org/libreoffice/Bootstrap.java` 36 行胶水） |
| 能力包 | 全部工具、全部界面渲染、设置节、提示词片段 | 14,544 行 / 35 个类 / 29 个 dex |

宿主里**没有任何工具定义**。`kernel, policy, loop, loader, bridges` 故意留在宿主 —— 如果循环本身是可替换的包，一个包就能关掉闸门、改审计、自己调度自己，那就没有可信的执行者了。

### 2. 每个包一个独立 DexClassLoader

**宿主看不见包里的类**（父加载器只能反向看）。因此：

- 每次跨层调用都要过桥（接口 + 静态持有者）
- `package-private` 跨加载器一律 `IllegalAccessError` —— 已经踩过 11 次
- 构建期有守卫：会被包调用的宿主类，4 空格缩进的成员必须 `public`，否则**构建失败**；8 空格（嵌套类）只警告

### 3. 无 Gradle、无 AndroidX、无第三方 SDK

手搓链：`aapt2 → javac → d8 → zipalign → apksigner`，单次约 6–7 分钟（本机实测 396 秒）。

代价是全靠约定维持秩序；收益是构建过程完全可见、没有插件黑盒。

---

## 三、运行时结构

```
├─ classes.dex / classes2.dex        宿主
├─ assets/pkgdex/<name>.dex          29 个能力包
├─ assets/vscreen/helper.dex         虚拟屏特权 helper（app_process，零宿主依赖）
└─ lib/arm64-v8a/*.so                17 个原生库（Python / LibreOffice / NSS / Node 相关）
```

包加载顺序与依赖：

```
core ← fs, shell, web, ui, app, media, office …
```

`Kernel.Pkg` 声明 id / 名称 / 版本 / 提示 / 依赖 / 工具 / 设置节 / 配置 schema。
`Kernel.register(pkg)` 做三件事：登记归属、接上生命周期、把设置节交给渲染层。

**关键不变量**：`register` 会**自动**把 `pkg.tools` 里每个工具写进 `OWNER` 表。
早期只有 `declare()` 才写，导致用 `p.tools.add(...)` 的包工具 owner 全是 `null`，
fail-closed 之后整包工具静默消失（`pc_*` 就是这么"不存在"的）。

---

## 四、桥（跨加载器唯一通道）

宿主侧定义接口 + `volatile` 持有者，包在 `install()` 里注册实现。

| 桥 | 实现方 | 用途 |
|---|---|---|
| `LlmBridge` | `llm` | 模型调用与 key |
| `DshBridge` | `import` | Cordis 插件的装/卸/postinstall |
| `OfficeBridge` | `office` | 文档引擎（4,170 行在包里） |
| `SelfCheckBridge` | `dev` | 端上自检（`SelfCheck` + `Tests` 共 1,803 行） |
| `SetupBridge` | `llm` | 首启配 key 那一屏 |
| `RemoteCtxBridge` | 宿主（托管包 IPC） | 隔离进程插件跑在 `:plugin` 进程（goal/schedule 已改回宿主，不再走这里） |
| `ChatUi` / `Skin.ui` | `chat` / `appearance` | 界面渲染 |

**门面技巧**：`Office.java` 只有 15 行，保留原静态签名、内部转发给桥。
40+ 个调用点一行没改，实现整体搬进了包。这是搬代码最省事的方式。

---

## 五、一次请求的链路

```
用户输入 → MainActivity.onSend
  → Agent.run
      ├─ 组装系统提示（各包通过 Ext.PROMPT 贡献片段）
      ├─ 工具清单（Kernel.tools → 按包开关、能力档过滤）
      ├─ DeepSeekClient.chat ──SSE──▶ 模型
      ├─ tool_call → Kernel.call
      │     ├─ Policy.decide(capability)     ← 闸门
      │     ├─ 包里的实现执行
      │     └─ 审计（哈希链）
      └─ 结果回填，继续下一轮
  → 界面（全部由包渲染）
```

**工具清单是"真的不存在"，不是画删除线**：包关掉 = 工具不进清单也调不到。

---

## 六、工具与能力模型

**113 个工具 / 28 个能力 / 3 个档位 + 虚拟屏后端档 VD。**（2026-12-18：`relay` 7 个工具移出；新增 `vdisplay` 12 个工具 / 4 个能力。2026-12-20：`adb` 工具的 `action=shell` 拆为能力 `adb.shell`，恒 CONFIRM、后台硬拒。2026-12-26：安全 High 修复——`adb` 的 `install` 归入 `pkg.install`、`uninstall` 归入 `pkg.uninstall`、`import_key` 归入 `adb.shell`，`app_run` / `apk_install` 归入 `pkg.install`；`pkg.install` 与 `pkg.uninstall` 从恒不可用的 ADB 档改挂 APP 档；新增 `schedule.add`；删除零引用的 `sys.settings` / `sys.input`）

| 档位 | 含义 |
|---|---|
| `APP` | 普通应用权限 |
| `A11Y` | 无障碍（读界面树、点击） |
| `ADB` | 系统级（2026-12-26 起表内暂无能力挂这一档：`Agent` 里 `adb` 档恒 false，装卸应用改挂 APP 档，由 `AdbCli.enabled` 检查「Android shell 是否启用」） |

按能力分组的工具数：

```
fs.read 20 · agent.spawn 20 · fs.write 17 · net.fetch 10 · shell 9
ui.inspect 4 · code.install 4 · ui.act 4 · vdisplay.session 4 · vdisplay.act 4
mcp.call 3 · vdisplay.read 3 · pkg.install 2 · vdisplay.capture 1
app.list · notify · net.listen · clip.read · clip.write · app.launch · code.exec · screen.capture · agent.render · schedule.add（各 1）
```

（按源码 `capability()` 字面声明统计：113 个固定工具 + 动态生成的 Cordis 工具模板；`adb` 等按参数改判能力的工具记在其默认能力下。）

各包工具数：`agent 13`、`vdisplay 12`、`shell 10`、`team 10`、`app 9`、`fs 9`、`web 8`、
`media 6`、`ui 5`、`dev 5`、`import 5`、`author 4`、`core 3`、`goal 3`、`schedule 3`、`lab 2`。

**不变量**：工具声明的能力必须已在 `Policy` 表里注册。
未知能力一律 `DENY` → 工具**静默失效且不报错**。踩过两次（`ui.inspect`、`net.listen`）。

---

## 七、安全边界

### 三档权限（用户自选，设置 02）

| 模式 | 谁会弹窗 |
|---|---|
| 审批模式 | 17 类需授权操作全部问（`Policy.ASK_APPROVE`） |
| 常规模式（默认） | 8 类危险操作（均恒为 CONFIRM：code.install / code.exec / net.egress / pkg.install / pkg.uninstall / adb.shell / schedule.add / vdisplay.session） |
| 自动模式 | 6 类极危（code.install / code.exec / pkg.install / pkg.uninstall / adb.shell / vdisplay.session；其余 CONFIRM 能力也照问） |

工作区内的读、写、跑命令**任何模式都不问**。跑两步就确认一次的任务没人会用。

### 资源级授权

"允许写文件"太粗，所以确认框带范围：

```
能力：FS.WRITE
对象：/sdcard/Download/out.txt
范围：/sdcard/Download
[拒绝] [允许一次] [本任务内都允许]   ← 8 小时 TTL
```

### 与模式无关的技术防护（写在代码里，关不掉）

| 防护 | 位置 |
|---|---|
| 工作区包含检查 | `fs` 工具与 `file` 插件都做规范化后比对 |
| Zip Slip | `Zipx.safe(dir, entryName)`，接在 5 处解压循环 |
| 未登记工具默认拒绝 | `Kernel.allowed` |
| 钩子执行同意 | `PluginHooks.before` 逐条校验 sha256 |
| 更新包校验 | 下载后与缓存复用时都校验 SHA-256 |
| Key 存储 | Android Keystore + AES-256-GCM |

### 明确做不到的（结构性缺口）

- **审计链是未加钥的 SHA-256**：能看出被动过，但能改整个文件的人可以重算
- **DEX 插件与宿主同进程同权限**：不是配置能改的，只能靠"装插件 = 执行别人的代码"这个定位
- **原生 ABI 只有 arm64-v8a**：任何 x86_64 环境（含模拟器）装不上
- 工具链下载没有哈希校验（APK 有，工具链还没有）

---

## 八、电脑协同（已移出默认发行版）

2026-12-18 起，`relay` 能力包（`PkgRelay.java`）、电脑端 `pc-bridge/` 与协议文档
整体移到仓库的 [`extras/pc-bridge/`](../extras/pc-bridge/README.md)，不再打进 APK：

- `Pkgs.dexPkgs` 与 `build-apk.ps1` 的 `$optPkgs` 已去掉 relay
- `AndroidManifest.xml` 的 `arsnova://pair` 深链 intent-filter 已删
- `MainActivity.handlePairLink` 已删

背景：主线收窄为"手机本机的原生 Agent 运行时"；且总检查里协同占了 1 个 Critical
（配对串含密钥明文经公共 ntfy 主题）+ 3 个 High。恢复方法见 `extras/pc-bridge/README.md`。

---

## 九、构建系统

### dex 拆分表

`build-apk.ps1` 里 `$optPkgs` 决定类去哪个 dex：

```powershell
@{ Name = "PkgOffice"; Dex = "office"; Extra = @("OfficeImpl","DocxRich","PptxRich","XlsxRich") }
```

`Name` 前缀匹配（含 `$内部类`），`Extra` 是跟着走的引擎类。
**`Extra` 不能写成 `PkgOffice*`** —— 那会把 `PkgAppearance` 一起搬走。

### 两道守卫

| 守卫 | 规则 |
|---|---|
| 可见性 | 4 空格缩进成员必须 `public`，否则构建失败 |
| 嵌套类 | 8 空格只警告，且只认构造器/方法声明形状 |

### dex 缓存

缓存名 `<包名>-<versionCode>-<sha1(dex) 前 8 位>.dex`。
早期只按 versionCode 缓存，改了接口忘 bump 版本号就会继续跑旧 dex，
表现为 `AbstractMethodError` 且只在触发那个操作时崩。

### 版本位（四处必须一起改）

`AndroidManifest.xml`（versionName + versionCode）、`update.json`、`AbTools.java`（工具链地址里）。

### 产物校验

构建只打印 APK 的 SHA-256 并写 `build/apk/SHA256SUMS`；`update.json` / `SHA256SUMS` 只由
`tools/release.ps1` 在上传并核对线上 digest 后回写。App 侧下载后、缓存复用时都校验（清单缺哈希时
回退 GitHub API 的 asset digest），不匹配删包拒装；取消下载后不会安装。

---

## 十、界面层现状

**你看到的每个像素都由包决定**：顶栏、状态条、气泡、输入坞、工具行、文件卡片、
思考块、空状态、首启配 key 屏、配色与字体。

宿主只决定**顺序与时机**（谁先出现、什么时候出现）。

**判据**：能搬的是"渲染一个视图"的代码（给 Context + 少量回调就够）；
搬不动的是"驱动一个 Activity"的代码（它要的是 Activity 本身）。实测记录：

| 尝试 | 结果 |
|---|---|
| 文件卡、空状态、顶栏、状态条、思考块、错误/提示行、首启屏 | ✅ 搬了，真机验证 |
| 设置里三个插件弹窗（285 行） | ❌ 撤回。`recreate()` / `runOnUiThread()` / `getResources()` 是 Activity 专属，塞进 ctx 等于把 `SettingsActivity` 复制一份（61 个编译错误） |
| 抽屉（`refreshDrawer`，227 行） | ❌ 未搬。依赖 11 个宿主方法，超过"超过 10 个说明没找到接缝"这条线 |

---

## 十一、体量

| 项 | 数字 |
|---|---|
| Java | 48,885 行 / 160 个类（`android/src`，含 `org/libreoffice/Bootstrap.java`） |
| 包内 | 14,544 行 / 35 个类 |
| 宿主 | 34,305 行 / 124 个类 |
| 最大文件 | `MainActivity` 5,850 / `Agent` 2,285 / `OfficeImpl` 1,610 / `SettingsActivity` 1,563 |
| 工具 | 113 |
| 能力 | 28 |
| 包 dex | 29 |
| APK | 189.7 MB，17 个 `.so`，ABI 仅 `arm64-v8a` |
| 版本 | versionName `101.100` / versionCode `387` |
| 构建 | 约 6–7 分钟（本机 2026-12-27 实测 396 秒） |

> **口径**：三个行数都是逐文件 `-split "\n"` 累计（每个文件末尾的空行算一行）；
> 按 `Get-Content`（`wc -l`）数行是 48,725 / 14,509 / 34,181（另加 `Bootstrap.java` 35 行）。
> **能力**：`Policy.java` 里现有 28 条 `put(`（2026-12-26：删 `sys.settings` / `sys.input`，加 `schedule.add`），
> 与上表「28 个能力」同口径；其中 `ui.read` 与 `ui.inspect` 行为相同，按语义算是 27 个。
> 后台/无人值守硬拒名单见 `Policy.neverAuto`。

---

## 十二、踩过的坑（按类型）

### 跨加载器

11 次 `IllegalAccessError`：`PluginHooks.consented`、`UiPlugins.installed`、`EnvSetup.canListApps`、
`LlmCfg$Provider`、`SettingsActivity.confirmDshPub`、`DossierDialog.onNegative`、
`LlmCfg$Model.hasEffort`、`DossierDialog.withNeutral`、`Plugin.insideWorkspace`、
`PluginHooks.sha256Of`、`Skin$TicksView.<init>`。

### 静默失效（最危险的一类）

- 工具能力名未注册 → DENY 且不报错
- `Kernel.register` 不登记工具归属 → fail-closed 后整包工具消失
- `ToolCatalog.fill` 整个循环一个 try → 任何一个 `schema()` 抛异常，**它后面所有工具集体蒸发**
- 包未装载时跑首启屏 → 黑屏（真·新用户会直接看到）

共同点：**编译全绿、单元逻辑对、只在某条真机路径上炸**。

### 编码与转义

- 配对串 base64 的 `+` 在 query 里变成空格
- `adb shell input text` 不能带中文和 `;`/`&`
- PowerShell 解析带引号的循环会莫名其妙断掉
- 子进程脚本里的中文匹配因编码丢失 → 改用索引

### Windows 环境

- 未签名 exe 写「启动」文件夹 → `EPERM`（受控文件夹访问）
- 写 `HKCU\...\Run` 在 exe 里 → `拒绝访问`（同样的命令在 shell 里成功）
  → 最终方案：生成 `安装自启.cmd` 让用户双击（用户进程有完整权限）
- 旧版 adb 需要把 `TMP` 指到可写目录才能起 daemon
- MTP 走 PowerShell COM 复制 190 MB 文件会堆损坏（`0xC0000374`）

### 界面

- `AbstractMethodError: ChatUi.fileCard` ← 旧 dex 被复用
- 自动化点击会落到系统控制中心/桌面，**盲点前必须先确认前台**

---

## 十三、代码地图

| 文件 | 行数 | 是什么 |
|---|---:|---|
| `MainActivity.java` | 5,850 | 窗口组装 + 对话驱动 |
| `Agent.java` | 2,285 | 循环、工具调度、压缩、守卫 |
| `SettingsActivity.java` | 1,563 | 设置外壳（各节来自包） |
| `Kernel.java` | — | 注册表、包枚举、工具分发、`allowed` |
| `Policy.java` | — | 能力表、三档决策、资源级授权 |
| `PkgDex.java` | — | dex 加载与内容哈希缓存 |
| `OfficeImpl.java` | 1,610 | 文档引擎（office.dex） |
| `PkgImport.java` | 1,298 | 生态兼容（Cordis/npm/`.anp`） |
| `PkgChat.java` | 910 | 对话渲染（chat.dex） |
| `Tests.java` / `SelfCheck.java` | 930 / 873 | 端上自检（dev.dex） |

包内实现分布在 29 个在用的 `Pkg*.java`（`PkgRelay` 已移到 `extras/pc-bridge/`）与 `Extra` 里声明的引擎类中。
后台虚拟屏的特权 helper 源码单独放在 `android/src-vshelper/`（不进宿主 javac 源集，由构建脚本单独编成 `assets/vscreen/helper.dex`）。

---

## 十四、术语

| 词 | 含义 |
|---|---|
| **包 / Package** | 一个独立 dex，声明自己的工具、设置节、提示词片段 |
| **桥 / Bridge** | 宿主接口 + 静态持有者，包在 `install()` 里注册实现 |
| **能力 / Capability** | 工具声明的权限单位，决定档位与默认决策 |
| **范围 / Scope** | 资源级授权的对象范围（目录、主机），带 8 小时 TTL |
| **档位 / Tier** | APP / A11Y / ADB / VD（虚拟屏；ADB 档当前表内无能力，ROOT 仅保留枚举） |
| **工作区 / Workspace** | 手机上的一个目录，被当作 Agent 的全权区域 |
| **HANDOFF.md** | 手机与电脑共享工作区里的交接文件 |
| **`Ext.*`** | 扩展点：`SIDEBAR` `SETTINGS` `PANEL` `TOOL` `PROMPT` `TOOLSTYLE` `STATUS` |

---

## 十五、验证方式（项目的习惯）

主张必须带证据，报"已验证 / 未验证"分开：

- **编译通过不算数**，要真机走一遍
- 界面改动 → 截图
- 工具回归 → 看日志里的注册/拒绝记录
- 配对链（extras/pc-bridge，已移出默认发行版）→ `node selftest.mjs`（9 项，不需要手机）
- 发布产物 → 从 release 下回来重算哈希

这套习惯本身就是项目的一部分：踩过的坑大多是"编译全绿但在某条路径上炸"，
只有真跑才暴露。

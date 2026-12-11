# ArsNova Agens

> **文档：[docs/README.md](docs/README.md)** —— 产品、架构、插件与工具总览、安全模型、电脑协同、构建发布、二次开发。
>
> **接手的 agent 从这里开始：[AGENT-HANDOFF.md](AGENT-HANDOFF.md)** —— 环境事实、三条命令、硬不变量、症状速查表、当前状态。



[![Download APK](https://img.shields.io/badge/download-APK-2ea44f?style=flat-square&logo=android&logoColor=white)](https://github.com/YSCTG/ArsNova-Agens/releases/latest)
![Android 8+](https://img.shields.io/badge/android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white)
![arm64](https://img.shields.io/badge/arch-arm64--v8a-555?style=flat-square)
![License](https://img.shields.io/badge/license-PolyForm%20Noncommercial-blue?style=flat-square)

**[English](#english) · [中文](#中文)**

<p align="center">
  <img src="docs/shots/main.png" width="240" alt="transcript">
  <img src="docs/shots/tools.png" width="240" alt="tool calls">
  <img src="docs/shots/workspaces.png" width="240" alt="workspaces">
</p>

---

## English

**An agent that runs on your phone — not a chat box.**

A DeepSeek agent harness written from scratch in Java for Android. One API key, no root,
no PC, no bundled Linux. 76 MB and 330 ms to a working screen.

It reads what is on the screen and taps for you, runs shell commands and Python, drives a
real browser, writes Office documents and media files, and can fan work out to a team of
sub-agents.

### What changed recently

Releases 15–16 went from "generates documents" to "can judge and fix its own output":

- **A design layer for Office.** Five style presets, cover pages, block layout, table headers,
  page numbers — first for PDF, then for docx and pptx.
- **`office_preview`** renders a PDF or a deck to an image and hands it to the model, so layout work
  is a loop (generate → look → adjust) instead of a guess.
- **Images inside slides**, converted to PNG and wired through the package relationships.
- **Background jobs** and a **todo list**, so long work no longer freezes the conversation.
- **MCP over stdio** next to the existing HTTP client.
- **A file-card filter**: only real deliverables are attached (scripts, JSON, logs and
  `probe*/pv_*/preview-*` intermediates are refused).

Three real bugs were found and fixed along the way — a PDF writer that reported success while
writing a zero-byte file, a `spec` passed as a JSON string being silently ignored, and tools that
vanished because an unknown capability name was rejected without a word. Each one now has an
assertion or a log line behind it.

### What it actually does

| Capability | How |
|---|---|
| Read any app's UI | Accessibility service — `ui_dump` returns nodes with text and bounds |
| Tap, swipe, type into other apps | Accessibility gestures — `ui_tap` |
| See the screen | MediaProjection capture, sent to the model as a real image |
| Reach any file | Legacy storage access; the workspace is the phone, not a sandbox folder |
| Shell | Bundled Termux aarch64 binaries: `git`, `gh`, `curl`, `jq`, `node`, `less` |
| Python | Bundled CPython 3.14 with the standard library, no network needed |
| Web | Five browser tools driving a real WebView: open, read text, run JS, click, type |
| Office | Native `docx`/`xlsx`/`pptx`/`pdf` with a design layer: five style presets, cover pages, tables, page numbers, and **embedded images in slides**. `office_preview` renders a PDF page or a deck back to an image so the model can look at its own layout |
| Media | `wav`, `m4a` (AAC), `mp4` (H.264) through the platform's hardware codecs — no ffmpeg |
| Parallel work | `subagent`, `loop`, and a team with a shared, revision-locked task board |
| Skills | 29 built-in procedures, loaded on demand |
| Plugins | `.anp` packages that add tools without a rebuild |
| MCP | Model Context Protocol servers over **HTTP and stdio** (local process, newline JSON-RPC) |
| Background jobs | `job_start` / `job_output` / `job_list` / `job_kill` — long commands run off the turn |
| Plan and track | `todo` keeps a per-session checklist (`pending`/`doing`/`done`) that survives a process kill |
| Schedules | Recurring tasks in a foreground service |
| Workspaces | Any folder on the phone, each with its own conversation history |

48 tools in total. The tool list is frozen per session on purpose: toggling a plugin affects
new sessions only, so a running task never loses a tool mid-flight.

### Why not just bundle a Linux runtime

The obvious shortcut is to ship Ubuntu in a compatibility layer, run Node, and execute the
desktop agent unchanged. That buys full ecosystem compatibility — and costs about a
gigabyte, a syscall translation layer, and three build toolchains.

This project takes the other road: rewrite the loop natively.

| | Runtime-in-a-box | ArsNova Agens |
|---|---|---|
| Install size | APK + ~1 GB runtime | **76 MB total** |
| Cold start | must boot a Linux environment | **321–424 ms** (measured) |
| Idle memory | not published | **74 MB PSS** (measured) |
| Tool overhead | every call crosses the compatibility layer | direct `fork/exec` of a native binary |
| Build | Flutter + Node + JDK + SDK/NDK on Linux | `aapt2 + javac + d8 + apksigner` |
| License | AGPL-3.0 | **PolyForm Noncommercial (非商用)** |
| Ecosystem reach | runs anything you can `apt install` | fixed set of 42 tools |

Both are legitimate. The trade is breadth for weight, and this project chose weight.

### Measured, not claimed

Run on a HUAWEI ADA-AL10U (Android 12, arm64). Startup, PSS and APK size were measured at
release 14.1 and have not regressed since; the self check is measured on every release:

| Metric | Value |
|---|---|
| Cold start (`am start -W`) | **321 / 330 / 424 ms** |
| PSS at idle | **74 MB** |
| APK size | **76 MB**, of which 65 MB is the bundled toolchain |
| On-device self check | **19/19 in about 250 ms** |
| Context compaction | `1,200,463 → 61,223 characters` |

`dev_selfcheck` is a tool, not a script you run on a PC. It generates a docx / xlsx / pptx /
pdf / wav / m4a / mp4 into the cache and validates each one's real structure — zip entries
present and non-empty, the xlsx actually carries its formula, a `%PDF` header, a WAV header
read as little-endian, `ftyp` at byte 4 for m4a and mp4. It also round-trips a session
through disk, pushes an orphan `tool` message through the repair path, and compacts a
1.2-million-character history.

### Behaviour worth knowing

**It talks between tool calls.** One short line before each step; the conclusion at the end
is not restated.

**You can steer it while it runs.** Type into the box and the send button becomes `↪`; the
message is injected at the next safe point (after the current tool returns, before the next
model call) instead of interrupting the work.

**Three guards, each for a different failure.** The same tool and arguments four times in a
row, five identical tool results in a row, or $0.15 spent in one turn — each stops the run
and says why. A hard cap of 80 model round-trips sits behind them.

**Interrupted turns resume themselves.** If the process dies mid-task, the next launch
notices the dangling tool call, patches a placeholder result, and continues without a tap.

**The context compacts itself.** Past 65% of the model's window, long tool outputs are
truncated first, then the oldest turns are dropped, keeping the system prompt, the first
user message and the most recent exchanges.

### Install

Grab the APK from [**Releases**](https://github.com/YSCTG/ArsNova-Agens/releases/latest), install
it, paste a DeepSeek API key. The setup screen walks through five permissions and shows what
each one unlocks.

> Android 8.0+ (API 26), arm64-v8a. No root, no PC, no companion app.

Inside the app, the drawer has "check for updates": it reads the GitHub Releases API, shows
the notes, downloads the APK through a mirror if `github.com` is unreachable, and hands it to
the system installer.

### Build

No Gradle, no AndroidX. The APK is assembled by hand:

```
aapt2 compile -> aapt2 link -> javac -> d8 -> zipalign -> apksigner
```

```powershell
. .\tools\env.ps1      # points at your JDK and Android SDK build-tools
.\build-apk.ps1        # produces ArsNovaAgens.apk
```

Three external pieces, two of them in the repo:

| File | Size | Purpose |
|---|---|---|
| `android/assets/tools.zip` | 65 MB | Termux aarch64 binaries: git, gh, curl, jq, node, less |
| `android/assets/py_stdlib.zip` | 4.8 MB | CPython 3.14 standard library *(in repo)* |
| `android/native/arm64-v8a/libpython3.14.so` | 5.7 MB | CPython interpreter *(in repo)* |

`tools.zip` has to be assembled from Termux packages into `bin/`, `lib/`, `libexec/`,
`share/`, `etc/`. Without it the app still runs — the terminal simply has no git or node.

The interpreter ships as `lib*.so` on purpose: from `targetSdk 29` upward Android refuses to
`execve` anything inside the app data directory. `nativeLibraryDir` is the only private path
that is still executable.

### Architecture

```
android/src/com/arsnova/agens/
  Agent.java           tool table, agent loop, guards, steering, compaction
  DeepSeekClient.java  SSE streaming, reasoning effort, usage accounting
  MainActivity.java    transcript: interleaved text, tool chips, file cards
  Browser.java         WebView automation: open, text, js, click, type, enter
  BrowserActivity.java bottom-sheet browser panel
  UiAgentService.java  accessibility service: node dump, gesture dispatch
  Screen.java          MediaProjection frame capture
  Shell.java           subprocess runner with timeout and kill support
  Python.java          CPython bridge with a per-invocation environment
  Office.java          docx / xlsx / pptx / pdf writers (no third-party libraries)
  Media.java           wav / m4a / mp4 through MediaCodec and MediaMuxer
  FileProviderX.java   minimal ContentProvider so other apps can open our files
  Updater.java         GitHub releases, mirror fallback, installer handoff
  Team.java            sub-agents, inbox delivery, interruption
  TeamBoard.java       shared task board with revision locking
  Plugin.java          .anp loader
  Mcp.java             Model Context Protocol client
  Policy.java          capability tiers, decisions, hash-chained audit log
  History.java         orphan-tool repair, context compaction
  SelfCheck.java       12 on-device assertions
  Session.java         append-only jsonl transcripts plus index
```

### Everything is a plugin

The host is a shell. Behaviour lives in packages.

```
android/src/com/arsnova/agens/Pkg*.java   26 packages, each its own dex
  PkgShell   shell + background jobs      PkgWeb     search, fetch, render
  PkgFs      read/write/glob/grep         PkgOffice  docx/xlsx/pptx/pdf
  PkgAgent   sub-agents                   PkgRelay   phone ↔ PC bridge
  ...
```

Every package is compiled to its own dex and loaded through its own
`DexClassLoader`; the host reaches them only through bridges. A package declares what it
contributes — tools, settings sections, sidebar rows, prompt fragments, skills — and the
host renders whatever it is handed. Adding a capability means adding a package, not editing
the shell.

What deliberately stays in the host: the agent loop, the policy gate, and the rendering
primitives. Those are the fail-safe surface; a plugin must not be able to widen its own
authority.

### Ecosystem compatibility

Three plugin ecosystems load in the same place:

| Ecosystem | What loads | How |
|---|---|---|
| **Our own** | `.anp` packages (manifest + tools + UI) | native loader, hash-based script consent |
| **Claude Code / Codex / DSH** | npm-format Cordis plugins, real ones from the registry | bundled Cordis runtime + esbuild: TS is stripped or bundled on device |
| **Market** | catalogue entries with hooks | hooks run as Python before each tool call |

A real third-party plugin — `@mem0/deepseek-plugin` with `mem0ai` as a dependency — installs
and registers its two tools on the phone. CJS dependencies are bundled by esbuild with a
`createRequire` banner, TS runs through the node strip-types flag, and a missing
`@deepseek-ai/cordis` is provided from the bundled runtime.

### What is gated, and what is not

Inside the active workspace, shell and file access run **without asking**. That is
deliberate: a task that stops every few steps to confirm is a task nobody runs.

The gates sit on the boundary instead:

| Boundary | Example | Behaviour |
|---|---|---|
| Outside the workspace | reading `/sdcard/DCIM`, writing system paths | refused, silently |
| Irreversible actions | `rm -rf`, format, uninstall, system settings | confirm once per command family per task — and not at all when your own message already asked for it |
| Executing someone else's code | installing a plugin, running a hook | consented when the plugin is enabled |
| Leaving the machine | uploading data | confirm |

Grants are scoped: a confirmation offers *once*, *this task* (same directory or same host,
8 hours), or *deny*. Repeat work in the same place stops asking — that is what makes the
gate survivable inside a real task.

| Leaving the machine | uploading data | confirm |

Three modes, pick one:

- **Approval** — anything that needs authorization asks first. Safest, and the noisiest.
- **Normal** (default) — only dangerous actions ask: installing or running someone else's code,
  uploads, app install/uninstall, system settings.
- **Automation** — only extreme actions ask (install/run foreign code, uninstall, system
  settings). Choosing it shows the risk list first.

What no mode turns off: workspace path containment, archive path checks, unregistered-tool
denial, plugin execution consent. Those are code, not prompts — a mode changes what you are
asked, not what is enforced.

| Leaving the machine | uploading data | confirm |

Background jobs go through the same gate as foreground commands: `job_start` used to skip
the dangerous-command check, and that hole is closed.

### The PC bridge

`pc-bridge/arsnova-node.mjs` is a single file your computer runs. It connects **outbound**
to a public relay, so neither side needs a public IP, a VPN, or a port forward. The phone
talks to it through the same relay, end-to-end encrypted (AES-256-GCM, key exchanged in the
pairing string). Tools: `pc_ping`, `pc_run` (shell or any agent), `pc_task`, `pc_files`,
`pc_handoff`, `pc_git`, `pc_setup`.

### Known limitations

- **No `pip`, no `ffmpeg`, no `apt`.** The bundled CPython is standard library only, and the
  toolchain is a fixed set. If you need arbitrary Linux packages, the runtime-in-a-box
  approach is the right one.
- **WebView cannot use a per-app proxy.** Android exposes no public API for it.
- **Screen capture needs consent per process.** Android 10+ has no persistent grant.
- **`uiautomator dump` from inside an app is blocked on some OEM ROMs** (Huawei among them),
  so UI reading goes through the accessibility service.
- **The accessibility toggle may need a physical gesture** on EMUI ("hold volume up and down
  for two seconds"). No app can bypass that; it is a system anti-fraud gate.
- **Early software.** There are no users yet, no telemetry, and no test suite beyond the
  on-device self check. Treat it accordingly.

### Update integrity

Every build writes a SHA-256 of the APK into `update.json` and emits `SHA256SUMS`.
The updater checks it after downloading **and** when reusing a cached file. A mismatch
deletes the package and refuses to install. No hash in the manifest means no install unless
you opt in to unverified updates in settings — Android's installer only blocks a *different
signature*, so a re-signed package would otherwise pass.

### License

**PolyForm Noncommercial 1.0.0** — see [LICENSE](LICENSE).

Free to download, use, modify and share for **noncommercial** purposes.
Commercial use requires a separate license; open an issue to ask.
Third-party components keep their own licenses — see [NOTICE.md](NOTICE.md).

Releases up to **v34.7** were MIT and stay MIT for anyone who already has them
([LICENSE-MIT-1.0.md](LICENSE-MIT-1.0.md)). A license change is not retroactive.

---

## 中文

**一个跑在手机上的 agent，不是一个聊天窗口。**

用 Java 从零为 Android 重写的 DeepSeek agent harness。一个 API key，不需要 root，
不需要电脑，不在手机里塞 Linux。76 MB，330 毫秒就能开始干活。

它能读屏幕、替你点、跑 shell 和 Python、开一个真正的浏览器、生成本地 Office 与媒体文件，
还能把活派给一队子智能体。

### 最近改了什么

15–16 这两个版本，从"能生成文档"走到了"能看、能改自己的产出"：

- **Office 有了设计层**：五套风格预设、封面、块级排版、表头底色、页脚页码——先 PDF，再 docx 和 pptx。
- **`office_preview`** 把 PDF 或幻灯片渲染成图交给模型，于是排版工作成了闭环（生成 → 看 → 调），而不是猜。
- **幻灯片能放图片**：统一转 PNG，走包内的关系与媒体部件。
- **后台任务**和**待办清单**：长活不再占着对话。
- **MCP 支持 stdio**，和原有的 HTTP 客户端并存。
- **文件卡片加了筛选**：只挂真正的成品，脚本、JSON、日志、`probe*/pv_*/preview-*` 一律不挂。

顺带挖出并修掉三个真 bug：PDF 写入器"报成功却写 0 字节"、`spec` 传成 JSON 字符串被静默忽略、
能力名写错导致工具静默消失。每一个现在都有断言或日志兜着。

### 它到底能做什么

| 能力 | 实现方式 |
|---|---|
| 读任意 App 的界面 | 无障碍服务 —— `ui_dump` 返回带文字和坐标的节点 |
| 点按、滑动、输入 | 无障碍手势 —— `ui_tap` |
| 看见屏幕 | MediaProjection 截图，作为图片交给模型 |
| 访问任意文件 | 传统存储权限；工作区就是整台手机，不是一个沙盒目录 |
| Shell | 内置 Termux aarch64 二进制：`git`、`gh`、`curl`、`jq`、`node`、`less` |
| Python | 内置 CPython 3.14 标准库，不联网也能跑 |
| 浏览器 | 五个工具驱动真实 WebView：打开、读正文、执行 JS、点击、输入 |
| Office | `docx`、`xlsx`、`pptx`、`pdf`，手写 OOXML + `PdfDocument` 本地生成 |
| 媒体 | `wav`、`m4a`(AAC)、`mp4`(H.264)，走平台硬件编码器，不用 ffmpeg |
| 并行 | `subagent`、`loop`，以及共享任务板的团队 |
| 技能 | 内置 29 个流程，按需加载 |
| 插件 | `.anp` 包，加工具不用重新编译 |
| MCP | HTTP 传输的 Model Context Protocol 客户端 |
| 定时 | 前台服务里的周期任务 |
| 工作区 | 手机上任意目录，各自独立的对话历史 |

一共 48 个工具。工具表按会话冻结：开关插件只影响新会话，跑着的任务不会中途丢工具。

### 为什么不干脆塞一个 Linux 运行时

最省事的路是塞一个兼容层里的 Ubuntu，跑 Node，把桌面版原样搬上去。这样能继承整个生态，
代价是约 1 GB、一层系统调用翻译、三条构建链。

这个项目走了另一条：把循环原生重写。

| | 塞运行时 | ArsNova Agens |
|---|---|---|
| 安装体积 | APK + 约 1 GB | **共 76 MB** |
| 冷启动 | 要先拉起 Linux 环境 | **321–424 ms**（实测） |
| 空闲内存 | 未公开 | **74 MB PSS**（实测） |
| 工具开销 | 每次调用穿过兼容层 | 直接 `fork/exec` 原生二进制 |
| 构建 | Flutter + Node + JDK + SDK/NDK | `aapt2 + javac + d8 + apksigner` |
| 许可 | AGPL-3.0 | **PolyForm Noncommercial（非商用）** |
| 生态广度 | `apt install` 能装的都能用 | 固定 48 个工具（+ MCP 扩展）|

两条路都成立。这笔交易是"用广度换重量"，这个项目选了重量。

### 数字，不是说法

在 HUAWEI ADA-AL10U（Android 12，arm64）上测得，版本 14.1：

| 指标 | 数值 |
|---|---|
| 冷启动（`am start -W`） | **321 / 330 / 424 ms** |
| 空闲 PSS | **74 MB** |
| APK | **76 MB**（其中 65 MB 是内置工具链） |
| 端上自检 | **19/19，约 250 ms** |
| 上下文压缩 | `1,200,463 → 61,223 字符` |

`dev_selfcheck` 是个工具，不是电脑上跑的脚本。它会真的生成 docx / xlsx / pptx / pdf /
wav / m4a / mp4，然后校验结构：zip 条目存在且非空、xlsx 里确实写了公式、PDF 头是 `%PDF`、
WAV 头按小端读出 44100、m4a 和 mp4 第 4 字节是 `ftyp`。另外还跑一遍会话写读往返、
把一条孤儿 `tool` 消息喂进修复路径、以及把一百二十万字符的历史压一遍。

### 几个值得知道的行为

**工具之间会说话。** 每一步之前给一行说明，结尾直接给结论，不复述过程。

**跑着的时候可以插话。** 在输入框打字，发送键会变成 `↪`，消息在下一个安全点注入
（当前工具返回之后、下一次模型请求之前），不打断正在做的事。

**三道闸，各管一种病。** 同一工具同一参数连续四次、工具结果连续五次完全相同、
单轮花掉 $0.15 —— 任意一条触发都会停下并说明原因。最后还有 80 轮往返的硬上限。

**被打断的回合会自己接上。** 进程中途死掉，下次启动会发现悬空的工具调用，补一条占位结果，
然后继续，不用你点任何东西。

**上下文会自己压缩。** 超过模型窗口 65% 时，先截断超长工具输出，再丢最老的回合，
保留 system、第一条用户消息和最近的若干条。

### 安装

从 [**Releases**](https://github.com/YSCTG/ArsNova-Agens/releases/latest) 下载 APK，装上，
填一个 DeepSeek API key。设置页会带你过五个权限，并说明每个开了能干什么。

> Android 8.0+（API 26），arm64-v8a。不需要 root，不需要电脑，没有配套软件。

应用内抽屉里有「检查更新」：读 GitHub Releases、显示更新说明、`github.com` 不通时自动
换镜像下载，然后交给系统安装器。

### 构建

没有 Gradle，没有 AndroidX。APK 是手拼的：

```
aapt2 compile -> aapt2 link -> javac -> d8 -> zipalign -> apksigner
```

```powershell
. .\tools\env.ps1      # 指向你的 JDK 和 Android SDK build-tools
.\build-apk.ps1        # 产出 ArsNovaAgens.apk
```

三个外部件，其中两个在仓库里：

| 文件 | 大小 | 用途 |
|---|---|---|
| `android/assets/tools.zip` | 65 MB | Termux aarch64 二进制：git、gh、curl、jq、node、less |
| `android/assets/py_stdlib.zip` | 4.8 MB | CPython 3.14 标准库（**在仓库里**） |
| `android/native/arm64-v8a/libpython3.14.so` | 5.7 MB | CPython 解释器（**在仓库里**） |

`tools.zip` 需要自己从 Termux 包组装到 `bin/`、`lib/`、`libexec/`、`share/`、`etc/`。
缺了它 App 照样能跑，只是终端里没有 git 和 node。

解释器之所以是 `lib*.so`：从 `targetSdk 29` 起，Android 不允许 `execve` App 数据目录里的
任何东西。`nativeLibraryDir` 是唯一还允许执行的私有路径。

### 一切皆插件

宿主只是一层壳。行为住在包里。

```
android/src/com/arsnova/agens/Pkg*.java   26 个包，各自一个 dex
  PkgShell   终端与后台任务      PkgWeb     搜索、抓取、渲染
  PkgFs      读写、glob、grep     PkgOffice  文档四件套
  PkgAgent   子智能体             PkgRelay   手机 ↔ 电脑协同
```

每个包编成独立 dex、用自己的 `DexClassLoader` 加载，宿主只通过桥和它们说话。包自己声明
贡献什么 —— 工具、设置节、侧栏行、提示词片段、技能 —— 宿主照着画。加一个能力就是加一个包，
不是改壳。

有意留在宿主里的三样：**Agent 循环**、**策略闸门**、**渲染原语**。那是 fail-safe 面，
插件不该有能力扩大自己的权限。

### 生态全兼容

三套插件生态装进同一个地方：

| 生态 | 装什么 | 怎么装 |
|---|---|---|
| **自己的** | `.anp` 包（清单 + 工具 + 界面） | 原生装载器，脚本按哈希取同意 |
| **Claude Code / Codex / DSH** | npm 格式的 Cordis 插件（真插件） | 内置 Cordis 运行时 + esbuild：TS 在端上剥类型或打包 |
| **市场** | 带钩子的目录条目 | 钩子以 Python 在每次工具调用前运行 |

真第三方插件 `@mem0/deepseek-plugin`（带 `mem0ai` 依赖）在手机上装成功并注册了它的两个工具：
CJS 依赖由 esbuild 打包并注入 `createRequire`，TS 走 node 的 strip-types，缺的
`@deepseek-ai/cordis` 由内置运行时提供。

### 什么会被拦，什么不会

在活动工作区里，跑命令和读写文件**不问你**。这是有意的：一个跑两步就要确认一次的任务，
没人会真的用。

闸门放在边界上：

| 边界 | 例子 | 行为 |
|---|---|---|
| 工作区之外 | 读 `/sdcard/DCIM`、写系统目录 | 直接拒绝（静默） |
| 不可回滚 | `rm -rf`、格式化、卸载、改系统设置 | 每个任务里同一类命令确认一次；你自己在要求里说了"删"，就一次都不问 |
| 执行别人的代码 | 装插件、跑钩子 | 开启插件时同意 |
| 离开本机 | 上传数据 | 确认 |

授权是带范围的：确认框给三个选项 —— *只这一次* / *本任务内*（同目录或同主机，8 小时）/ *拒绝*。
同一个地方反复干活只停一次，这是让闸门在真实任务里活得下去的关键。

| 离开本机 | 上传数据 | 确认 |

三档由你选：

- **审批模式** —— 需授权的操作都先问。最安全，也最打断。
- **常规模式**（默认）—— 只有危险操作才问：装/跑别人的代码、外发数据、装卸载应用、改系统设置。
- **自动模式** —— 只有极危才问（装/跑别人的代码、卸载、改系统设置）。选它之前先把风险列给你看。

**任何模式都关不掉的**：工作区路径包含检查、压缩包路径检查、未登记工具拒绝、插件执行同意。
那些是代码，不是提示 —— 模式改变的是"问你什么"，不是"执行什么"。

| 离开本机 | 上传数据 | 确认 |

后台任务和前台命令走同一套闸门：`job_start` 以前绕过了危险命令检查，这个洞已经堵上。

### 电脑协同

`pc-bridge/arsnova-node.mjs` 是电脑上跑的单文件。它**主动出站**连一个公共中继，所以两边都
不需要公网 IP、不需要 VPN、不需要端口映射。手机经同一个中继和它说话，端到端加密
（AES-256-GCM，密钥在配对串里传递）。

工具：`pc_ping`、`pc_run`（跑命令，或指挥电脑上的任意 Agent）、`pc_task`（长任务回头取结果）、
`pc_files`、`pc_handoff`（HANDOFF.md 任务接力）、`pc_git`、`pc_setup`。

### 已知限制

- **没有 `pip`、没有 `ffmpeg`、没有 `apt`。** 内置的 CPython 只有标准库，工具链是固定集合。
  需要任意 Linux 包的话，"塞运行时"那条路才是对的。
- **WebView 不能单独设代理。** Android 没有公开 API。
- **截屏每个进程都要授权一次。** Android 10+ 没有持久授权。
- **部分 OEM 屏蔽 App 内的 `uiautomator dump`**（华为就是），所以读界面走无障碍服务。
- **无障碍开关可能要实体按键确认**：EMUI 要求"按住音量上+下 2 秒"。没有任何 App 能绕过，
  那是系统防诈骗闸门。
- **早期软件。** 目前没有用户、没有埋点，除了端上自检也没有测试套件。请按这个前提使用。

### 更新包校验

每次构建都把 APK 的 SHA-256 写进 `update.json`，并生成 `SHA256SUMS`。
更新器在下载完成后、以及复用缓存时都会核对；不一致就删包并拒绝安装。
清单里没有哈希时默认不装（设置里可以打开"允许无校验更新"）——
Android 安装器只拦签名不同的包，同签名的替换它拦不住。

### 许可

**PolyForm Noncommercial 1.0.0** —— 见 [LICENSE](LICENSE)。

免费下载、使用、修改、分享，**但不能商用**。商用需要单独授权（开 issue 谈）。
随包分发的第三方组件按各自许可 —— 见 [NOTICE.md](NOTICE.md)。

v34.7 及更早的版本是 MIT，且对已经拿到的人**永远有效**
（[LICENSE-MIT-1.0.md](LICENSE-MIT-1.0.md)）。协议变更不追溯。

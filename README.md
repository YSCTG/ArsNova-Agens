# ArsNova Agens

> **官网 / 落地页：[ysctg.github.io/ArsNova-Agens](https://ysctg.github.io/ArsNova-Agens/)** —— 亮点、真机实拍、3:43 宣传片、可交互 3D 演示、路演 PDF 与下载。
>
> **文档：[docs/README.md](docs/README.md)** —— 产品、架构、插件与工具总览、安全模型、电脑协同、构建发布、二次开发。
>
> **接手的 agent 从这里开始：[AGENT-HANDOFF.md](AGENT-HANDOFF.md)** —— 环境事实、三条命令、硬不变量、症状速查表、当前状态。
>
> **更新记录：[CHANGELOG.md](CHANGELOG.md)** · **安全披露：[SECURITY.md](SECURITY.md)**



[![Download APK](https://img.shields.io/badge/download-APK-2ea44f?style=flat-square&logo=android&logoColor=white)](https://github.com/YSCTG/ArsNova-Agens/releases/latest)
![Android 8+](https://img.shields.io/badge/android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white)
![arm64](https://img.shields.io/badge/arch-arm64--v8a-555?style=flat-square)
![License](https://img.shields.io/badge/license-PolyForm%20Noncommercial-blue?style=flat-square)

**[English](#english) · [中文](#中文)**

<p align="center">
  <img src="docs/shots/main.png" width="240" alt="new session">
  <img src="docs/shots/settings.png" width="240" alt="settings, modes and permissions">
  <img src="docs/shots/vdisplay-confirm.png" width="240" alt="virtual display confirmation">
</p>

---

## English

**An agent that runs on your phone — not a chat box.**

A DeepSeek agent harness written from scratch in Java for Android. One API key, no root,
no PC, no bundled Linux. One ~190 MB APK, and everything runs on the phone itself.

It reads what is on the screen and taps for you, runs shell commands and Python, drives a
real browser, writes Office documents and media files, and can fan work out to a team of
sub-agents.

### What changed recently

**101.100 (2026-12-20)** — concurrency fixes (switching / resuming sessions), `goal_set` reaches the model every turn, scheduled tasks visible across sessions, market-plugin MCP scripts need consent, dangerous-command auto-approval matched per command family, atomic session index, and virtual-display robustness (self-heal after a helper crash, launch verification, 2 slots). See [CHANGELOG.md](CHANGELOG.md).

**101.99 (2026-12-20) — background virtual display + security hardening**

- **Background virtual display (`vdisplay_*`, 12 tools in their own dex package)**: while you keep
  using the main screen, the agent launches and drives apps on a hidden virtual display — dump the
  UI tree, screenshot, tap / type / gesture, then move the task back to your screen. Sensitive
  screens (FLAG_SECURE, banking / payment / password-manager apps, password fields) are refused
  and handed back to you automatically.
- **Security hardening**: `adb action=shell` now always asks (new `adb.shell` capability);
  high-risk capabilities are hard-denied in background sessions and scheduled (headless) runs;
  "allow for this task" grants are bound to the current session and matched on directory / host /
  slot boundaries; audit entries no longer store typed text or full shell commands; the helper
  binary is SHA-256 checked before launch; external `import_src` requires the instruction token;
  `.migrate` is no longer imported silently on startup.
- **PC bridge removed from the default build** (relay package, 7 `pc_*` tools, `arsnova://pair`
  deep link). It lives in `extras/pc-bridge/` if you really want it.

Full history: [CHANGELOG.md](CHANGELOG.md).

### What it actually does

| Capability | How |
|---|---|
| Read any app's UI | Accessibility service — `ui_dump` returns nodes with text and bounds |
| Tap, swipe, type into other apps | Accessibility gestures — `ui_tap` |
| See the screen | MediaProjection capture, sent to the model as a real image |
| Reach any file | Legacy storage access; the workspace is the phone, not a sandbox folder |
| Shell | Bundled Termux aarch64 binaries: `git`, `gh`, `curl`, `jq`, `node`, `less` |
| Python | Bundled CPython 3.14 with the standard library, no network needed |
| Web | Six browser tools driving a real WebView: open, read text, run JS, click, type, enter |
| Office | Native `docx`/`xlsx`/`pptx`/`pdf` with a design layer: nine style presets (report, editorial, swiss, magazine, minimal, warm, tech, ink, bold), cover pages, tables, page numbers, and **embedded images in slides**. `office_preview` renders a PDF page or a deck back to an image so the model can look at its own layout |
| Media | `wav`, `m4a` (AAC), `mp4` (H.264) through the platform's hardware codecs — no ffmpeg |
| Parallel work | `subagent`, `loop`, and a team with a shared, revision-locked task board |
| Skills | 33 built-in skills (12 active in the default catalog), loaded on demand |
| Plugins | `.anp` packages that add tools without a rebuild |
| MCP | Model Context Protocol servers over **HTTP and stdio** (local process, newline JSON-RPC) |
| Background jobs | `job_start` / `job_output` / `job_list` / `job_kill` — long commands run off the turn |
| Plan and track | `todo` keeps a per-session checklist (`pending`/`doing`/`done`) that survives a process kill |
| Schedules | Recurring tasks in a foreground service |
| Workspaces | Any folder on the phone, each with its own conversation history |
| Background virtual display | `vdisplay_*` (12 tools; opt-in — needs the built-in Android shell or root): the agent launches and drives apps on a hidden display while you keep using the main screen. Sensitive screens are refused and handed back |

113 tools in total. The tool list is frozen per session on purpose: toggling a plugin affects
new sessions only, so a running task never loses a tool mid-flight.

### Why not just bundle a Linux runtime

The obvious shortcut is to ship a Linux userland in a compatibility layer, run Node, and
execute the desktop agent unchanged. That buys full ecosystem compatibility — and costs a
syscall translation layer plus an APK that carries a whole Linux environment.

This project takes the other road: rewrite the loop natively in Java/Android.

| | Typical Linux-in-APK route | ArsNova Agens |
|---|---|---|
| Install size | APK + a bundled Linux userland (e.g. dsh-Go embeds Ubuntu: ~195 MB APK) | **~190 MB APK** (includes the LibreOffice engine and toolchains — comparable size) |
| Cold start | must boot a Linux environment first | **321–424 ms** (measured) |
| Idle memory | varies by runtime | **74 MB PSS** (measured) |
| Tool overhead | every call crosses the compatibility layer | direct `fork/exec` of a native binary |
| Build | depends on the runtime (see each project) | `aapt2 + javac + d8 + apksigner` |
| License | varies by project (e.g. dsh-Go / Mika / Operit / Pinky differ) | **PolyForm Noncommercial (非商用)** |
| Ecosystem reach | runs anything you can `apt install` | fixed set of 113 tools (+ MCP / plugins) |

Both are legitimate. The trade is breadth for weight, and this project chose weight.

### Measured, not claimed

Run on a HUAWEI ADA-AL10U (Android 12, arm64). Cold start and idle PSS are from the 14.1
measurement point; APK size is from the v101.100 build; the on-device self check runs on
every release:

| Metric | Value |
|---|---|
| Cold start (`am start -W`) | **321 / 330 / 424 ms** |
| PSS at idle | **74 MB** |
| APK size | **~190 MB** (v101.100: 189.7 MiB — bundled toolchain + LibreOffice engine) |
| On-device self check | **29 check items, all pass in about 250 ms** |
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

**Two loop guards, plus a turn cap.** The same tool and arguments four times in a row, or
five identical tool results in a row — either stops the run and says why. Behind them sits
a model round-trip cap: 60 by default with the `loop` package (`max_turns` setting), and a
hard ceiling of 400 when that package is off. Cost is metered and shown per turn; it is not
auto-capped — pick a cheaper model or set your provider's own quota if you want a hard budget.

**Interrupted turns resume themselves.** If the process dies mid-task, the next launch
notices the dangling tool call, patches a placeholder result, and continues without a tap.

**The context compacts itself.** Past 65% of the effective budget (the `loop` package's
`compact_budget`, default 200k tokens, never above the model window), long tool outputs are
truncated first, then the oldest turns are dropped — keeping the system prompt, the first
user message and the most recent exchanges. The first user message is still kept after
repeated compactions.

### Install

Grab the APK from [**Releases**](https://github.com/YSCTG/ArsNova-Agens/releases/latest), install
it, paste a DeepSeek API key. The setup screen walks through the permission checklist (accessibility service,
all-files access, battery-optimisation exemption, notifications, screen capture,
install-unknown-apps and more) and shows what each one unlocks.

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
pwsh -NoProfile -File .\build-apk.ps1   # PowerShell 7 required; finds the toolchain via -Toolchain / DSHS_TOOLCHAIN / toolchain/ / JAVA_HOME+ANDROID_HOME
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
  SelfCheck.java       on-device self check (29 check items)
  Session.java         append-only jsonl transcripts plus index
```

### Everything is a plugin

The host is a shell. Behaviour lives in packages.

```
android/src/com/arsnova/agens/Pkg*.java   29 packages, each its own dex
  PkgShell   shell + background jobs      PkgWeb     search, fetch, render
  PkgFs      read/write/glob/grep         PkgOffice  docx/xlsx/pptx/pdf
  PkgAgent   sub-agents                   PkgGuard   policy modes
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
| Outside the workspace | reading `/sdcard/DCIM`, writing system paths | allowed as the app user (all-files access); the gates below are about actions, not folders |
| Irreversible actions | `rm -rf`, format, uninstall, system settings | confirm once per command family per task — and not at all when your own message already asked for it |
| Executing someone else's code | installing a plugin, running a hook | consented when the plugin is enabled |
| Leaving the machine | uploading data | confirm |

Grants are scoped: a confirmation offers *once*, *this task* (same directory or same host,
8 hours), or *deny*. Repeat work in the same place stops asking — that is what makes the
gate survivable inside a real task.


Three modes, pick one:

- **Approval** — anything that needs authorization asks first. Safest, and the noisiest.
- **Normal** (default) — only dangerous actions ask: installing or running someone else's code,
  uploads, app install/uninstall, system settings.
- **Automation** — only extreme actions ask (install/run foreign code, uninstall, system
  settings). Choosing it shows the risk list first.

What no mode turns off: workspace path containment, archive path checks, unregistered-tool
denial, plugin execution consent. Those are code, not prompts — a mode changes what you are
asked, not what is enforced.


Background jobs go through the same gate as foreground commands: `job_start` used to skip
the dangerous-command check, and that hole is closed.

### PC bridge (moved out of the default build)

The optional phone ↔ PC bridge (`relay` package + `pc-bridge/`) was moved out of the default
distribution on 2026-12-18 — the main line is the phone-only native runtime. Sources, protocol
docs and self-test live in [`extras/pc-bridge/`](extras/pc-bridge/README.md).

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
- **Early software.** No telemetry. Automated tests cover the policy / authorisation layer
  (`tools/test/run-tests.ps1`) plus an on-device self-check; everything else is verified by hand on a real phone.
- **Virtual display limits.** Verified end-to-end on Android 12 (HUAWEI): the display is not TRUSTED
  there (focus / IME can leak to the main screen); Android 13/14+ TRUSTED / OWN_FOCUS paths are not
  device-tested yet. After a phone reboot `adb tcpip 5555` has to be enabled again (or use wireless-debugging pairing).

### Update integrity

Builds only print the APK's SHA-256 and write `build/apk/SHA256SUMS`. The published
`update.json` / `SHA256SUMS` are updated solely by `tools/release.ps1`, after upload and a
check against the release's online digest. The updater checks the SHA-256 after downloading
**and** when reusing a cached file (the GitHub API's asset digest is used as a fallback); a
mismatch deletes the package and refuses to install. A manifest without a hash is not
installed — Android's installer only blocks a *different signature*, so a re-signed package
would otherwise pass. The download dialog's cancel button stops the download and nothing is installed.

### License

**PolyForm Noncommercial 1.0.0** — see [LICENSE](LICENSE).

Free to download, use, modify and share for **personal, noncommercial** purposes.
Using it for work at a company or for any commercial purpose requires a separate
license — open an issue at https://github.com/YSCTG/ArsNova-Agens/issues to ask.
Third-party components keep their own licenses — see [NOTICE.md](NOTICE.md).

Releases up to **v34.7** were MIT and stay MIT for anyone who already has them
([LICENSE-MIT-1.0.md](LICENSE-MIT-1.0.md)). A license change is not retroactive.

---

## 中文

**一个跑在手机上的 agent，不是一个聊天窗口。**

用 Java 从零为 Android 重写的 DeepSeek agent harness。一个 API key，不需要 root，
不需要电脑，不在手机里塞 Linux。一个约 190 MB 的 APK，全部跑在手机上。

它能读屏幕、替你点、跑 shell 和 Python、开一个真正的浏览器、生成本地 Office 与媒体文件，
还能把活派给一队子智能体。

### 最近改了什么

**101.100（2026-12-20）** —— 切会话 / 自动续跑并发修复、`goal_set` 每轮带到模型眼前、定时任务跨会话可见、市场插件 MCP 脚本需同意、危险命令免确认按命令族匹配、会话索引原子写入，以及虚拟屏健壮性（helper 被杀后自愈、启动落屏校验、2 个会话槽）。详见 [CHANGELOG.md](CHANGELOG.md)。

**101.99（2026-12-20）—— 后台虚拟屏 + 安全收口**

- **后台虚拟屏（`vdisplay_*`，12 个工具，独立 dex 包）**：你照常用主屏，Agent 在隐藏的虚拟屏上启动并操作别的 App——
  读界面树、截图、点按 / 输入 / 手势，做完还能把任务迁回你的屏幕。敏感界面（FLAG_SECURE、支付 / 银行 /
  密码管理器、密码输入框）会被拒绝并自动交还给你。
- **安全收口**：`adb action=shell` 三档都确认（新能力 `adb.shell`）；极危能力在后台会话与定时任务里硬拒；
  「本任务内都允许」绑定当前会话并按目录 / 主机 / 会话槽边界匹配；审计不再落输入的文字与完整 shell 命令；
  helper 启动前做 SHA-256 校验；外部 `import_src` 需要指令令牌；`.migrate` 不再冷启动自动导入。
- **电脑协同移出默认发行版**（relay 包、7 个 `pc_*` 工具、`arsnova://pair` 深链），需要的话在 `extras/pc-bridge/`。

完整历史见 [CHANGELOG.md](CHANGELOG.md)。

### 它到底能做什么

| 能力 | 实现方式 |
|---|---|
| 读任意 App 的界面 | 无障碍服务 —— `ui_dump` 返回带文字和坐标的节点 |
| 点按、滑动、输入 | 无障碍手势 —— `ui_tap` |
| 看见屏幕 | MediaProjection 截图，作为图片交给模型 |
| 访问任意文件 | 传统存储权限；工作区就是整台手机，不是一个沙盒目录 |
| Shell | 内置 Termux aarch64 二进制：`git`、`gh`、`curl`、`jq`、`node`、`less` |
| Python | 内置 CPython 3.14 标准库，不联网也能跑 |
| 浏览器 | 六个工具驱动真实 WebView：打开、读正文、执行 JS、点击、输入、回车 |
| Office | `docx`、`xlsx`、`pptx`、`pdf`，手写 OOXML + `PdfDocument` 本地生成；9 套设计预设（report / editorial / swiss / magazine / minimal / warm / tech / ink / bold）|
| 媒体 | `wav`、`m4a`(AAC)、`mp4`(H.264)，走平台硬件编码器，不用 ffmpeg |
| 并行 | `subagent`、`loop`，以及共享任务板的团队 |
| 技能 | 内置 33 个技能（默认常驻目录 12 个），按需加载 |
| 插件 | `.anp` 包，加工具不用重新编译 |
| MCP | Model Context Protocol 客户端：HTTP 与 stdio 双传输 |
| 定时 | 前台服务里的周期任务 |
| 工作区 | 手机上任意目录，各自独立的对话历史 |
| 后台虚拟屏 | `vdisplay_*`（12 个工具，需开启内置 Android shell 或 root）：主屏照常用，Agent 在隐藏的虚拟屏上启动并操作别的 App；敏感界面拒绝操作并自动交还主屏 |

一共 113 个工具（29 个 dex 能力包、28 个能力）。工具表按会话冻结：开关插件只影响新会话，跑着的任务不会中途丢工具。

### 为什么不干脆塞一个 Linux 运行时

最省事的路是塞一个兼容层里的 Linux 用户态，跑 Node，把桌面版原样搬上去。这样能继承整个生态，
代价是一层系统调用翻译，以及一个背着整套 Linux 环境的 APK。

这个项目走了另一条：用 Java/Android 把循环原生重写。

| | 常见的「APK 里塞 Linux」路线 | ArsNova Agens |
|---|---|---|
| 安装体积 | APK + 内置 Linux 用户态（例：dsh-Go 内嵌 Ubuntu，APK 约 195 MB） | **约 190 MB APK**（含 LibreOffice 引擎与工具链 —— 体积相当） |
| 冷启动 | 要先拉起 Linux 环境 | **321–424 ms**（实测） |
| 空闲内存 | 因运行时而异 | **74 MB PSS**（实测） |
| 工具开销 | 每次调用穿过兼容层 | 直接 `fork/exec` 原生二进制 |
| 构建 | 取决于各项目的运行时 | `aapt2 + javac + d8 + apksigner` |
| 许可 | 各家不同（dsh-Go / Mika / Operit / Pinky 各不相同） | **PolyForm Noncommercial（非商用）** |

逐竞品的对比与数据来源见 `docs/价值与竞品分析-2026-12-18.md`。
| 生态广度 | `apt install` 能装的都能用 | 固定 113 个工具（+ MCP 扩展）|

两条路都成立。这笔交易是"用广度换重量"，这个项目选了重量。

### 数字，不是说法

在 HUAWEI ADA-AL10U（Android 12，arm64）上测得（冷启动 / PSS 为 14.1 测点；APK 体积为 v101.100 构建）：

| 指标 | 数值 |
|---|---|
| 冷启动（`am start -W`） | **321 / 330 / 424 ms** |
| 空闲 PSS | **74 MB** |
| APK | **约 190 MB**（v101.100：189.7 MiB；内置工具链 + LibreOffice 引擎） |
| 端上自检 | **29 项检查全部通过，约 250 ms** |
| 上下文压缩 | `1,200,463 → 61,223 字符` |

`dev_selfcheck` 是个工具，不是电脑上跑的脚本。它会真的生成 docx / xlsx / pptx / pdf /
wav / m4a / mp4，然后校验结构：zip 条目存在且非空、xlsx 里确实写了公式、PDF 头是 `%PDF`、
WAV 头按小端读出 44100、m4a 和 mp4 第 4 字节是 `ftyp`。另外还跑一遍会话写读往返、
把一条孤儿 `tool` 消息喂进修复路径、以及把一百二十万字符的历史压一遍。

### 几个值得知道的行为

**工具之间会说话。** 每一步之前给一行说明，结尾直接给结论，不复述过程。

**跑着的时候可以插话。** 在输入框打字，发送键会变成 `↪`，消息在下一个安全点注入
（当前工具返回之后、下一次模型请求之前），不打断正在做的事。

**两道循环闸 + 轮次上限，各管一种病。** 同一工具同一参数连续四次、工具结果连续五次完全相同 ——
任意一条触发都会停下并说明原因。后面还有模型往返轮次上限：默认开 `loop` 包时 60 轮（`max_turns` 可配），
关掉时硬上限 400。花费按轮计量并展示，**不设自动熔断** —— 想硬控预算就选便宜的模型，或在服务商那边设额度。

**被打断的回合会自己接上。** 进程中途死掉，下次启动会发现悬空的工具调用，补一条占位结果，
然后继续，不用你点任何东西。

**上下文会自己压缩。** 超过有效预算的 65%（`loop` 包的 `compact_budget`，默认 200k token，不超过模型窗口）时，
先截断超长工具输出，再丢最老的回合，保留 system、第一条用户消息和最近的若干条；多次压缩后第一条用户消息仍在。

### 安装

从 [**Releases**](https://github.com/YSCTG/ArsNova-Agens/releases/latest) 下载 APK，装上，
填一个 DeepSeek API key。设置页的环境与权限清单会逐项列出（无障碍服务、所有文件访问、电池优化白名单、通知、截屏授权、安装未知应用…），并说明每个开了能干什么。

> Android 8.0+（API 26），arm64-v8a。不需要 root，不需要电脑，没有配套软件。

应用内抽屉里有「检查更新」：读 GitHub Releases、显示更新说明、`github.com` 不通时自动
换镜像下载，然后交给系统安装器。

### 构建

没有 Gradle，没有 AndroidX。APK 是手拼的：

```
aapt2 compile -> aapt2 link -> javac -> d8 -> zipalign -> apksigner
```

```powershell
pwsh -NoProfile -File .\build-apk.ps1   # 需要 PowerShell 7；工具链按 -Toolchain / DSHS_TOOLCHAIN / toolchain/ / JAVA_HOME+ANDROID_HOME 自动找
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
android/src/com/arsnova/agens/Pkg*.java   29 个包，各自一个 dex
  PkgShell   终端与后台任务      PkgWeb     搜索、抓取、渲染
  PkgFs      读写、glob、grep     PkgOffice  文档四件套
  PkgAgent   子智能体             PkgGuard   权限模式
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
| 工作区之外 | 读 `/sdcard/DCIM`、写系统目录 | 以 app 身份可访问（全文件访问权限）；闸门管的是动作而不是目录 |
| 不可回滚 | `rm -rf`、格式化、卸载、改系统设置 | 每个任务里同一类命令确认一次；你自己在要求里说了"删"，就一次都不问 |
| 执行别人的代码 | 装插件、跑钩子 | 开启插件时同意 |
| 离开本机 | 上传数据 | 确认 |

授权是带范围的：确认框给三个选项 —— *只这一次* / *本任务内*（同目录或同主机，8 小时）/ *拒绝*。
同一个地方反复干活只停一次，这是让闸门在真实任务里活得下去的关键。


三档由你选：

- **审批模式** —— 需授权的操作都先问。最安全，也最打断。
- **常规模式**（默认）—— 只有危险操作才问：装/跑别人的代码、外发数据、装卸载应用、改系统设置。
- **自动模式** —— 只有极危才问（装/跑别人的代码、卸载、改系统设置）。选它之前先把风险列给你看。

**任何模式都关不掉的**：压缩包路径检查（Zip Slip）、未登记工具拒绝、插件执行同意、策略闸门与审计链。
那些是代码，不是提示 —— 模式改变的是"问你什么"，不是"执行什么"。


后台任务和前台命令走同一套闸门：`job_start` 以前绕过了危险命令检查，这个洞已经堵上。

### 电脑协同（已移出默认发行版）

可选的手机 ↔ 电脑协同（`relay` 能力包 + `pc-bridge/`）已于 2026-12-18 移出默认发行版——
主线收窄为"只有手机"的原生运行时。源码、协议文档与自检在 [`extras/pc-bridge/`](extras/pc-bridge/README.md)。

### 已知限制

- **没有 `pip`、没有 `ffmpeg`、没有 `apt`。** 内置的 CPython 只有标准库，工具链是固定集合。
  需要任意 Linux 包的话，"塞运行时"那条路才是对的。
- **WebView 不能单独设代理。** Android 没有公开 API。
- **截屏每个进程都要授权一次。** Android 10+ 没有持久授权。
- **部分 OEM 屏蔽 App 内的 `uiautomator dump`**（华为就是），所以读界面走无障碍服务。
- **无障碍开关可能要实体按键确认**：EMUI 要求"按住音量上+下 2 秒"。没有任何 App 能绕过，
  那是系统防诈骗闸门。
- **早期软件。** 没有埋点；自动化测试覆盖策略 / 授权层（`tools/test/run-tests.ps1`）和端上自检，其余靠真机手测。
- **虚拟屏的边界。** 在 Android 12（华为）上端到端验过：那块屏不是 TRUSTED（焦点 / 输入法可能影响主屏）；
  Android 13/14+ 的 TRUSTED / OWN_FOCUS 路径还没上真机。手机重启后要重新执行一次 `adb tcpip 5555`（或无线调试配对）。

### 更新包校验

构建只打印 APK 的 SHA-256 并写 `build/apk/SHA256SUMS`；仓库里的 `update.json` / `SHA256SUMS`
只由 `tools/release.ps1` 在上传并核对线上摘要后回写。更新器在下载完成后、以及复用缓存时都会核对
（清单缺哈希时回退用 GitHub API 的 asset digest）；不一致就删包并拒绝安装。清单里没有哈希时默认不装——
Android 安装器只拦签名不同的包，同签名的替换它拦不住。下载对话框的「取消」会真正停掉下载且不安装。

### 许可

**PolyForm Noncommercial 1.0.0** —— 见 [LICENSE](LICENSE)。

个人非商业用途可免费下载、使用、修改、分享；**不能在未获授权的情况下用于公司工作或任何商业用途**（PolyForm Noncommercial 1.0.0）。公司 / 商业授权请到 https://github.com/YSCTG/ArsNova-Agens/issues 开 issue 联系。
随包分发的第三方组件按各自许可 —— 见 [NOTICE.md](NOTICE.md)。

v34.7 及更早的版本是 MIT，且对已经拿到的人**永远有效**
（[LICENSE-MIT-1.0.md](LICENSE-MIT-1.0.md)）。协议变更不追溯。

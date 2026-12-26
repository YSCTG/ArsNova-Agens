# Changelog

面向用户的变更记录。版本号沿用 `101.x` 序列；每次发版的更新说明在
[GitHub Releases](https://github.com/YSCTG/ArsNova-Agens/releases)，
`update.json` 里的 `notes` 取对应发版说明的第一行。

格式参考 [Keep a Changelog](https://keepachangelog.com/)；日期为发版日期（UTC+8）。

## [Unreleased]

### Security（2026-12-26 总检查报告 · 安全 High H-1 / H-2 / H-3 修复）

- **H-1 `adb action=install` 命令注入 + 绕过 `adb.shell` 确认**：`AdbCli.install` 不再把路径拼进
  `adb shell` 的 `cp -f "<path>" …`，改用 argv 的 `adb push`（路径再过白名单：绝对路径、无控制字符与
  shell 元字符）；新增 `adb action=uninstall`（包名白名单，`pm uninstall`）；`adb` 工具的
  `install` / `uninstall` / `import_key`、`app_run`、`apk_install` 分别归入 `pkg.install` /
  `pkg.uninstall` / `adb.shell`（三档 CONFIRM + 后台硬拒），`pkg.install` / `pkg.uninstall` 从恒不可用的
  ADB 档改挂 APP 档（真正的门槛是 `AdbCli.enabled`）；删除零引用的 `sys.settings` / `sys.input`；
  `ApkBuilder.runApp` 对 manifest 里的包名 / 入口名过白名单后才拼进 adb 命令。
- **H-2 无人值守定时任务绕过危险命令确认**：`Agent.kernelCtx.confirm` 只在 `listener.foreground()` 为真的
  交互会话里认「用户原话 / 本任务内已批准」两条免问理由——定时任务（Headless）与后台会话直接问 listener
  （Headless 恒拒绝）；`lastUserText` 只在前台会话里记录用户输入；`schedule_add` 从 `agent.spawn` 改为
  新能力 `schedule.add`（CONFIRM + 后台/无人值守硬拒）。
- **H-3 `plugin_dsh_probe` 绕过 `code.exec`**：探针会把工作区目录交给 `node host.mjs` import 并运行
  Cordis 插件代码，能力从 `shell` 改为 `code.exec`（三档 CONFIRM + 后台硬拒）。
- **自审加固（修复本身的边角）**：`AdbCli.install` 用 adb 退出码判断 push 成败（不再在输出里搜关键词），
  只收普通 `.apk` 文件，推送前后 `rm -rf` 暂存位；`Kernel.gateTarget` 给 `schedule.add` 显示 prompt + 频率、
  给 `import_key` / `app_run` 显示真实文件 / 工作区路径；`Run.dangerousCommand` 先去引号再匹配，并补齐
  `rm -rf -- /sdcard/…`、`rm -rf --no-preserve-root …`、`find /sdcard/… -delete` 形式。
- 测试：`PolicyVsTest` 50 → 126 条（新增 `ToolPolicy` 的 adb 动作→能力映射、路径 / 包名 / 组件名白名单、
  `schedule.add` / `pkg.*` 断言、具体工具能力声明的源码级哨兵（`plugin_dsh_probe` → `code.exec` 等）、
  `Run.dangerousCommand` 引号 / `--` / `find -delete` 用例、`ProcRegistry` 按线程取消、
  `AbTools.EXPECT_SHA256` 与 `abt.zip` 一致性）。

### Fixed（2026-12-26 总检查报告 · 其余 High H-4 ~ H-8）

- **H-4 `Shell.run / runIn` 超时失效、停止按钮杀不掉 `sh`**：统一到一个 `Shell.exec`——先登记进程
  （新 `ProcRegistry`，按发起线程索引），两个读线程持续排空 stdout / stderr，主线程 `waitFor(timeoutMs)`，
  超时 `destroyForcibly()`；`Agent.cancel` / `executeGuarded` 用 `Shell.killFor(工具线程)` 精确杀掉本会话
  子进程（看门狗超时也杀），并发会话互不误杀；`Python.run` / `Run.runProcess` 同样登记，可被停止键取消。
- **H-5 AbTools 下载工具链无哈希校验**：`AbTools` 硬编码 `abt.zip` 的 SHA-256 与精确大小，APK 自带资产、
  缓存包、下载包都必须命中校验才解压，删除第三方 `gh-proxy.org` 回退，解压加条目数 / 单条 / 总量上限；
  `build-apk.ps1` 加守卫（`abt.zip` 哈希必须等于 `AbTools.EXPECT_SHA256`）；`tools/fetch-lok.ps1`
  对 LibreOffice APK 加固定 SHA-256 / 大小校验（取自 F-Droid 官方索引）。
- **H-6 对外口径「单轮 $0.15 熔断 + 80 轮硬上限」不存在**：README 中英、落地页 FAQ 与其 JSON-LD 改为
  如实描述：两道循环闸（同调用 ×4 / 同结果 ×5）+ 轮次上限（`loop` 包默认 60，关掉时硬上限 400，可配）；
  花费按轮计量展示、不设自动熔断。
- **H-7 路演 PDF 缺页 / 分步帧重复**：`deck/tools/build_html.py` 的隐藏规则改为按帧限定
  （每个 build 帧 `data-build-id`，逗号分隔的每个选择器都加前缀；final 帧不再被隐藏），并加生成期断言；
  重渲 34 帧（10 对相邻帧哈希全部不同，`--check` 0 越界）→ 重建 PPTX（validate 通过）/ 24 页 PDF /
  预览图；更新落地页 web PDF 与 6 张缩略图、桌面副本；第 13 页真机图换成 v101.99 当前界面（主界面 /
  三档权限 / 虚拟屏确认框），「19/19」改为「全部通过」。
- **H-8 落地页「真机实拍」旧图**：移除 5 张 DSHS 原型旧图，换为真机 v101.99 实拍 3 张（主界面、
  三档权限设置、虚拟屏授权确认框），图注只写画面能证明的内容；README / 落地页自检「19/19」改为「全部通过」。

### Security（2026-12-26 总检查报告 · 安全 Medium）

- **导出的 MainActivity 调试入口无令牌**：`action=update / pdftest`、`screen=settings`、`edit_key` 全部
  统一走 `extAllowed`（`--es token <t>` 或设置里显式打开的「允许无令牌外部调用」），无令牌的显式 Intent
  只记 `ARNSEC` 日志并忽略；这些 extra 用完即 `removeExtra`，进程重建不重放。
- **vdisplay 敏感屏判定 fail-open**：helper `inspect` 在 `am` / `dumpsys` 超时或读不到窗口列表时返回
  `ok:false`（以前超时仍 `ok:true + secure=false`）；`PkgVScreen.sensitiveReason` 在 inspect 非 ok / 异常时
  fail-closed 返回「无法确认敏感状态」并走 `blocked()`；`vdisplay_screenshot` 截帧后再复核一次敏感状态。
- **Migrate 偏好黑名单漏掉同意 / 模式键**：导入 / 导出改为白名单（`MigratePolicy.importableKey`：
  `reasoning_effort` / `max_turns` / `jury_models`）；导入后清掉同意 / 信任键（`exec_ok_` / `market_ok_` /
  `uiplug_key_`），导入的插件显式停用（`plug_on_*` / `plugin_on_*` / `pkg_on_*` = false）并把 manifest
  `scope` 强制为 `lab`；`copyDir` 拒绝跟随符号链接逃出 `.migrate`；确认框说明来源标记可被伪造。
- **python / node / npm 无危险操作判定**：新增 `Run.dangerousCode`（python：os.system / subprocess /
  os.exec* / shutil.rmtree…；node/JS：child_process / execSync / rmSync / rimraf…）与 `Run.dangerousNpm`
  （install / ci / update / exec / run / test…）；`python` / `node`（含 file 脚本内容）/ `npm` /
  `workflow_script` 命中即走「危险命令（不可回滚）」确认 —— Headless 与后台会话必拒、自动模式照问。
- **自审加固（安全 Medium 的边角）**：调试入口加 `savedInstanceState == null` 防进程重建重放；helper `inspect` 对 `am stack` 解析为空 / 无 `Window #` 也 fail-closed，`blocked()` 不再对已失效会话说「会话保留」；Migrate 值清洗（`MigratePolicy.sanitizeValue`）、插件 id 取 manifest/市场清单、市场插件同样停用、`prefs.json` 坏了也跑完清理、符号链接环防护、**不导入 `key.txt`**、`Plugin.isOn/setOn` 统一 bare id（界面可重新启用）；危险代码确认改用「危险代码（不可回滚）」标题（不进 `dangerOk` 缓存、不按用户原话免问），模式覆盖 from-import / 别名 / `__import__` / `require('fs').rm` / 解构 rm，`dangerousNpm` 改为只读白名单（init/create/inst/t 等缩写一律确认），`sh` 内联 `node -e` / `python -c` 也算危险命令，node 同时给 file+code 时都扫、读不到 fail-closed、args 拒绝 `-` 选项；`交接.md` 的 pdftest 命令补令牌。
- 测试：`PolicyVsTest` 126 → 170 条；`Tests.run`（dev_selfcheck「单元测试」项）新增危险代码与迁移白名单 / 值清洗断言。

### Fixed（2026-12-26 总检查报告 · 其余 Medium）

- **并发 / 健壮性**：隐藏 WebView 在 `onStop` 释放后按需重建（`Browser.ensureView` + `onResume` 重新 `init`，`open/js` 统一用选中的 WebView）；`autoCompact` 的状态消息改为插在 system 之后（不再覆盖第一条用户消息），`History.compact` 的 firstUser 改显式标记，`SelfCheck` 加「首条用户消息保留」断言；`workflow_script` 每次调用独立 `cache/wf-<uuid>` 目录并在 finally 删除，`Python.run` 用唯一临时脚本；`LokEngine` 初始化加锁 + 三态（无 Activity 不再永久毒化，`HOST` 在 `onDestroy` 清空）；`job_kill` 真正销毁进程（状态「已终止」）；`PkgImport.read` 超时 `destroyForcibly` + 抛异常；`Run.runProcess` 超过 60000 字符后继续 drain 管道（不误判超时）；`PluginHooks.runText` 合并 stderr；`agentFor` 把 `new Agent`（同步 MCP 发现）移出 `agentPool` 锁。
- **更新器**：`latestFromApi` 解析 GitHub asset `digest` 填 `sha256`；下载循环检查 `cancelRequested`（取消即停、删半截文件、不进安装器）；`MANIFESTS` 去掉已死的两个代理换 `gh-proxy.org`；删掉指向不存在的「允许无校验更新」设置的提示。
- **构建 / 发布链**：`build-apk.ps1` 支持 `-Toolchain` / `DSHS_TOOLCHAIN` / `JAVA_HOME+ANDROID_HOME`、PowerShell 7 检查、缺 `tools.zip` / LibreOffice 引擎默认失败（`-AllowMissing` 放行）、`apksigner verify` 退出码与证书摘要读不出即 throw；`tools/release.ps1` 缺 apksigner/aapt2 时发版直接失败（`-AllowMissingTools` 才跳过）、拒绝缺 `liblo-native-code.so` / `assets/pkgdex` 的包；`tools/env.ps1` 改为可移植探测（去硬编码路径）；新增 `.github/workflows/ci.yml` + `tools/test/consistency-check.ps1`（脚本解析、版本位、AbTools URL、abt.zip 哈希）；`run-tests.ps1` 支持 `-AndroidJar`（含组合 classpath，供 CI 用桩 jar）；`e2e.ps1` / `install.ps1` 更新为 `ArsNovaAgens.apk` / `com.arsnova.agens`；`docs/验证报告.md` 标历史；`AGENT-HANDOFF.md` 去掉真机序列号与本机路径。
- **子智能体 / 市场工具**：`subTools().call` 走 `executeGuarded`（钩子 / 超时 / 取消对子智能体生效），递归防线按能力剔除全部 `agent.spawn` 工具；删除 `Agent.execute` 里永远到不了的 `mkt_*` 无闸门分支，`docs/PLUGIN-MARKET.md` 说明 python 工具不向模型暴露。
- **文档与对外口径**：`NOTICE.md` 重写（LibreOffice/LOK MPL-2.0、esbuild、cordis/cosmokit、npm、abt.zip 等）；README 中英数字校准（33 技能/默认常驻 12、6 个 browser 工具、9 套 Office 预设、113 工具、29 项自检、权限清单、冷启动/PSS 与 APK 体积分列测量版本、MCP stdio）；对比表与 FAQ / 隐私 FAQ / JSON-LD 改为可证伪表述（去掉「全网唯一」「约 1 GB」「AGPL-3.0」「唯一的网络出口」等）；`UPDATE-HOSTING.md` 补 `sha256` 与校验步骤；`docs/packages.md` 校正能力列与 dex 列；`docs/04` / `06-build` / `08-handoff` 口径同步；`SECURITY.md` 补私密报告不可用时的联系兜底（GraphQL 无对应开关，需仓库网页设置开启）；落地页 3D 页与演示区加响应式、触屏捏合缩放 / 双指平移、`aria-*`、`prefers-reduced-motion`；重出 deck PDF / 缩略图 / 桌面副本（同批文案收窄）。

## [101.100] — 2026-12-20

### Fixed（审计剩余 High / Medium）

- **切会话 / 自动续跑并发**：后台线程只操作自己会话的 Agent（不再读写共享的当前会话字段）；
  自动续跑绑定会话 id、登记运行中会话、按会话收尾——快速切换会话不再串消息或重复 resume。
- **目标（goal）/ 定时任务（schedule）**：两个薄包改回主进程装载（它们的状态本来就在宿主：
  目标按会话存文件、定时任务写主进程 prefs + AlarmManager）；`goal_set` 之后每轮请求都会在最后一条
  用户消息末尾带上「当前目标」（系统提示仍按会话冻结），新会话里 `schedule_list` 能看到已建任务。
- **市场插件 MCP 脚本需同意**：与钩子同一套「启用即同意」哈希；脚本变了自动停。
- **危险命令免确认按命令族匹配**：用户说「删除 / 清理 / remove」只放行删除类命令，格式化 / 卸载 /
  清数据 / 重启各自对应；`rm -rf /sdcard|/storage|/data|…` 也纳入危险命令。
- **会话索引原子写入**：临时文件 + fsync + rename + 备份回退；并行只读工具超时填可读文本；
  隐藏浏览器本地页面禁用跨文件 / 跨源访问。

### Changed（vdisplay 健壮性）

- 虚拟屏 helper 按命令设读超时；helper 被杀后 `vdisplay_close` 仍能收尾、随后可重新 `vdisplay_open`。
- `vdisplay_launch` 解析 `am start` 错误并校验任务确实落在目标虚拟屏上。
- 默认 2 个会话槽；没有虚拟屏后端（未开内置 shell / 无 root）时 `vdisplay_*` 整体不进工具清单。
- 设置页开 / 连内置 adb 后当前会话立即重建工具表。

### Build / Release

- `build-apk.ps1`：缺 `dshs.keystore` 默认报错（仅 `-AllowNewKey` 才生成临时新钥）；口令支持 `DSHS_KS_PASS`；
  构建后核对签名证书指纹。
- `tools/release.ps1`：发版前校验签名证书、APK 内版本位与清单一致、版本号递增；`abt.zip` 随 release 一起上传。
- `tools/test/`：`PolicyVsTest`（50 条断言）+ `run-tests.ps1`；`vstest.mjs` 真机 helper 测试客户端。

## [101.99] — 2026-12-20

### Added · 后台虚拟屏 vdisplay（实验性，12 个工具 / 4 个能力，独立 dex 包 `vdisplay.dex`）

- 用户照常用主屏，Agent 在隐藏的虚拟屏里启动并操作别的 App：
  `vdisplay_caps / open / launch / list / dump / screenshot / tap / type / input / gesture / handoff / close`。
- 后端：内置 Android shell（uid 2000）或 root 启动 `app_process` helper；Android 11+ 无障碍做跨屏读树 / 点按 / 写文字 / 手势。
- **敏感屏保护**：FLAG_SECURE 窗口、支付 / 银行 / 密码管理器 / 验证器、密码输入框 → 拒绝读取 / 截图 / 输入 →
  自动把应用迁回主屏（保留页面状态）、关会话、发通知；`vdisplay_handoff` 为根任务迁移。
- 真机验证（HUAWEI ADA-AL10U / Android 12）：12 个工具 + 多会话 + 敏感屏拦截 + handoff 迁移 + App 重启后内置 adb 自动重连。
- 已知边界：Android 13/14+ 的 TRUSTED / OWN_FOCUS 未真机验证；Android 12 上为非 TRUSTED 屏；手机重启后需重新 `adb tcpip 5555`。

### Security

- 新能力 `adb.shell`：`adb action=shell` 三档模式都要确认、后台 / 定时任务硬拒（status / connect / pair / import_key 仍为 `shell`）。
- `Policy.neverAuto`：10 类极危能力在后台会话与定时任务里直接拒绝，不看 8 小时授权；
  「本任务内都允许」改为只对当前会话有效。
- 授权边界：目录 / 主机按边界匹配，虚拟屏只认会话槽名；空范围不再能通配虚拟屏。
- 审计去明文：`vdisplay_type`、`shell`、`adb.shell` 只记长度与哈希前缀。
- `helper.dex` 启动前 sha256 校验；外部 `import_src` 需外部指令令牌（`--es token`）。
- `.migrate` 不再冷启动自动导入：改为确认框，且凭据 / API 地址 / 权限模式 / 更新开关等敏感键不导出也不导入。
- 插件 id 统一校验（拒绝 `.`、`..`、分隔符）；跨 dex 可见性构建守卫加严（单行方法、嵌套类成员不再漏网）。

### Removed（破坏性变更）

- 电脑协同移出默认发行版（relay 包、7 个 `pc_*` 工具、`arsnova://pair` 深链）；需要者见 `extras/pc-bridge/`。

### Notes

- 无障碍服务新增跨屏读取标志；升级后若界面提示「无障碍未连接」，在系统设置里重新开一次即可。
- `adb` 工具执行 `action=shell` 每次都会弹确认框（自动模式也弹），这是有意为之。

## [101.96] — 2026-12-08

- 三档权限（审批 / 常规 / 自动）+ 权限拆分 `code.install` / `net.egress` + 资源级授权（目录 / 主机 + 期限）。
- 更新包 SHA-256 校验（下载后与缓存复用都校验；无哈希默认不装）。
- 发布脚本 `tools/release.ps1`：上传后以线上摘要回写 `update.json` / `SHA256SUMS`，不再"构建即写清单"。

## 更早的版本

101.75（生态全兼容：TS/npm/postinstall）、101.36（能力全部插件化）、101.31（一切皆插件）等见
[GitHub Releases](https://github.com/YSCTG/ArsNova-Agens/releases)。
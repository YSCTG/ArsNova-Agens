# 04 · 安全模型

这份文档写的不是"我们很安全"，而是**边界画在哪、什么一定会拦、什么拦不住**。

## 一、三档权限

用户自己选，设置里第 02 节。三档之间没有"智能判断"那一档 ——
那种东西最后要么等于自动，要么等于审批，却让人以为被保护着。

| 模式 | 谁会被问 |
|---|---|
| **审批模式** | 需授权的操作都问（17 类：写文件、跑命令、adb shell、装/卸应用、装/跑代码、外发数据、创建定时任务、点界面、截屏、MCP、启动应用、虚拟屏…） |
| **常规模式**（默认） | 只有危险操作：`code.install` `code.exec` `net.egress` `pkg.install` `pkg.uninstall` `adb.shell` `schedule.add` `vdisplay.session` |
| **自动模式** | 决策为 CONFIRM 的同一组能力照样问（`code.install` `code.exec` `net.egress` `pkg.install` `pkg.uninstall` `adb.shell` `schedule.add` `vdisplay.session`）；工具层的普通 `confirm` 直接放行 |

**工作区内**的读、写、跑命令在**任何模式**下都不问 —— 一个跑两步就要确认一次的任务没人会用。

**后台 / 无人值守会话硬拒**（`Policy.neverAuto`）：`code.install` `code.exec`
`pkg.install` `pkg.uninstall` `net.egress` `adb.shell` `schedule.add` `vdisplay.session`
`vdisplay.act` 这 9 类在**后台会话**（用户切到了别的会话）与**定时任务（Headless）**里一律直接拒绝，
**不看 8 小时资源授权**——「本任务内都允许」只对当前会话有效，不会变成后台放行。
定时任务（Headless）里 `sh` 的危险命令确认同样直接问 listener（恒拒绝）；「用户原话 / 本任务内已批准」
两条免问理由只在 `foreground()` 为真的交互会话里生效（2026-12-26，H-2）。

## 二、能力表

每个工具声明一个能力；能力决定档位（能不能用）与默认决策（要不要问）。

| 能力 | 档位 | 默认 | 说明 |
|---|---|---|---|
| `fs.read` `fs.write` | APP | AUTO | 读写文件 |
| `app.list` `app.launch` | APP | AUTO | 列出 / 启动应用 |
| `clip.read` `clip.write` | APP | AUTO | 剪贴板 |
| `notify` | APP | AUTO | 通知 |
| `net.fetch` | APP | AUTO | 网络访问 |
| `net.listen` | APP | AUTO | 本机监听端口 |
| `agent.spawn` | APP | AUTO | 子智能体 / 循环 |
| `schedule.add` | APP | **CONFIRM** | 创建定时任务（到点由 Headless 无人值守执行模型写的 prompt）；后台/无人值守会话硬拒 |
| `agent.render` | APP | AUTO | 渲染 HTML |
| `mcp.call` | APP | AUTO | 调用 MCP 工具 |
| `screen.capture` | APP | AUTO | 截屏（MediaProjection 需一次性授权） |
| `shell` | APP | AUTO | 终端（不可回滚的命令另有一次确认）；`adb` 工具的 status/connect/pair（只建通道，不执行命令） |
| `adb.shell` | APP | **CONFIRM** | `adb` 工具的 `action=shell` / `import_key`：以 shell 身份（uid 2000）执行内置 adb 命令；三档模式都问、后台硬拒。同一工具按参数分能力（`PkgTool.capability(args)`，映射在 `ToolPolicy.adbCapability`） |
| `pkg.install` `pkg.uninstall` | APP | **CONFIRM** | 安装 / 卸载应用：`adb` 工具的 install / uninstall、`app_run`、`apk_install`；后台硬拒。APK 用 argv `adb push`（不经 shell，只收普通 `.apk` 文件），包名过 `ToolPolicy.safePackage` 白名单后才拼进 `pm uninstall` / `pm install` 固定命令。2026-12-26 起从 ADB 档（Agent 里恒不可用，零工具敢声明）改挂 APP 档并接线；零引用的 `sys.settings` / `sys.input` 已删除 |
| `code.install` | APP | **CONFIRM** | 装插件 / DEX / APK |
| `code.exec` | APP | **CONFIRM** | 运行外部来源的脚本（插件钩子、`plugin_dsh_probe` 等） |
| `net.egress` | APP | **CONFIRM** | 把本机数据发到外部 |
| `ui.read` `ui.inspect` | A11Y | AUTO | 读界面树 |
| `ui.act` | A11Y | AUTO | 点击 / 滑动 / 输入 |
| `vdisplay.read` `vdisplay.capture` `vdisplay.act` | VD | AUTO | 后台虚拟屏：读树 / 截图 / 点按输入（审批模式要问，与 ui.* / screen.capture 对称）。2026-12-20 起挂 VD 档：虚拟屏只有 VD 后端能建，没有后端时 12 个 vdisplay 工具（4 个能力）整体不进清单；无障碍是 VD 之上的数据面 |
| `vdisplay.session` | VD | **CONFIRM** | 创建/关闭后台虚拟屏、在其中启动 App（三档模式都问；后台会话一律拒） |

档位不可用时**直接拒绝**（fail-closed），而不是降级去猜。

**闸门在哪执行**：`Kernel.call` 分发口按工具声明的 `capability()` 统一过 `ctx.gate()`
（档位 DENY / 弹确认 / 写审计都在里面）——工具自己漏写 `ctx.gate()` 不会绕过闸门。
工具内部可以对额外能力再过一次闸（例如 `net_fetch` 发 POST 时另过 `net.egress`），
对同一能力不会弹第二次。

> 踩过的坑：`ui.inspect` 与 `net.listen` 曾经只在工具里声明、没进这张表 ——
> 未知能力一律 DENY，于是那两个工具永远调不起来，而且不报错。**加能力必须同时进表。**

## 三、资源级授权

"允许写文件"太粗：写 `./out/x.txt` 和写 `~/.ssh/authorized_keys` 不是一回事。

确认框给三个选项：

```
需要你确认
FS.WRITE
对象：/sdcard/Download/out.txt
范围：/sdcard/Download
授权选项：只这一次 / 本任务内（8 小时）都允许 / 拒绝
              [拒绝] [允许一次] [本任务内都允许]
```

- **范围**：文件取所在目录，网址取主机，虚拟屏取会话槽名（`work1`）
- **边界**（2026-12-20 收紧）：目录只放行自身与子目录（`/a/b` 不放行 `/a/bc`）；
  主机只放行自身与子域（`example.com` 不放行 `example.com.evil.tld`）；虚拟屏只认槽名完全相等，
  且不接受空范围的全局授权；其余能力授权范围为空 = 能力级授权
- **期限与会话**：选"本任务内"= 8 小时 + 只对**当前会话**有效（授权记着会话 id），过期自动失效
- **可见可清**：设置 → 权限 → 已授权范围 / 清除全部授权

## 四、不可回滚的命令

`sh` 与 `job_start`（后台）走**同一套检查**：

1. 能力闸门
2. 危险命令清单（`rm -rf`、格式化、卸载、改设置…）
3. 命中就确认

两条记忆规则避免反复打扰：

- 同类命令在本次任务里确认过一次就不再问
- **用户自己在要求里说了"删/清空/格式化"就不问** —— 只看用户打的字，
  不看工具输出（否则网页内容可以冒充授权）

> 曾经 `job_start` 直接执行、绕过确认：把命令丢进后台就换了授权路径。已修。

## 五、插件信任

三种插件，三种信任模型：

| 来源 | 信任模型 |
|---|---|
| `.anp`（自研格式） | 脚本按 **sha256 取同意**；脚本变了同意自动失效 |
| Cordis / npm（生态插件） | 启用 = 同意；postinstall 在同意后执行并记录 |
| 市场插件 | 钩子脚本同样按 sha256 记录；**启用时**写入同意，之后才允许运行 |

**跑钩子前必须已有同意记录**，否则跳过并写审计（`跳过钩子：未同意运行 xxx.py`）。

**DEX 插件与宿主同进程同权限** —— 这是结构性的，不是配置能改的。
所以"装插件"按"执行别人的代码"处理：`code.install` 能力，默认要确认。

## 六、技术层防护（与模式无关）

这些东西**任何模式都关不掉**，因为它们在代码里而不是提示里：

| 防护 | 位置 |
|---|---|
| 工作区边界（如实） | 没有「工作区路径包含」拦截：`fs` / `shell` 以 app 身份可访问整个手机存储（全文件访问权限）；闸门按能力表与危险命令清单生效（§一、§五） |
| 压缩包路径检查（Zip Slip） | `Zipx.safe(dir, entryName)`，接在 5 处解压循环 |
| 未登记工具默认拒绝 | `Kernel.allowed`：只放行已登记归属或内置清单里的名字 |
| 插件执行同意 | `PluginHooks.before` 逐条校验 hash |
| 更新包 SHA-256 | 下载后与缓存复用时都校验，不匹配删包拒装 |
| 审计哈希链 | 每条记录以上一条哈希为前缀 |
| Keystore 加密 | API key 存 Android Keystore + AES-256-GCM |
| 外部 Intent 令牌 | `MainActivity`（exported）的 `prompt`、`import_src` **以及调试入口 `action=update / pdftest`、`screen=settings`、`edit_key`** 都要 `token` = 外部指令令牌（或显式打开 `ext_prompt_open`）；`SettingsActivity` 的 `import_src` 同样校验；调试 extra 用完即 `removeExtra`，并加 `savedInstanceState == null` 防进程被杀重开时重放 |
| 迁移需确认 + 脱敏 | `.migrate` 不再冷启动自动导入：启动时弹确认框（明确来源标记可被伪造），只认 `com.arsnova.agens*` / `com.dshs*` 写出的 meta（仅作标签）。偏好改为**白名单**导入/导出（`MigratePolicy.importableKey`：`reasoning_effort` / `max_turns` / `jury_models`）；导入后清掉同意/信任键（`exec_ok_` / `market_ok_` / `uiplug_key_`），导入的插件（按 manifest / 市场清单的真实 id，含 `plugins/*.json`）默认停用（`plug_on_*` / `plugin_on_*` / `pkg_on_*` = false）并强制 `scope=lab`；白名单值经 `MigratePolicy.sanitizeValue` 清洗；`prefs.json` 坏了也照常清理；`key.txt` 不导入；`copyDir` 拒绝符号链接逃逸 / 环 |
| 虚拟屏敏感屏拦截 | `FLAG_SECURE` 窗口 / 支付·银行·密码管理器·验证器包名 / 无障碍树里的密码输入框 → 拒绝 dump/截图/输入 → `am display move-stack` 把根任务迁回主屏 → 关会话 → 通知用户。helper `inspect` 超时 / `am stack` 解析为空 / 读不到窗口列表都返回 `ok:false`；**inspect 失败 / 异常一律 fail-closed（按敏感处理）**；`vdisplay_screenshot` 截帧后再复核一次；会话已失效时不再误报保留 |
| 虚拟屏 helper 校验 | `helper.dex` 从 APK 资产解出 → 拷到 `/data/local/tmp` 后用 `sha256sum` 与资产哈希比对，不符拒启（暂存目录在 `/sdcard`，可被其他 App 改写） |
| 虚拟屏敏感屏拦截 | `FLAG_SECURE` 窗口 / 支付·银行·密码管理器·验证器包名 / 无障碍树里的密码输入框 → 拒绝 dump/截图/输入 → `am display move-stack` 把根任务迁回主屏 → 关会话 → 通知用户 |
| 虚拟屏通信 | helper 只绑 `127.0.0.1` 随机端口 + 128-bit token；白名单命令（open/launch/input/capture/close/list/inspect/move/ping）；无通用 exec；宿主断连/空闲 45s 自毁并释放虚拟屏 |
| 审计去明文 | `vdisplay_type` 只记长度+哈希前缀；`shell`/`adb.shell` 只记命令头+长度+哈希前缀，不落明文 |
| 插件 id 校验 | `.anp` / 界面插件 / 市场清单的 id 统一走 `Market.safeName`（拒绝 `.`、`..`、分隔符、首尾点） |
| 危险命令免确认按命令族对应（F40） | `Agent.userAskedForCommand`：用户说「删除/清理/remove」只放行删除命令（rm/rmdir/del），格式化/卸载/清数据/重启各自对应自己的命令族；`settings put secure`、`am force-stop com.android`、`dd of=/dev`、`su -c rm` 一律确认。`rm -rf /sdcard|/storage|/data|/system|...` 也算危险命令 |
| 市场插件 MCP 脚本同意（H10） | `Mcp.all` 只启动在插件列表里启用过（`market_ok_<id>` 里记了脚本 sha256）的 MCP 脚本；脚本换了哈希对不上自动停；插件行会提示「MCP 脚本待启用确认」 |
| 危险代码判定（python / node / npm / workflow_script） | 与 `sh` 的 `Run.dangerousCommand` 同一套语义：`Run.dangerousCode`（os.system / subprocess / os.exec* / shutil.rmtree / child_process / execSync / rmSync / rimraf…）与 `Run.dangerousNpm`（install / ci / update / exec / run / test…）命中即 `ctx.confirm("危险代码（不可回滚）", …)` —— Headless / 后台会话必拒、自动模式照问、**不进 dangerOk 缓存 / 不按用户原话免问**（每次都要点头）；模式含 from-import / 别名 / `__import__` / `require('fs').rm` / 解构 rm；npm 用只读白名单（其余子命令含缩写一律确认）；`sh` 内联 `node -e` / `python -c` 同样算危险；`node` 的 file+code 都扫、读不到或 >256KB fail-closed、args 拒绝 `-` 开头选项；注释行与简单相对字面量（`rmtree('build')`）不误报 |
| 隐藏 WebView 本地页隔离（F17/F79） | `Browser.open` 只在 `file://` 页面开文件访问，且禁用 `AllowFileAccessFromFileURLs` / `AllowUniversalAccessFromFileURLs` / `AllowContentAccess`；本地页面的 JS 不能读其他本地文件或向外部发请求（页面渲染、`<script src>`、图片不受影响）；`WebOffice` 预览同理 |

## 七、审计

`audit.log` 是追加式、无密钥的 SHA-256 哈希链：改一条就断链。

**能做什么**：手机被拿走时能看出日志被动过；能查"谁在什么时候让哪个工具动了什么"。
**不能做什么**：没有 HMAC/签名，能改整个文件的人可以重算整条链。这是已知缺口，见下。

## 八、已知缺口（诚实清单）

| 缺口 | 为什么还没修 |
|---|---|
| 审计链可重算 | 需要密钥保护或外部锚点（比如定期把链头发到自己邮箱） |
| DEX 同进程同权限 | 需要进程隔离架构，不是补丁能解决；vdisplay 的 helper 相反：它跑在 app_process（shell 身份），由宿主 `VScreen` 通过本地 socket 调白名单原语 |
| 工具链下载无哈希 | 需要先有可信的哈希发布流程（APK 已经做了，工具链还没） |
| 迁移导出的明文 key | 默认已不导出；显式设置 `Migrate.exportKey` 时仍有明文 `key.txt`；常规导出已不含凭据/地址/安全开关 |
| 后台虚拟屏的 Android 12 限制 | 无 TRUSTED / OWN_FOCUS：焦点/输入法可能影响主屏（Android 13+ 才有 TRUSTED，14+ 才有 OWN_FOCUS） |
| 无第三方安全审计 | 这是早期项目，自检不等于渗透测试 |

## 九、使用建议

- 平常主力机：**常规模式**
- 让它跑长任务、要连续动作：**自动模式**（先读一遍它列给你的风险）
- 装来路不明的插件、跑不认识的脚本：**审批模式**
- 在任何模式下：**不要把真实生产密钥放在一台你不敢让它动手的机器上**

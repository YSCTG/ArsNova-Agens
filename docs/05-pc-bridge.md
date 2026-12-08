# 05 · 电脑协同（pc-bridge）

手机在**任何网络**下指挥一台电脑：跑命令、跑任意 Agent、读写文件、git、长任务接力。

## 为什么需要中继

手机和电脑通常都在 NAT 后面，彼此没有公网地址。传统解法是端口映射或 VPN ——
前者对普通用户不现实，后者要装额外软件。

这里的做法：**两端都只做出站连接**，消息经一个公共中继转手。

```
手机 App ──出站──▶ 中继(ntfy.sh) ◀──出站── 电脑 arsnova-node.mjs
        密文                     密文
```

中继只看到频道名和密文。加密密钥在配对时通过一段文本/二维码离线传递，**从不经过中继**。

## 三十秒接上（推荐的路径）

**电脑**：双击 `ArsNovaBridge.exe`（单文件，不用装 Node）。
浏览器自动弹出面板，上面是一个 8 位配对码。

**手机**：两种都行——
- **扫码**：用系统相机扫面板上的二维码，点开就自动配对（不用装扫码 App，也不用手输）
- **输码**：设置 → 电脑协同 → 输入这 8 位 → 完成

### 关于自启

面板上有「生成开机自启脚本」按钮，会在 exe 旁边写出 `安装自启.cmd` / `取消自启.cmd`。

为什么不在程序里直接改注册表：未签名 exe 在部分机器上会被受控文件夹访问或令牌限制挡住
（实测 `EPERM` 与 `拒绝访问`）。用户自己双击的 cmd 拥有完整权限 —— 这是唯一能保证成功的做法。

就这样。不需要 IP、不需要 VPN、不需要端口映射、不需要开终端敲命令。
（黑色窗口最小化即可，关掉它就停止服务。）

### 没有 exe 的机器

```bash
node arsnova-node.mjs          # 面板模式
node arsnova-node.mjs --print  # 只打印配对串
```

## 配对

## 配对

电脑启动时打印一行：

```
arsnova://pair?relay=https%3A%2F%2Fntfy.sh&ch=<24位>&key=<32字节base64>&name=LAPTOP-xxx
```

手机端两种接法：

| 方式 | 操作 |
|---|---|
| 粘配对串 | 设置 → 电脑协同 → `pc_setup` 传字符串或文件路径 |
| 配对码 | 电脑启动时把配对串挂到 `arsnova-pair-<8位码>`，10 分钟有效；手机 `pc_setup code=XXXXXXXX` |

## 频道与消息

由 `ch` 派生两个主题：

```
arsnova-<ch>-up     手机 → 电脑
arsnova-<ch>-down   电脑 → 手机
```

一条消息 = base64( 布局 )，布局**必须两端一致**：

```
iv(12) ‖ tag(16) ‖ ciphertext
```

AES-256-GCM，AAD = `ch`。明文是一个 JSON：

```json
{ "id": "8字节hex", "type": "sh|agent|agent_async|task|files|git|handoff|ping|agents", ... }
```

> **踩过的坑**：Java 的 GCM `doFinal` 返回的是「密文‖tag」，直接拼成 `iv‖密文‖tag` 时
> 对面解不开（报 `Unsupported state or unable to authenticate data`）。
> 必须重排成 `iv‖tag‖密文`。

##「和任何 Agent 协同」是什么意思

电脑端有一张 **Agent 表**，用通配符自动发现装在版本号目录里的可执行文件：

| id | 找什么 | 怎么起 |
|---|---|---|
| `claude` | `%LOCALAPPDATA%\Claude-3p\claude-code\**\claude.exe` | `claude -p "<prompt>"` |
| `codex` | `%LOCALAPPDATA%\OpenAI\Codex\bin\**\codex.exe` | `codex exec "<prompt>"` |
| `dsh` / `gemini` / `aider` | PATH 里找 | 各自的非交互参数 |

要加一个新的 Agent，就是在表里加一行（可执行文件名 + 非交互参数的写法）。
判断标准只有一条：**它能不能用一条命令、不进入交互界面跑完一件事**。
能，就能被手机指挥。

跑不了 Agent 也没关系：`pc_run cmd="…"` 直接在电脑上执行命令（白名单内）。

## 工具（手机侧，都在 `relay` 包里）

| 工具 | 作用 |
|---|---|
| `pc_setup` | 配对（字符串 / 文件 / 配对码） |
| `pc_ping` | 电脑在不在、能指挥哪些 Agent |
| `pc_run` | 跑命令或指挥 Agent；`wait=0` 变成长任务 |
| `pc_task` | 查长任务状态与输出 |
| `pc_files` | 列目录 / 读 / 写 |
| `pc_git` | status / diff / log / commit / push / pull |
| `pc_handoff` | 读写共享工作区的 `HANDOFF.md` |

## 自检（不需要手机）

```bash
node selftest.mjs
```

它自己在随机端口起一个面板，然后依次验证：

```
✓ 面板起来了
✓ 页面显示 8 位码
✓ 二维码已渲染
✓ 码能换回配对串（ch 与 key 都在）
✓ 握手成功 — 可指挥 claude、codex
✓ 能换一个配对码
✓ 能生成开机自启脚本
```

这七条对应的是真实踩过的坑：码会过期、配对串里 base64 的 `+` 会被 query 吃掉、
中继只保留最近消息、exe 可能放在只读目录。

## 电脑侧

## 电脑侧

单文件、零依赖：`pc-bridge/arsnova-node.mjs`。

- **Agent 表驱动**：`claude` / `codex` / `dsh` / `gemini` / `aider`，
  用通配符自动发现装在版本号目录里的可执行文件（Claude Code 与 Codex 都是这种布局）
- **命令白名单**：`git npm node python ls cat …` 放行；`rm del format reg curl …` 拒绝
- **任务队列**：状态写 `~/.arsnova/tasks/<id>.json`，重启不丢
- **HANDOFF 自动注入**：起 Agent 时把 `HANDOFF.md` 拼在提示词前面，接活不用人复述

## 长任务的语义

```
手机 pc_run(wait=0) ──▶ 电脑立刻回 taskId，任务转后台
                        ~/.arsnova/tasks/<id>.json 落盘
手机 pc_task(id)    ──▶ 状态 + 输出
```

为什么必须这样：中继单条消息有大小上限（约 4KB），而一次 Agent 任务可能跑二十分钟。
同步等待会把"跑得久"变成"超时失败"。

## 可靠性

公共中继会慢、会抖、会限流。已经做的处理：

- 订阅用**长连接**（SSE），断了按指数退避重连；早先 400ms 轮询会被 429 限流
- 按消息 id **去重** —— 长轮询窗口重叠会让同一条命令执行多次
- 发送**失败重试**（5 次，指数退避）
- `dns.setDefaultResultOrder('ipv4first')` —— 有些网络解析出 IPv6 但走不通，
  Node 会先试 IPv6 然后整体超时，而 curl/PowerShell 一切正常，这个坑非常隐蔽

## 安全边界

| 项 | 现状 |
|---|---|
| 加密 | AES-256-GCM，密钥只在配对串里 |
| 中继可见内容 | 只有频道名与密文 |
| 电脑执行的命令 | 白名单，破坏性命令拒绝 |
| 谁能配对 | 拿到配对串/配对码的人；配码 10 分钟过期 |
| 已知缺口 | 公共中继是第三方依赖；没有做重放保护（消息里没有时间戳校验） |

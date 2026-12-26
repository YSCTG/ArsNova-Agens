# 能力包内核（Kernel）

> **历史设计文档（可能过时，2026-12-27 标注）**：描述「内核 + 能力包」拆分初期的思路与数字。当前架构与代码地图以 [docs/02-architecture.md](docs/02-architecture.md)、[docs/08-handoff.md](docs/08-handoff.md) 为准。


这一版起，ArsNova Agens 的能力不再是"一个 3000 行文件里的 if 链"，而是**内核 + 能力包**。

## 为什么改

改之前：`Agent.java` 2980 行，87 个 `if ("工具名".equals(name))` 分支，13 个布尔开关。
问题不是不好看，是**没有一个地方能回答"这个 app 到底有哪些能力、哪些能被关掉"**。
审计时发现 `ui_type` 在工具清单里但从来没实现——没人看得出来，因为清单和实现分居两处。

## 内核做什么

`Kernel` 只有四件事：

| 职责 | API |
|---|---|
| 注册 | `Kernel.register(Pkg)` / `Kernel.declare(pkgId, 工具名…)` |
| 归属 | `Kernel.ownerOf(name)` / `Kernel.allowed(ctx, name)` |
| 生命周期 | `Kernel.isOn` / `Kernel.setOn`（关掉的不进清单，也调不到） |
| 配置 | `Pkg.configSchema()`（给设置页自动渲染） |

一个包就是一份清单：

```java
Kernel.Pkg p = new Kernel.Pkg("fs", "文件");
p.requires.add("core");          // 依赖：core 关掉它也起不来
p.tools.add(new Read());         // 工具（实现就在包里）
Kernel.register(p);
```

## 包与宿主之间只有接口

能力包**不能**拿到 `Agent` 实例。它能用的只有 `Kernel.Ctx`：

```java
Context app();            // 系统服务
File workspace();         // 当前工作区
String sessionId();       // 会话标识
void onTool(n, d);        // 界面提示
void onMessage(text);     // 往对话里插话
void onTodo(summary);     // 侧栏清单
void onRender(html,url);  // 渲染卡片
void attachImage(f);      // 把图挂给模型看
void noteImageLabel(s);   // 给图写说明
boolean gate(cap,target); // 策略闸门
String denied(cap);       // 拒绝话术
boolean confirm(t,s);     // 危险操作确认
String askChoice(...);    // 弹选项
boolean root();           // 是否有 root
AgentService agent();     // 子代理
```

**这 14 条不是设计出来的，是搬出来的**：每搬一族工具，才逼出一条真实需求
（文件族逼出 `gate`，目标族逼出 `sessionId`，图像族逼出 `onRender`，
控制台族逼出 `root`/`confirm`，智能体族逼出 `agent`）。

如果一开始就写一张"大而全"的接口，大概十条里有八条是错的。

## 子代理：只搬接口，不搬实现

创建子代理要碰会话、模型、额度——它天生属于宿主。所以 `AgentService` 是接口：

```java
public interface AgentService {
    String spawn(String task, String model);         // 单个
    String loop(String instruction, int rounds);     // 同一件事做 N 轮
    String spawnMember(String name, String task);    // 团队成员
}
```

刻意保持同步：`spawn` 阻塞到出结论。异步句柄（id + 轮询 + 状态机）现在**没有真实需求**，
先不发明。将来做并行编排（`jury` / `best_of`）再加 `spawnAll`。

## 现在的包

| 包 | 工具 | 状态 |
|---|---|---|
| 基础交互（core，不可关） | 3 | ✅ 100% |
| 文件 | 8 | ✅ 100% |
| 命令行与运行时 | 10 | ✅ 100% |
| 网络与浏览器 | 8 | ✅ 100% |
| 图像与视频 | 6 | ✅ 100% |
| 文档与表格 | 6 | ✅ 100% |
| 安卓应用与构建 | 9 | ✅ 100% |
| 无障碍界面控制 | 5 | ✅ 100% |
| 智能体与工作流 | 13 | 8 已搬 |
| 智能体团队 | 10 | ✅ 100% |
| 目标 | 3 | ✅ 100% |
| 定时任务 | 3 | ✅ 100% |
| 开发与诊断 | 5 | 3 已搬 |

`82 / 86` 个工具的实现已在包里；其余 4 个仍在 `Agent`，但**归属已登记**，
所以开关语义对它们同样成立（关掉 = 调不到）。

## 加一个新工具要做什么

1. 在对应包里加一个 `PkgTool` 子类：`name()` / `capability()` / `description()` / `schema()` / `call()`
2. `p.tools.add(new YourTool())`
3. 如果它需要宿主做一件新事，才往 `Kernel.Ctx` 加一条——**确认它真的需要**，
   不要因为"以后可能有用"就加

## 三条踩过的坑

**1. 归属登记会静默失效。**
`Kernel.declare` 漏了，`OWNER` 表查不到，`allowed()` 就当成 core 工具放行——
包关了工具还在。真机自检（`shell off -> tools 86 -> 76`）就是为这个写的。

**2. 注册和实现是两件事。**
工具类写了、编译过了、审计脚本也数到了，但没在 `install()` 里 `p.tools.add(...)`，
真机上就是不存在。**审计数的是代码，真机数的是注册**，不一致时信真机。

**3. 脚本剪贴代码会出错。**
按行剪分支时"去掉多余 `}`"吃掉过一个 try 的闭括号，编译器只报"到达文件尾"。
做法：剪完立刻数括号深度（`开 == 闭`），不要等编译器。

## 对账

```
build/audit_tools.py
```

输出"清单工具有没有实现"与"实现有没有清单"，两边都必须为空。
`ui_type` 就是这么抓出来的——它在清单里存在了一个版本，从未有实现。

---

## 界面归属（截至 88.0）

小节按 `order()` 排序渲染：模式 10 · 插件 20（宿主，数据来自包）· Python 索引 30 · 环境 40 · MCP 50 · 关于 60。
包只声明顺序，宿主负责按序渲染——所以"搬家"不会打乱版面。

> 早期说明（86.0）

设置页的每一节都来自包：`PkgEnv`（环境）、`PkgMcp`（MCP）、`PkgAbout`（关于）。
宿主只剩"渲染"——它按六个动词把包的意图画成行：`row / toggle / divider / input / status / form`。
包拿不到控件，只能表达"要有哪一行、什么状态、点了做什么"。

| 层 | 归谁 | 形态 |
|---|---|---|
| 颜色、字号、圆角 | `appearance` 服务包 | 宿主取值渲染，包只给值 |
| 设置页的「插件」列表 | 内核包（`label`/`hint`） | 包声明，宿主渲染 |
| 设置页小节 | `Kernel.SettingsSection` | ✅ **七节全部由包贡献**（模式/插件/Python 索引/环境/MCP/关于/聊天外观之外的界面全在内） |
| 按钮、开关、行样式 | 宿主 | 包只能"要一行"，样式由宿主统一 |
| 用户气泡（结构 + 形状） | `chat` 服务包 | ✅ 宿主只说"来一条用户消息" |
| 助手气泡 | `chat` 服务包 | ✅ 返回「容器 + 文本句柄」，宿主边流边写 |
| 输入条（控件坞） | `chat` 服务包 | ✅ 宿主只实现 onSend/onStop/onAttach 等动作 |

`SettingsSection` 的形状刻意收窄：

```java
void fill(Context c, LinearLayout card, Rows rows);
interface Rows { row(...); toggle(...); divider(); }
```

包**不能自己 new 控件**——它只能要求"一行标题/一行开关/一条分隔线"。
这样包贡献的界面不会和现有风格跑偏，也保住了"视觉零变化"这条底线。

已经落在包里的：工具（86）、服务（5）、插件三种形态、颜色、插件列表。
还没落的：设置页各小节的内容、聊天气泡、输入条。

**下一步应该是逐节搬设置小节**（关于 → MCP → 环境），每搬一节截图对照。
搬之前先确认：这一节的每一行都能用 `row`/`toggle`/`divider` 表达；
表达不了的（比如「关于」里的 GitHub 表单），就留在宿主，别硬塞进契约。

---

## 可选包：运行时装载（92.0 起）

内置包默认编译进主 dex。为了让"装上/删掉"成为可能，最小的那个包（`goal`）走独立路线：

```
构建：javac 后把 PkgGoal*.class 从主 dex 剔除 → 单独 d8 → assets/pkgdex/goal.dex
启动：Kernel.isOn(goal) 为真才 DexClassLoader 加载并反射调 install()
关掉：不加载，类不在进程里，三个工具自然消失
```

真机证据：`goal 包=true 工具在册=true 关掉后 97→94（少 3 个）`。

### 托管模式（93.0 起）

可选包现在跑在 `:plugin` 独立进程里，主进程只留"名字 + 说明 + schema"，调用转发：

可选包目前有两个：`goal`（目标）与 `schedule`（定时任务），各自一个独立 dex。
加一个包 = 构建脚本的 `$optPkgs` 里加一行 + 启动处加一行 `HostedPkg.installAsync`。

```
主进程：HostedPkg 注册该包的工具（PkgTool 壳），call() → RemoteCtxBridge
插件进程：PluginHostService 收 MSG_PKG_LIST / MSG_PKG_CALL
        → 读 assets/pkgdex/goal.dex → DexClassLoader → 反射 install()
        → 用 RemoteCtx（app/workspace 真实，其余空动作）执行工具
```

真机证据：

```
hsvc: ensurePkg ok → 工具清单 439 字节
hosted: 已注册 goal 工具 3 个
hosted call-> 目标已记下：验证托管包能跨进程调用
pkgdex -> 关掉后 97→94（少 3 个）
```

**踩过的坑（留档）**：

1. 主线程同步等 IPC = 死锁（回包要主线程 Looper，而主线程正卡在 await）
   → 装载放后台线程，回包 Handler 挂 `Looper.getMainLooper()`
2. `IllegalAccessError: PkgGoal$Set → ToolCatalog`
   → 独立 dex 的类属于不同运行时包，包私有访问被拒；`ToolCatalog` 及其构造方法必须 public
3. 启动时 `Kernel.pkg("goal")` 还是 null，`isOn(c, null)` 返回 false
   → "未注册"要当成"默认开启"，否则永远不会去装载

**仍然存在的边界**：主进程侧的 PkgTool 壳是永久注册的（类在主 dex），
所以"关掉"= 不再绑定/不转发，插件进程可被回收；真正连壳都不留需要连工具定义也搬走。

---

## 主 dex 里没有能力代码（95.0）

14 个能力包全部从主 dex 拆出，各自一个 `assets/pkgdex/<id>.dex`：

```
core fs shell web media office app ui agent team dev author goal schedule
```

主 dex 只剩三类东西：内核与契约（`Kernel`）、宿主界面（Activity / 渲染管线 / 服务实现）、
以及装载器本身（`PkgDex` / `HostedPkg` / `RemoteCtxBridge`）。

**装载方式**

| 包 | 在哪跑 | 装载 |
|---|---|---|
| core fs shell web media office app ui agent team dev author | 主进程 | `PkgDex.loadOptional`（按开关） |
| goal schedule | `:plugin` 进程 | `HostedPkg` + IPC |

**踩过的两个坑**

1. `PkgApp*` 会连 `PkgAppearance` 一起搬走 → 启动即 `NoClassDefFoundError`
   构建脚本改成精确匹配 `^PkgX(\$|\.class$)`。
2. 独立 dex 的类属于**不同运行时包**，包私有成员访问会 `IllegalAccessError`
   （`ToolCatalog` 那次）→ 被包引用的宿主类/方法必须 public。

**真机证据**

```
kernel pkgs=26 · tools 90（拆之前也是 90）
probe fs_list/sh/app_list/ui_dump/team_list/dev_info/plugin_lint/office_read/todo -> 全 ok
```

探针说明：注册成功不等于执行成功，所以每个包都真跑了一个工具。

---

## 接别的模型（96.0）

`llm` 服务本来就只有一个很小的方法集（`complete / cancel / model / effort / contextLimit`），
换服务商原本要换实现类。实际做下来更简单：**协议相同，只换地址和模型**。

设置页「07 模型服务」提供预设：

```
DeepSeek（官方） / OpenAI / Kimi / 通义千问（兼容模式） / 智谱 GLM / 硅基流动 / 本地 Ollama / 自定义
```

两个要点：

1. **地址**：`base_url` 决定打到哪家，`/chat/completions` 是 OpenAI 的通用路径。
2. **专有字段**：本客户端默认会发 `thinking` / `reasoning_effort` / `stream_options`，
   只有 DeepSeek 认。`LlmCfg.extras()` 按服务商决定发不发——别家一律不发，兼容性优先。

### 单价随服务商变（96.1）

成本按"命中输入 / 未命中输入 / 输出"三档单价算。单价来源：

- DeepSeek：内置（0.006 / 0.30 / 1.20 USD 每 1M）
- 其他：**不内置假数字**，用户自己在「07 模型服务 → 填单价」里填；没填就显示 `—（未填单价）`
- 余额查询只有 DeepSeek 有（`/user/balance` 是它家私有接口），换别家直接显示"用不了余额查询"

真机验证：

```
price -> 未知单价 priced=false cost=-1.0 / deepseek 100万输出=$1.200
```

真机验证（假服务 + adb reverse）：

```
llm alt   -> 回包「你好，来自假服务」(finish=stop)
假服务收到: path=/v1/chat/completions model=gpt-4o-mini stream=true thinking=false auth=yes
```

---

# 边界（2026-12 更新）

上面那部分讲内核怎么设计。这一节讲**现在这条线画在哪**，以及搬代码时要过哪几道关。

## 宿主保留什么

三样，且只有三样是有意保留的：

| 保留的东西 | 为什么不能外包 |
|---|---|
| **Agent 循环** | 循环一旦可替换，就没有可信的执行者了 —— 包可以关掉闸门、改审计、自己调度自己 |
| **策略与内核**（`Policy` / `Kernel` / 各 Bridge） | fail-safe 面：闸门必须先于插件存在，且插件不能扩大自己的权限 |
| **渲染原语**（`Kernel.Rows` / `DossierDialog` / `Activity` 壳） | 包拿到的是"能画什么"，不是 Activity 实例 |

`MainActivity` / `SettingsActivity` 里剩下的界面拼装**属于历史遗留，不是设计意图** —— 它们在往包里搬，只是还没搬完。

## 包里有什么

29 个 dex 包；94 个工具**全部**由包提供（宿主里一个工具定义都没有）。

界面上已经包驱动的：气泡、输入坞、工具行措辞与样式、文件卡片、空状态、抽屉条目、
设置各节、配色与字号、顶栏状态位（`Ext.STATUS`）。

还在宿主里的界面：窗口布局本身（`buildUi` 的收口部分）、对话流的组装顺序与滚动、抽屉外壳。
（顶栏、空状态、文件卡、工具行措辞已经进包。）

## 桥的模式

包看得见宿主（父加载器），**宿主看不见包里的类**。所以每次都走同一套路：
宿主定义接口 + 持有者，包在 `install()` 里注册实现，调用点改为经过接口。

```java
// 宿主
public interface Impl { String write(Context c, String format, String path, String spec); }
private static volatile Impl impl;
public static void set(Impl i) { impl = i; }

// 包
OfficeBridge.set(new OfficeImpl());
```

门面保留原静态签名（`Office.write(...)`），这样 40+ 个调用点一行都不用改。

现有的桥：`LlmBridge`、`DshBridge`、`OfficeBridge`、`ChatUi`（经 `Skin.chat`）、`Ext.status`。

## 搬一块进包的清单

1. **量依赖**：数出这块代码调用了宿主哪几个方法（通常 3–6 个）。超过 10 个说明还没找到接缝。
2. **定接口**：那几个方法做成 `XxxCtx`，跟着 `Context` 一起传进去。
3. **转换**：`this` → `c`，`dp()` → `ctx.dp()`，Activity 专属方法（`getColor`/`toast`）→ `c.` 或 `ctx.`。
4. **补 import**：包是独立编译单元，`File` / `TypedValue` / `Typeface` 不会自动带过去。
5. **宿主留门面**：原方法变成一行转发，签名不变。
6. **公开被用到的成员**：包会用到的构造器/方法必须 `public`。
7. **bump `versionCode`**（或让 dex 缓存带上内容哈希 —— 现在已经带了）。
8. **真机验证**：编译通过不算数。

## 哪些搬不动（实测记录）

不是所有界面都能搬。判据是**它有没有直接调 Activity 的方法**：

| 试过的 | 结果 |
|---|---|
| 文件卡片、空状态、顶栏、状态条、思考块、错误/提示行、工具措辞 | ✅ 搬了，真机验证 |
| 首启配 key 屏 | ✅ 搬了（补了"先装包再显示"的兜底） |
| **设置里那三个插件弹窗（285 行）** | ❌ **撤回**。`recreate()` / `runOnUiThread()` / `getResources()` 是 Activity 专属；把它们全塞进 ctx，ctx 就成了 `SettingsActivity` 的复制品 —— 和包化的目的相反。一次尝试撞了 61 个编译错误。 |
| 抽屉（`refreshDrawer`，227 行） | ❌ 未搬。依赖 11 个宿主方法，超过"超过 10 个说明没找到接缝"这条线。 |

**结论**：能搬的是"渲染一个视图"的代码（给 Context + 少量回调就行）；
搬不动的是"驱动一个 Activity"的代码（它需要的是 Activity 本身，不是 Context）。

搬到这一步，剩下的界面基本都是后者。硬搬只会把宿主复制一份到包里，行数没少、理解成本翻倍。

## 跨加载器的教训（11 次）

同一个包名不等于同一个运行时包：**不同 ClassLoader = 不同包**，`package-private` 一律 `IllegalAccessError`。

踩过的：`PluginHooks.consented`、`UiPlugins.installed`、`EnvSetup.canListApps`、`LlmCfg$Provider`、
`SettingsActivity.confirmDshPub`、`DossierDialog.onNegative`、`LlmCfg$Model.hasEffort`、
`DossierDialog.withNeutral`、`Plugin.insideWorkspace`、`PluginHooks.sha256Of`、`Skin$TicksView.<init>`。

两道守卫（`build-apk.ps1`）：

- **4 空格缩进的成员没写 `public` → 构建失败**
- **8 空格缩进（嵌套类）→ 警告**，只认"构造器 / 方法声明"的形状，避免匿名类误报

另一类不是可见性、但同样致命：**dex 缓存**。早先只按 `versionCode` 缓存，
改了接口忘了 bump → 装了新包却跑旧实现，真机上表现为 `AbstractMethodError`。
现在缓存名带 dex 内容哈希，这一类错误从机制上消失。

## 现状

| | 数字 |
|---|---|
| 包 | 32 个文件 / 8,243 行 |
| 宿主 | 约 37,300 行（`MainActivity` 5,700、`Agent` 2,111，其余为内核/运行时/设置壳） |
| dex 包 | 29 |
| 工具 | 94 个，100% 由包提供 |


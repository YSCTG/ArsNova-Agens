# 02 · 架构

## 分层

```
┌─────────────────────────────────────────────────────────────┐
│  宿主 (classes.dex)                                          │
│                                                              │
│  MainActivity      窗口：对话容器、会话管理、事件分发          │
│  Agent             循环：模型往返、工具调度、压缩、守卫        │
│  DeepSeekClient    传输：SSE 流、推理档、用量计费              │
│  Policy / Kernel   闸门与注册表（fail-safe 面）               │
│  *Bridge           包的接入点（接口 + 持有者）                 │
└───────────────┬─────────────────────────────────────────────┘
                │  桥（只有接口）
┌───────────────▼─────────────────────────────────────────────┐
│  能力包 (29 个独立 dex，各自 DexClassLoader)                  │
│                                                              │
│  PkgShell PkgFs PkgWeb PkgApp PkgUi PkgOffice PkgMedia …     │
│  PkgAgent PkgTeam PkgGoal PkgSchedule PkgRelay PkgGuard …    │
│  PkgChat  PkgAppearance  PkgLlm  PkgImport  PkgPlugins …     │
│                                                              │
│  每个包：声明 id / 名称 / 工具 / 设置节 / 依赖 / 配置 schema   │
└──────────────────────────────────────────────────────────────┘
```

**方向是单向的**：包看得见宿主（父加载器），宿主看不见包里的类。
所以每一次调用都要过桥。

## 一个包长什么样

```java
Kernel.Pkg p = new Kernel.Pkg("fs", "文件");
p.version = "1.0";
p.hint = "读、写、编辑、搜索";
p.requires.add("core");               // 依赖另一个包
p.tools.add(new Read());              // 工具实现就在包里
p.sections.add(new FsSection());      // 可选：往设置页加一节
Kernel.register(p);
```

`Kernel.register` 做三件事：登记归属（哪个工具属于哪个包）、接上生命周期（关掉就不进清单也调不到）、
把设置节交给渲染层。

## 桥

宿主在宿主侧定义接口，包在 `install()` 里注册实现：

```java
// 宿主
public interface Impl { String write(Context c, String format, String path, String spec); }
private static volatile Impl impl;
public static void set(Impl i) { impl = i; }        // 包调用
public static String write(...) { return impl.write(...); }   // 调用点用这个
```

现有桥：

| 桥 | 实现方 | 宿主用途 |
|---|---|---|
| `LlmBridge` | `llm` | 模型调用与 key |
| `DshBridge` | `import` | Cordis 插件的装/卸/postinstall |
| `OfficeBridge` | `office` | 文档引擎（约 3.9k 行在包里） |
| `SelfCheckBridge` | `devtools` | 端上自检 |
| `SetupBridge` | `llm` | 首启配 key 那一屏 |
| `ChatUi` / `Skin.ui` | `chat` / `appearance` | 界面渲染 |

**门面技巧**：`Office.java` 保留原来的静态签名、内部转发给桥。
这样 40+ 个调用点一行都不用改，实现却已经搬进包。

## 一次请求的完整链路

```
用户输入
  └─▶ MainActivity.onSend
        └─▶ Agent.run(userText)
              ├─ 组装系统提示（各包通过 Ext.PROMPT 贡献）
              ├─ 工具清单（Kernel.tools，按包开关与能力档过滤）
              ├─ DeepSeekClient.chat  ──SSE──▶ 模型
              ├─ 收到 tool_call
              │    └─ Kernel.call(name, args, ctx)
              │         ├─ Policy.decide(capability)   ← 闸门
              │         ├─ 包里的工具实现执行
              │         └─ 审计记录（哈希链）
              ├─ 结果回填进消息，继续下一轮
              └─ 直到没有 tool_call
        └─▶ 界面：助手块 / 工具行 / 文件卡（全部由包渲染）
```

## 为什么循环不外包

循环（`Agent`）、策略（`Policy`）、内核（`Kernel`）、装载器（`Plugin`）**故意留在宿主**：

如果循环本身是可替换的包，一个包就能关掉闸门、改审计、自己调度自己 —— 那就没有可信的执行者了。
这是微内核的取舍：**内核小、不可包化；能力全在包外。**

## 代码体量

| | 行数 | 说明 |
|---|---:|---|
| 包内 | ~14,400 | 28 个 `Pkg*` + 搬进包里的引擎类 |
| 宿主 | ~31,700 | 其中 `MainActivity` 5.6k、`Agent` 2.1k，其余是内核/运行时/设置壳 |

界面层的现状：**你看到的每个像素都由包决定**（顶栏、状态条、气泡、输入坞、工具行、
文件卡、思考块、空状态、首启屏、配色），宿主只决定顺序与时机。
详细判据见 [07-contributing](07-contributing.md#哪些搬不动)。

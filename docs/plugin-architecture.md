# 插件化架构

> 目标：界面和能力的扩展不再靠改 `MainActivity`，而是**注册贡献**。
> 现在侧栏、设置页、独立面板、系统提示、工具清单这五处都由扩展点驱动。

## 一眼看懂

```
插件 manifest ─┐
                ├─→ Ext（注册表） ─→ 宿主渲染 / Agent 消费
App 内置代码 ──┘
```

四个文件，一个方向，没有反向依赖：

| 文件 | 职责 | 不做什么 |
|---|---|---|
| `Ext.java` | 扩展点定义、注册/注销/列举、manifest 解析 | 不碰 View，不认识 Activity |
| `ExtRenderer.java` | 遍历贡献、调宿主的行工厂、宿主动作分发 | 不决定行长什么样 |
| `Builtins.java` | 内置贡献的唯一注册处（幂等） | 不持有 Activity |
| `PanelActivity.java` | 面板宿主（WebView + `DSH` JS 桥） | 不认识插件来源 |

宿主（`MainActivity` / `SettingsActivity`）只提供两样东西：**行怎么画**、**宿主动作怎么执行**。

## 扩展点

| 扩展点 | 宿主 | 贡献是 |
|---|---|---|
| `sidebar` | 侧栏 | 一条可点的行 |
| `settings` | 设置页 | 一条可点的行 |
| `panel` | PanelActivity | 一整页 HTML |
| `prompt` | Agent 系统提示 | 一段文字 |
| `tool` | 工具清单（`Ext.toolNames()`） | 一个工具名 + 说明 |
| `message` | 聊天消息 | 按角色/内容匹配后，在气泡上方加一枚标签 |

`prompt` 和 `tool` 是"数据型"的：宿主不渲染界面，而是读文本/清单。

## 声明格式

```json
{
  "id": "sample.quick",
  "contributes": {
    "panel": [
      { "id": "hello", "title": "示例面板", "html": "<h2>…</h2>" }
    ],
    "sidebar": [
      { "id": "openHello", "label": "示例面板", "subtitle": "插件贡献的侧栏条目",
        "action": { "type": "panel", "panel": "hello" } }
    ],
    "settings": [
      { "id": "setHello", "label": "示例插件设置",
        "action": { "type": "toast", "text": "来自插件" } }
    ],
    "prompt": [
      { "id": "hint", "text": "需要演示时可以让用户打开示例面板。" }
    ]
  }
}
```

`action.type` 目前支持：

| type | 行为 |
|---|---|
| `panel` | 打开本插件的某个面板（`panel` 字段填面板 id） |
| `toast` | 弹一条提示（`text`） |
| `host` | 回到宿主动作（`name`，见 `Builtins.ACTION_*`） |
| `tool` | 占位（提示"调用插件工具 xxx"） |

## 生命周期

| 时机 | 发生什么 |
|---|---|
| App 启动 | `Builtins.registerOnce()` + 已启用插件 `registerContributions` |
| 插件启用/停用 | `Plugin.setOn` 里注册 / `Ext.unregisterPlugin` |
| 重载插件 | `Plugin.reload(c)`：全部注销 → 重扫目录 → 重新注册 → `Skill.invalidate()` |
| 页面重建 | 宿主从 `Ext.list(point)` 重画，不需要单独通知机制 |

**注册是幂等的**：`Ext.register` 按 id 覆盖，重复调用不会长出新行（有断言守着）。

## 面板桥（`DSH.*`）

| 方法 | 权限 |
|---|---|
| `listFiles(path)` / `readFile(path)` / `writeFile(path, text)` | 限定在工作区内，越界抛异常 |
| `callTool(name, argsJson)` | **只放行 manifest 里 `bridge.tools` 声明的、且确实实现了的只读工具** |
| `toast(msg)` / `close()` | 无限制 |

`callTool` 的拒绝是可验证的：被拒时返回 `{"error":"这个面板没有调用 fs_write 的权限"}`。

## 作用域注册（避免贡献持有 Activity）

```java
Ext.registerScoped("main", contribution);   // 页面注册
Ext.releaseScope("main");                   // 页面销毁时一次性清掉
```

`ExtRenderer.releaseHost()` 会在页面 `onDestroy` 里同时摘掉宿主回调并释放作用域，
所以贡献不需要、也不应该持有 Activity 引用。

## 已知边界（更新过）

| 项 | 现在的做法 | 还是不做的事 |
|---|---|---|
| 插件能改聊天界面吗 | 能**加标签/注记**（`message` 扩展点） | 不能替换气泡、输入框、页签——那是手写 View 的核心结构 |
| 贡献能持 Activity 吗 | 不能，但有 `registerScoped`/`releaseScope` 解决生命周期 | 不允许直接把 Activity 塞进贡献（会泄漏） |
| 插件能调工具吗 | 能调**白名单内的只读工具**（`bridge.tools`） | 不能调任意工具；写操作只能走限定工作区的 `writeFile` |
| 插件崩溃会拖垮 App 吗 | Python 插件跑在**子进程**（30s 超时强杀）；面板在 WebView 渲染进程 | 没有内存/CPU 配额，也没有独立 uid 的文件隔离 |

## 加一个新扩展点的步骤

1. `Ext` 里加常量（`public static final String XXX = "xxx";`）
2. `registerFromManifest` 的遍历数组里加上它
3. 宿主侧写一个渲染/消费函数（参考 `ExtRenderer.render`）
4. 在 `Tests.java` 加一条契约断言

第 4 步不能省——扩展点的"幂等 / 排序 / 回退规则"正是最容易退化的地方。

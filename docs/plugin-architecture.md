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

## 已知边界（有意不做）

| 不做 | 原因 |
|---|---|
| 插件改聊天界面结构（气泡/输入框/页签） | 那部分是手写 View，重写风险远大于收益；面板宿主已经能承载插件自己的界面 |
| 贡献持有 Activity | 会泄漏，且注册无法幂等；统一用 `HostActions` 回调 |
| 插件直接调任意工具 | 面板桥只开放工作区读写；要更多能力得显式加桥方法 |
| 跨进程隔离 | 同进程跑，插件异常靠 try/catch 兜；没有沙箱进程 |

## 加一个新扩展点的步骤

1. `Ext` 里加常量（`public static final String XXX = "xxx";`）
2. `registerFromManifest` 的遍历数组里加上它
3. 宿主侧写一个渲染/消费函数（参考 `ExtRenderer.render`）
4. 在 `Tests.java` 加一条契约断言

第 4 步不能省——扩展点的"幂等 / 排序 / 回退规则"正是最容易退化的地方。

# 写一个插件（.anp）

插件是一个目录，里面至少有一个 `manifest.json`。放进

```
/sdcard/Android/data/com.arsnova.agens/files/plugins/<你的 id>/
```

应用启动时扫描，装上就出现在「设置 → 插件」，工具直接进模型的能力清单。

---

## 最小可用清单

```json
{
  "id": "com.example.weather",
  "name": "天气",
  "version": "1.0",
  "description": "查某个城市的天气",
  "capabilities": ["net.fetch"],
  "tools": [
    {
      "name": "weather_now",
      "description": "查指定城市的当前天气",
      "impl": { "kind": "http", "url": "https://wttr.in/${city}?format=3" }
    }
  ]
}
```

`${city}` 会被模型传的参数替换。这个例子其实是可用的。

---

## 清单字段

| 字段 | 必填 | 说明 |
|---|---|---|
| `id` | ✅ | 唯一标识，字母数字加 `. _ -`。建议反向域名 |
| `name` | | 显示名，缺省用 id |
| `version` | | 字符串，缺省 `1.0` |
| `capabilities` | ✅ | 申请的能力，必须是本文档列出的名字；**没申请的能力用不了** |
| `tools` | | 工具数组（和 `skills` / `panels` 至少有一个） |
| `skills` | | 技能数组 |
| `panels` | | 面板数组（纯界面插件不提供工具也行） |

## 工具字段

| 字段 | 必填 | 说明 |
|---|---|---|
| `name` | ✅ | 小写字母、数字、下划线。**别和内置工具重名** |
| `description` | 强烈建议 | 模型靠它决定什么时候用、怎么填参数 |
| `schema` | | 指向一个 JSON Schema 文件名（相对插件目录）；不给就是空参数表 |
| `impl` | ✅ | 实现，见下 |

## 五种动作

### 1. `http` — 抓一个网址

```json
{ "kind": "http", "url": "https://api.example.com/v1/q?q=${query}" }
```

需要能力 `net.fetch`。参数替换用 `${参数名}`。

### 2. `app` — 启动一个应用

```json
{ "kind": "app", "package": "com.android.settings" }
```

需要能力 `app.launch`。

### 3. `file` — 读工作区里的文件

```json
{ "kind": "file", "path": "${path}" }
```

需要能力 `fs.read`。只能读工作区内的路径。

### 4. `html` — 渲染一张卡片

```json
{ "kind": "html", "html": "<h1>${title}</h1>" }
```

需要能力 `agent.render`。用来把结果**画出来**，而不是返回一段文本。

### 5. `python` — 跑一段 Python

```json
{ "kind": "python", "code": "print(sum(range(10)))" }
```

需要能力 `shell`。也可以 `"file": "scripts/x.py"` 指向插件目录里的脚本。

---

## 能力（capabilities）清单

申请什么用什么，多申请没意义，少申请直接报错。

| 能力 | 含义 |
|---|---|
| `net.fetch` | 访问网络 |
| `fs.read` / `fs.write` | 读 / 写工作区文件 |
| `shell` | 执行命令或脚本 |
| `app.launch` / `app.list` | 启动应用 / 列应用 |
| `agent.render` | 渲染界面卡片 |
| `mcp.call` | 调用 MCP 服务器 |
| `ui.inspect` / `ui.act` | 读界面 / 操作界面（无障碍） |
| `notify` | 发通知 |

完整列表见 `Policy.java`；写错名字会被拒绝装载，并告诉你哪个不认识。

---

## 自查：别靠猜

装之前先让应用检查一遍。对模型说：

> 用 plugin_inspect 检查一下 com.example.weather

```json
{ "lint": "com.example.weather" }
```

它会逐条列出问题：

```
✗ tools[0].impl.kind：不支持的动作 "fetch"（可用：http / app / file / html / python）
✗ tools[0]：http 动作需要申请能力 net.fetch
✗ capabilities：不认识的能力 "network"
! tools[0]：建议写 description——模型靠它决定什么时候用

有 3 个致命问题，会被拒绝装载。
```

`✗` 是致命问题（拒绝装载），`!` 是建议（照常装载）。

---

## 常见错误

| 现象 | 原因 |
|---|---|
| 装上没反应 | `capabilities` 没申请对应能力，或工具名和内置重名 |
| 模型不知道什么时候用 | 没写 `description` |
| 参数全是空的 | 没给 `schema`，或 schema 文件路径写错 |
| 直接不出现 | `id` 重复、申请了不存在的能力、或什么也没提供 |

---

## 插件与内置能力同权

装上的插件在「设置 → 能力包」里是一个独立的包（`插件 · v1.0 · N 个工具`），和内置的 13 个包完全一样：

- 能关（关掉后它的工具从清单消失、调用被拒）
- 有归属（`plugin_inspect` / 对账脚本能查）
- 走同一套权限闸门（不是插件自己说了算）

---

## 一句话

**能声明出来的能力就是插件。** 五种动作覆盖不了的需求，才需要写 Java。

---

## 作者工具链（91.0 起，全在手机上）

不需要电脑，四步在 App 里就能走完：

```
plugin_new   {"id":"my.tools","name":"我的工具"}   → 生成骨架（manifest + 示例工具 + README）
plugin_lint  {"id":"my.tools"}                     → 检查清单（致命问题拦住后续步骤）
plugin_pack  {"id":"my.tools"}                     → 打包成 my.tools.anp（放在工作区）
plugin_sign{"id":"com.example.uiplug"}           → 给 .dex 界面插件签名并写回 plugin.json
```

`plugin_new` 生成的目录结构：

```
plugins/my.tools/
├── manifest.json        清单：id / name / version / capabilities / tools
├── tools/fetch_page.json 工具参数 schema
├── README.md
└── skills/              可选，技能说明
```

`plugin_lint` 的能力名白名单与 `impl.kind` 合法值都以本文件前面几节为准；
`plugin_pack` 遇到致命问题会**拒绝打包**，不会产出装不上的包。

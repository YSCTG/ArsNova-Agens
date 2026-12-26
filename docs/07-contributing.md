# 07 · 二次开发

## 加一个工具（最常见）

工具住在包里。不要往宿主加。

```java
// android/src/com/arsnova/agens/PkgFs.java
static final class Touch extends Kernel.PkgTool {
    public String name() { return "fs_touch"; }
    public String capability() { return "fs.write"; }          // 必须已在 Policy 表里
    public String description() { return "建一个空文件"; }
    public JSONObject schema() throws Exception {
        return ToolCatalog.schema(ToolCatalog.props(
                new String[]{"path"}, new String[]{"string"}, new String[]{"路径"}),
                new String[]{"path"});
    }
    public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
        android.content.File f = new File(ctx.workspace(), a.optString("path"));
        ...
    }
}
```

然后在 `install()` 里 `p.tools.add(new Touch());`。

**四条硬要求**：

1. **能力必须已在 `Policy` 里注册** —— 未知能力一律 DENY，工具会静默失效
2. **实现里不要碰 Activity** —— 你只有 `Kernel.Ctx`（Context / 工作区 / gate / onTool…）
3. **文件路径必须规范化** —— 工作区包含检查、压缩包条目检查
4. **`capability()` 必须如实声明** —— 闸门在 `Kernel.call` 分发口按它统一执行（不用自己写
   `ctx.gate` 也拦得住）；写文件的工具别声明成 `fs.read`，跑外部来源脚本用 `code.exec`。
   确认框里的"对象"默认取参数里的 `path` / `url` / `command`

## 加一个包

1. 写 `PkgXxx.java`，注册 `Kernel.Pkg`
2. 在 `Pkgs.java` 的 `dexPkgs` 表里加一行
3. 在 `build-apk.ps1` 的 `$optPkgs` 里加一行（`Name` / `Dex` / 可选 `Extra`）
4. 构建 → 真机确认 `dex trace: 装载成功 xxx`

## 把一块界面搬进包

**判据：它是在"渲染一个视图"，还是在"驱动一个 Activity"。**

前者能搬，后者搬不动（见文末）。

### 清单

1. **量依赖**：数出这块代码调用了宿主哪几个方法。**超过 10 个就说明没找到接缝**，别硬搬。
2. **定接口**：那几个方法做成 `XxxCtx`，和 `Context` 一起传进去。
3. **转换**：`this` → `c`；`dp()` → `ctx.dp()`；`getColor()`/`toast()` → `c.` 或 `ctx.`。
4. **把宿主字段改成局部变量** —— 搬过去的代码如果引用宿主字段（`headerTitle`、`chipCtx`…），
   在包里必须声明成方法内局部变量。**这一步漏了会报"找不到符号"，已经踩过三次。**
5. **补 import**：包是独立编译单元，`File` / `TypedValue` / `Typeface` / `DialogInterface` 不会自动带过来。
6. **公开被用到的成员**：宿主里包要用的构造器/方法必须 `public`（守卫会拦 4 空格那层）。
7. **宿主留门面**：原方法变成一行转发，签名不变 —— 调用点就不用改。
8. **bump `versionCode`**（或确认 dex 缓存带内容哈希 —— 现在带了，但别依赖它）。
9. **真机验证**：编译通过不算数，走一遍真实交互。

### 现成的桥

| 场景 | 用哪个 |
|---|---|
| 宿主有一组静态方法要给包用 | 新建 `XxxBridge`（接口 + 持有者，见 `OfficeBridge`） |
| 界面渲染 | 扩 `ChatUi` / `Skin.ui`（宿主接口，包实现） |
| 往界面挂东西 | `Ext.register(...)`：`SIDEBAR` `SETTINGS` `TOOLSTYLE` `STATUS` `PROMPT` `PANEL` |
| 设置页加一节 | `p.sections.add(...)`，实现 `Kernel.SettingsSection` |

### 哪些搬不动（实测记录）

| 试过的 | 结果 |
|---|---|
| 文件卡片、空状态、顶栏、状态条、思考块、错误/提示行、工具措辞、首启配 key 屏 | ✅ 搬了，真机验证 |
| **设置里那三个插件弹窗（285 行）** | ❌ 撤回。`recreate()` / `runOnUiThread()` / `getResources()` 是 Activity 专属；全塞进 ctx，ctx 就变成 `SettingsActivity` 的复制品。一次尝试 61 个编译错误。 |
| 抽屉（`refreshDrawer`，227 行） | ❌ 未搬。依赖 11 个宿主方法，超过那条线。 |

**结论**：能搬的是"渲染一个视图"的代码（Context + 少量回调就够）；
搬不动的是"驱动一个 Activity"的代码（它要的是 Activity 本身，不是 Context）。
硬搬只会把宿主复制一份到包里 —— 行数没少，理解成本翻倍。

## 跨加载器的硬约束

不同 `DexClassLoader` = 不同运行时包：**`package-private` 一律 `IllegalAccessError`**。

已经踩过 11 次：`PluginHooks.consented`、`UiPlugins.installed`、`EnvSetup.canListApps`、
`LlmCfg$Provider`、`SettingsActivity.confirmDshPub`、`DossierDialog.onNegative`、
`LlmCfg$Model.hasEffort`、`DossierDialog.withNeutral`、`Plugin.insideWorkspace`、
`PluginHooks.sha256Of`、`Skin$TicksView.<init>`。

守卫只能拦住 4 空格那一层（会构建失败）；8 空格的嵌套类只警告，所以——
**新增嵌套类、并且打算给包用时，自己先把构造器写成 `public`。**

## 另一个致命但不在可见性上的坑：dex 缓存

`PkgDex` 曾按 `<包名>-<versionCode>.dex` 缓存。改了接口但忘了 bump 版本号，
App 会继续跑旧 dex，表现为 `AbstractMethodError`，而且只有触发那个操作才崩。

现在缓存名带 dex 内容哈希（`<包名>-<versionCode>-<hash8>.dex`），这类错误从机制上消失。

## 写插件（外部）

- **`.anp`**：自研格式，脚本按 sha256 取同意
- **Cordis / npm**：真第三方包，端上用 esbuild 打包或 node strip-types 直接跑
- **市场**：目录条目 + 钩子；启用时记录同意，之后才允许钩子运行

详见 [03 包与工具](packages.md) 与 [04 安全](04-security.md#五插件信任)。

## 调试清单

```bash
adb logcat -s ARN:* ARNSTART:*        # 应用日志
adb shell run-as com.arsnova.agens cat files/logs/dex-trace.log   # dex 装载追踪（debug 包；诊断日志仍在 /sdcard/Download/pdftest.log）
```

自检：`dev_selfcheck` 工具，或设置里跑一次 —— 29 项端上断言。

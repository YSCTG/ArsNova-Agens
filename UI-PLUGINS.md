# 原生 UI 插件（.dex）

「一切皆插件」最后一块：**插件能提供真正的 Android 界面**，不是网页。

真机验证过的输出：

```
uiplug    -> 1 个
  com.example.uiplug → android.widget.ScrollView
```

宿主用 `DexClassLoader` 加载插件的 `classes.dex`，实例化它的类，调用 `build()`，
拿到一个原生 View 塞进侧栏或全屏显示。

---

## 目录结构

```
<应用私有目录>/files/uiplugins/<id>/
    plugin.json      {"id":"…","title":"…","subtitle":"…","class":"com.x.Y","api":1}
    classes.dex      插件代码（javac + d8 产物）
```

`<id>` 要和 `plugin.json` 里的 `id` 一致；`class` 是实现了 `UiPlugin` 的全限定类名。

---

## 契约

```java
public interface UiPlugin {
    int api();                                    // 目前只有 1
    String id();
    String title();
    String subtitle();
    View build(Context context, JSONObject props); // props 里有 workspace
}
```

- **api 不匹配会被拒绝**（宿主只认 1），日志里说明原因，不会崩
- `build()` 抛异常 → 宿主显示错误信息，不影响其他功能
- 返回 `null` → 显示"这次没有内容"

---

## 写一个插件（三步）

```bash
# 1. 编译（把宿主 APK 的 classes 当 classpath，拿到 UiPlugin 接口）
javac -source 8 -target 8 -bootclasspath android.jar \
      -classpath "android.jar:ArsNovaAgens-classes" \
      -d out MyPlugin.java

# 2. 转 dex
d8 --lib android.jar --classpath ArsNovaAgens-classes --min-api 21 \
   --output dex out/com/example/MyPlugin.class

# 3. 放进设备
adb push dex/classes.dex /sdcard/…/uiplugins/com.example.my/
adb push plugin.json     /sdcard/…/uiplugins/com.example.my/
```

重启应用，侧栏会出现一行「你的标题」，点开就是你的界面。

---

## 能画什么

**任意原生控件**：`TextView`、`ListView`、`RecyclerView`、`WebView`、甚至再嵌一个 `SurfaceView`。
插件拿到的是 `Context`，画法完全由它决定——这就和内置界面**同权**了。

示例插件（随 App 分发的 `com.example.uiplug`）画了一张卡片：自定义圆角、
描边、橙色标题，全部是代码画出来的原生 View。

---

## 安全：必须知道的三件事

**1. 同进程、同权限。**
插件代码和主程序跑在一个进程里，用它的一切权限。我们的 `gate` / `Policy` 拦的是
**工具调用**，拦不住插件自己 `Runtime.exec`。

> 装一个 UI 插件 ≈ 信任它的作者。这和装一个 APK 的风险量级相同。

**2. 类不会卸载。**
ART 里 `DexClassLoader` 加载的类会活到进程结束。插件更新后需要重启 App。

**3. 没有签名校验（目前）。**
只检查 `api()` 版本。要更安全，下一步做：
- 插件包必须带签名，宿主用 `PackageManager` 或 `Signature` 校验
- 或把插件跑在 `android:process=":plugin"` 里，通过 IPC 传界面描述

---

## 与桌面版的对齐程度

| | 桌面版 | 这里 |
|---|---|---|
| 界面由插件提供 | ✅ JS/React | ✅ 原生 View |
| 动态加载 | ✅ `import()` | ✅ `DexClassLoader` |
| 热更新 | ✅ | ⚠️ 需重启 |
| 沙箱 | 渲染进程隔离 | ❌ 同进程（可加独立进程） |
| 语言 | JavaScript | Java/Kotlin（编译成 dex） |

**结论：能力上对齐了，安全性上桌面版更好（它天然有进程隔离）。**
要补齐这一条，下一步是把插件挪进 `:plugin` 进程。

---

## 内置示例怎么来的

`android/assets/uiplug-sample/` 里有 `classes.dex` + `plugin.json`，
首次运行时由 `UiPlugins.installSample()` 解到私有目录。它是活的参考实现：

```
build/uiplug-sample/SampleUiPlugin.java
```

改它、重新 javac + d8、放回 assets，就是你的第一个插件。

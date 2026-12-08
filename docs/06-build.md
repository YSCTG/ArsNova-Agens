# 06 · 构建与发布

没有 Gradle，没有 AndroidX，没有第三方 SDK。APK 是手拼的。

## 构建链

```
aapt2 compile  →  aapt2 link  →  javac  →  d8  →  zipalign  →  apksigner
```

```powershell
. .\tools\env.ps1      # 指向 JDK 与 Android SDK build-tools
.\build-apk.ps1        # 产出 ArsNovaAgens.apk + SHA256SUMS
```

单次构建约 5–8 分钟，产物约 194 MB（其中 `assets/tools.zip` 是终端与 Python 运行时）。

## 包的 dex 拆分

`build-apk.ps1` 里一张表决定某个类去哪个 dex：

```powershell
@{ Name = "PkgOffice"; Dex = "office"; Extra = @("OfficeImpl","DocxRich","PptxRich","XlsxRich") }
```

- `Name`：包的主类（前缀匹配，带 `$内部类`）
- `Extra`：跟着这个包一起搬走的类（引擎、写手等）

**注意**：`Extra` 的匹配是 `^(PkgOffice|OfficeImpl|…)(\$|\.class$)`，
不能写成 `PkgOffice*` —— 那会把 `PkgAppearance` 也搬走（踩过）。

## 两道构建期守卫

| 守卫 | 规则 |
|---|---|
| 可见性 | 会被 dex 包直接调用的宿主类，4 空格缩进的成员必须 `public`，否则**构建失败** |
| 嵌套类 | 8 空格缩进（嵌套类成员）只警告，且只认"构造器 / 方法声明"的形状 |

为什么：不同 `DexClassLoader` = 不同运行时包，`package-private` 一律 `IllegalAccessError`。
这类错误编译期发现不了，只在真机某个操作上炸。目前已经踩过 11 次。

## 版本位（四处，必须一起改）

| 位置 | 内容 |
|---|---|
| `android/AndroidManifest.xml` | `versionName` + `versionCode` |
| `update.json` | `version` / `apk` / `size` / `sha256` / `notes` |
| `android/src/.../AbTools.java` | 工具链下载地址里的版本号 |

## 产物校验

构建脚本自动做两件事：

1. 算 APK 的 SHA-256，写进 `update.json` 的 `sha256`
2. 生成 `SHA256SUMS`

App 侧的更新器：下载后校验、**缓存复用时也校验**；不匹配删包拒装；
清单里没有哈希时默认不装（可在设置里允许无校验更新）。

> 为什么必须这么严：APK 从镜像或代理下载，任何一跳都能换成另一个包；
> Android 安装器只拦"签名不同"，换成同签名的包它照装不误。

## 发布

```powershell
gh release create v101.99 ArsNovaAgens.apk SHA256SUMS -t "ArsNova Agens 101.99" -F notes.md
```

发完核对一次：把 APK 从 release 下回来算哈希，和 `SHA256SUMS` 比对。

## 本地调试

```bash
adb install -r ArsNovaAgens.apk            # 永远用 -r，别 uninstall（会丢用户数据）
adb shell am start -n com.arsnova.agens/.MainActivity
adb shell am start -n com.arsnova.agens/.StartupActivity --ez showkey true   # 强制显示配 key 屏
adb logcat -s ARNSTART:* ARN:*
```

包装载日志：`/sdcard/Download/pdftest.log` 里的 `dex trace: 装载成功 <id>`。

## 依赖清单

| 文件 | 大小 | 用途 | 在仓库里？ |
|---|---|---|---|
| `assets/tools.zip` | 65 MB | Termux aarch64 二进制：git、gh、curl、jq、node | 需自行组装 |
| `assets/py_stdlib.zip` | 4.8 MB | CPython 3.14 标准库 | ✅ |
| `native/arm64-v8a/libpython3.14.so` | 5.7 MB | CPython 解释器 | ✅ |
| `assets/cordis/` | 小 | Cordis 运行时（生态插件用） | ✅ |
| `assets/esbuild/` | 11 MB | 端上打包 TS/依赖 | ✅ |

解释器为什么是 `lib*.so`：从 `targetSdk 29` 起 Android 不允许 `execve` App 数据目录里的文件，
`nativeLibraryDir` 是唯一仍允许执行的私有路径。

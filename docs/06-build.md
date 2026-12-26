# 06 · 构建与发布

没有 Gradle，没有 AndroidX，没有第三方 SDK。APK 是手拼的。

## 构建链

```
aapt2 compile  →  aapt2 link  →  javac  →  d8  →  zipalign  →  apksigner
```

```powershell
pwsh -NoProfile -File .\build-apk.ps1   # 产出 ArsNovaAgens.apk + build/apk/SHA256SUMS（需 PowerShell 7）
```

单次构建约 5–8 分钟，产物约 194 MB（其中 `assets/tools.zip` 是终端与 Python 运行时）。

前置条件：**PowerShell 7**（脚本是 UTF-8，`pwsh -NoProfile -File ...`）、JDK 17、Android SDK（`platforms/android-35`、`build-tools/34.0.0`）。工具链按 `-Toolchain <目录>` / `$env:DSHS_TOOLCHAIN` / `<repo>/toolchain` / 同级 `dsh-mobile/toolchain` 查找，也可以直接设 `JAVA_HOME` + `ANDROID_HOME`。干净克隆先跑 `tools/fetch-lok.ps1`（LibreOffice 引擎，固定 SHA-256）并备好 `assets/tools.zip` —— 缺件时构建默认失败（`-AllowMissing` 才放行减配包），`release.ps1` 会拒绝缺 `liblo-native-code.so` / `assets/pkgdex` 的包。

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
| 可见性 | 会被 dex 包直接调用的宿主类，4 空格缩进的成员必须 `public`，否则**构建失败**（单行方法 `void f() { … }` 也查；`synchronized (` 不再被误判为构造器） |
| 嵌套类 | 8 空格缩进（嵌套类成员）的构造器 / 方法声明同样必须 `public`，否则**构建失败**（`-cmatch` 区分大小写） |
| 签名 | 缺 `dshs.keystore` 默认**报错**（只有 `-AllowNewKey` 才生成临时新钥）；构建后核对签名证书 = 发布证书 `775f56ee…`；口令可用环境变量 `DSHS_KS_PASS` |

为什么：不同 `DexClassLoader` = 不同运行时包，`package-private` 一律 `IllegalAccessError`。
这类错误编译期发现不了，只在真机某个操作上炸。目前已经踩过 11 次。

## 版本位（必须一起改）

| 位置 | 内容 |
|---|---|
| `android/AndroidManifest.xml` | `versionName` + `versionCode` |
| `update.json` | `version` / `apk` / `size` / `sha256` / `notes`（只由 `tools/release.ps1` 改） |
| `android/src/.../AbTools.java` | 工具链兜底下载地址里的版本号（release.ps1 会把 `android/assets/abt.zip` 一起挂到该 release） |

## 产物校验

**构建不碰发布元数据。** `build-apk.ps1` 只做两件事：在末尾打印 APK 的 SHA-256，把
`SHA256SUMS` 写到 `build\apk\`；仓库里的 `update.json` / `SHA256SUMS` 是**已发布事实**，
只有 `tools/release.ps1` 能改。

> 2026-12-08 的教训：旧逻辑"构建即写 update.json"。发布 v101.96 之后本地又构建了一次
> （101.99），清单里的 sha256 被换成了这个没发布的包，而 apk 地址还指着 v101.96。
> 于是每个用户点"检查更新"都是：下 190 MB → 哈希不符 → 删包拒装。

App 侧的更新器（`Updater.java`）：清单从 master 的 `update.json` 取（jsDelivr / raw /
gh-proxy.org，取版本最高的那份；GitHub API 回退时读 asset digest），下载后校验、**缓存复用时也校验**；
不匹配删包拒装；清单和 API 都没给出哈希时默认不装。取消按钮会立即停掉下载且不安装。

> 为什么必须这么严：APK 从镜像或代理下载，任何一跳都能换成另一个包；
> Android 安装器只拦"签名不同"，换成同签名的包它照装不误。

## 发布

顺序是钉死的：**先上传，再拿线上摘要回写**。中间对不上就停手，不许写清单。

```powershell
pwsh -NoProfile -File .\build-apk.ps1                                      # 出包，记下末尾的 sha256
pwsh -NoProfile -File .\tools\release.ps1 -Tag v101.99 -Notes notes.md     # 上传 APK + SHA256SUMS → 核线上摘要 → 回写清单
git add update.json SHA256SUMS
git commit -m "构建产物：更新 update.json 与 SHA256SUMS（101.99）"
git push
pwsh -NoProfile -File .\tools\release.ps1 -Verify -Download               # 从 release 下回来重算，和清单比对
```

`release.ps1` 发版前还会自动核对（不通过就停手，不建 release）：

- APK 的签名证书 = 发布证书（`775f56ee…`，`apksigner verify --print-certs`）；
- APK 里的 `versionCode` / `versionName` 与 `AndroidManifest.xml` 一致（`aapt2 dump badging`，防止传了旧包）；
- 版本号按数字段大于 `update.json` 当前记录的版本（更新器就是这么比的）。
- APK 内必须有 `lib/arm64-v8a/liblo-native-code.so` 与 `assets/pkgdex/*.dex`（拒绝缺件包）。
- 以上任一工具（apksigner / aapt2）找不到时发版**直接失败**（要跳过须显式 `-AllowMissingTools`）。
- 构建端：`apksigner verify` 退出码非 0、或读不出证书摘要时直接 throw，不再以 `[OK]` 结束。

`release.ps1` 的两条自查：

| 命令 | 查什么 | 什么时候跑 |
|---|---|---|
| `-Verify` | 清单的 version / size / sha256 与 GitHub 上的 `digest` 是否一致（秒级，走 API） | 每次 push 完清单之后 |
| `-Verify -Download` | 把 190 MB 的包下回来真算一遍 | 发版收尾，要"最硬的证据"时 |

不一致时脚本以退出码 1 结束，并指出是"版本对不上"还是"哈希对不上"。
发版脚本自己也会在回写前比一次本地文件与线上 `digest`，不同就不写。

## 自动测试

```powershell
pwsh -NoProfile -File tools\test\run-tests.ps1     # Policy / 授权 / 版本边界 / 危险命令判定 / 取消登记 / abt 哈希 / 迁移白名单，170 条断言（纯 JVM）
```

- 对着 toolchain 的 `android.jar` 桩编译 `Policy.java` + `ToolPolicy.java` + `Run.java` + `ProcRegistry.java` + `MigratePolicy.java` + `Prefs.java` + `PolicyVsTest.java`，不需要设备（脚本会传 `-Darsnova.src=<源码目录>`，给「工具能力声明」与 `abt.zip` 哈希的源码级断言定位）。
- 真机 helper 协议测试客户端：`node tools/test/vstest.mjs <port> <token> '<json>'`（配合内置 adb 的端口转发，见 `docs/虚拟屏设计-2026-12-18.md` §10）。
- 其余（界面、vdisplay、打包）靠真机手测；构建期还有上面的可见性 / 签名守卫。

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
| `assets/tools.zip` | 65 MB | Termux aarch64 二进制：git、gh、curl、jq、node（Node.js，MIT；其余按各自许可） | 需自行组装 |
| `assets/py_stdlib.zip` | 4.8 MB | CPython 3.14 标准库 | ✅ |
| `native/arm64-v8a/libpython3.14.so` | 5.7 MB | CPython 解释器 | ✅ |
| `assets/cordis/` | 小 | Cordis 运行时（生态插件用） | ✅ |
| `assets/esbuild/` | 11 MB | esbuild 0.28.2（MIT）：端上打包 TS/依赖 | ✅ |
| `assets/npm_site.zip` | 4.2 MB | npm 12.2.3（Artistic-2.0）离线包 | ✅ |
| `assets/abt.zip` | 24.5 MB | 端上 APK 构建工具链：aapt2 / zipalign（Apache-2.0）、ecj（EPL-2.0）、d8 / apksigner（Apache-2.0）；固定 SHA-256 = `AbTools.EXPECT_SHA256` | ✅ |
| `android/lodex/classes2.dex` + `android/native/arm64-v8a/liblo-*.so` 等 + `assets/{unpack,share,program}/` | 解压约 196 MB+ | LibreOffice 引擎（LOK，MPL 2.0） | 需 `tools/fetch-lok.ps1`（固定 SHA-256 / 大小） |

解释器为什么是 `lib*.so`：从 `targetSdk 29` 起 Android 不允许 `execve` App 数据目录里的文件，
`nativeLibraryDir` 是唯一仍允许执行的私有路径。

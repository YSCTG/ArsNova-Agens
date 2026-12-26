# 06 · 构建与发布

没有 Gradle，没有 AndroidX，没有第三方 SDK。APK 是手拼的。

## 构建链

```
aapt2 compile  →  aapt2 link  →  javac  →  d8  →  zipalign  →  apksigner
```

```powershell
pwsh -NoProfile -File .\build-apk.ps1   # 产出 ArsNovaAgens.apk + build/apk/SHA256SUMS（需 PowerShell 7）
```

单次构建约 6–7 分钟（本机 2026-12-27 实测 396 秒，且同时还在做其他事；CPU 空闲时略快），产物约 **190 MB（189.7 MiB）**。体积大头是内置的 LibreOffice 引擎 `liblo-native-code.so`（解开 187 MB，压缩后在 APK 里约 71 MB）与 `assets/tools.zip`（65 MB，终端 / Node / Python 运行时）；其次是 `abt.zip`（约 23 MB）、`esbuild`（压缩后约 4 MB）、CPython 标准库与解释器等。

随包分发的预构建文件（`abt.zip`、`esbuild`、`npm_site.zip`、`py_*.zip`、`tools.zip`、`cordis/` 等）都登记在 `android/assets/SHA256SUMS` 里；构建开头逐项核对 SHA-256，不符即停（2026-12-27 起）。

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
| `android/AndroidManifest.xml` | `versionName` + `versionCode`（`versionCode` 必须严格递增） |
| `update.json` | `version` / `versionCode` / `apk` / `size` / `sha256` / `notes`（只由 `tools/release.ps1` 改） |
| `android/src/.../AbTools.java` | 工具链兜底下载地址里的版本号（release.ps1 会把 `android/assets/abt.zip` 一起挂到该 release，并校验 tag 一致） |

### 版本号规则与回滚

- **版本号方案**：不使用语义化版本（SemVer）；`versionName` 沿用 `101.x` 递增（101.100 → 101.101 …），更新器按数字段逐段比较；`versionCode` 每次发布必须严格大于上一版。`versionCode` 与 `versionName` 在 `AndroidManifest.xml` 一处为准，`update.json` 由 `release.ps1` 写入。
- **不能降级安装**：Android 安装器拒绝 `versionCode` 更小的包（`INSTALL_FAILED_VERSION_DOWNGRADE`），App 内更新器也会删掉 `got <= cur` 的包。所以**不能用旧 APK 覆盖安装来"回滚"**，`adb install -r -d` 只是调试手段（下次检查更新还会装回新版）。
- **正确回滚方式**：从要回到的那个提交/标签重新构建出 APK，把 `AndroidManifest.xml` 的 `versionCode` 设为**大于**当前线上版本的数、`versionName` 设为新的修订号（如 `101.101`），走正常 `tools/release.ps1` 流程发布——对外是一个"包含回退修复"的新版本，而不是版本号倒退。
- 若问题只在 `update.json`/发布物：用 `tools/release.ps1 -Verify -Download` 确认线上事实，再决定是重发同内容的新 `versionCode` 版本还是删 release 重来（删 release 会让已下载旧 `update.json` 的客户端拉不到包，优先发新版本）。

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
- 版本号按数字段大于 `update.json` 当前记录的版本（更新器就是这么比的）；
- `versionCode` 大于 `update.json` 上一版记录的 `versionCode`（2026-12-27 起清单写入 `versionCode`；只改 `versionName` 漏 bump `versionCode` 会被拦下，否则用户下完 ~190 MB 才被拒装）；
- `AbTools.java` 里 `abt.zip` 兜底下载地址的 tag 等于本次发布 tag；
- `android/assets/SHA256SUMS` 资产清单与 `android/assets/abt.zip` 一致；
- `SHA256SUMS` 先写到 `build\release\SHA256SUMS` 暂存并随 release 上传，线上 `digest` 核对通过后才覆盖仓库里的 `SHA256SUMS`（release 失败不再留下脏工作区）；
- APK 内必须有 `lib/arm64-v8a/liblo-native-code.so` 与 `assets/pkgdex/*.dex`（拒绝缺件包）。
- 以上任一工具（apksigner / aapt2）找不到时发版**直接失败**（要跳过须显式 `-AllowMissingTools`）。
- 构建端：`apksigner verify` 退出码非 0、或读不出证书摘要时直接 throw，不再以 `[OK]` 结束。

`release.ps1` 的两条自查：

| 命令 | 查什么 | 什么时候跑 |
|---|---|---|
| `-Verify` | 清单的 version / versionCode / size / sha256 与 GitHub 上的 `digest` 是否一致；`AbTools.java` 的 tag 是否等于发布 tag（秒级，走 API） | 每次 push 完清单之后 |
| `-Verify -Download` | 把 190 MB 的包下回来真算一遍，并用 `apksigner verify --print-certs` 核对签名证书 = 发布证书 | 发版收尾，要"最硬的证据"时 |

不一致时脚本以退出码 1 结束，并指出是"版本对不上"还是"哈希对不上"。
发版脚本自己也会在回写前比一次本地文件与线上 `digest`，不同就不写。

## 自动测试

```powershell
pwsh -NoProfile -File tools\test\run-tests.ps1            # Policy / 授权 / 版本边界 / 危险命令判定 / 取消登记 / abt 哈希 / 迁移白名单，170 条断言（纯 JVM）
pwsh -NoProfile -File tools\test\consistency-check.ps1    # 静态一致性：脚本可解析 / 版本位 / AbTools tag / 资产哈希清单
```

两者都会在 GitHub Actions（`.github/workflows/ci.yml`）上随每次 push / PR 自动跑（ubuntu + PowerShell 7 + JDK 17 + Maven 的 android.jar 桩）。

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

包 dex 装载追踪：应用私有目录 `files/logs/dex-trace.log`（`PkgDex.trace`；debug 包可 `adb shell run-as com.arsnova.agens cat files/logs/dex-trace.log`）。其他诊断日志仍在 `/sdcard/Download/pdftest.log`。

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
| `android/lodex/classes2.dex` + `android/native/arm64-v8a/liblo-*.so` 等 + `assets/{unpack,share,program}/` | 解压约 196 MB+（APK 内压缩后约 75 MB，**最大头**） | LibreOffice 引擎（LOK，MPL 2.0） | 需 `tools/fetch-lok.ps1`（固定 SHA-256 / 大小） |

按 APK 内**压缩后**体积（2026-12-27 实测，`ArsNovaAgens.apk` 共 189.7 MiB）：`liblo-native-code.so` 70.7 MB + LOK 的 `share/` 等约 5 MB，`tools.zip` 65.1 MB，`abt.zip` 23.4 MB，`py_stdlib.zip` 4.8 MB，`esbuild` 4.3 MB，`npm_site.zip` 4.0 MB，`libpython3.14.so` 1.9 MB。所有随包预构建文件登记在 `android/assets/SHA256SUMS`，`build-apk.ps1` 构建时逐一校验。

解释器为什么是 `lib*.so`：从 `targetSdk 29` 起 Android 不允许 `execve` App 数据目录里的文件，
`nativeLibraryDir` 是唯一仍允许执行的私有路径。

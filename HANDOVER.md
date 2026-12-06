# 交接说明（HANDOVER）

给接手这个项目的 agent / 人。目标：不用翻聊天记录，只看这一份就能开工。

---

## 1. 这是什么

**ArsNova Agens** —— 一个跑在 Android 上的原生 AI 智能体。
一个 API Key，不用 root、不用电脑；能力全部以"包"的形式存在（"一切皆插件"）。

| 项 | 值 |
|---|---|
| 应用名 | ArsNova Agens |
| 包名（applicationId） | `com.arsnova.agens` |
| 当前版本 | 98.7（versionCode 267） |
| GitHub | https://github.com/YSCTG/ArsNova-Agens |
| 本地目录 | `C:\Users\1\Documents\deepseek-harness\default-workspace\dshs` |
| 分支 | `master`（历史上做过 force push，见第 8 节） |
| 许可 | PolyForm Noncommercial 1.0.0（商用需授权） |

---

## 2. 构建与装机

**没有 Gradle。** 纯手工链路：`aapt2 → javac → d8 → zipalign → apksigner`。

```powershell
cd C:\Users\1\Documents\deepseek-harness\default-workspace\dshs
. .\tools\env.ps1          # 设置 $ADB 等环境变量
.\build-apk.ps1            # 产出 ArsNovaAgens.apk（约 190 MB）
adb -s 3BPUT24426007972 install -r ArsNovaAgens.apk
```

工具链位置：`C:\Users\1\Documents\deepseek-harness\default-workspace\dsh-mobile\toolchain`
（JDK 17、`android-sdk\platforms\android-35\android.jar`、`build-tools\34.0.0\d8.bat`）

**测试机**：HUAWEI ADA-AL10U，Android 12（SDK 31），序列号 `3BPUT24426007972`。
App **不是 debuggable**，没有 `run-as`。

---

## 3. 怎么在设备上验证（重要）

真机验证是这个项目唯一的验收方式。常用入口：

```powershell
# 全量自检（结果写到 /sdcard/Download/pdftest.log）
adb shell am start -n com.arsnova.agens/.MainActivity --es action pdftest

# 直接进设置页（SettingsActivity 未导出，不能直接 am start）
adb shell am start -n com.arsnova.agens/.MainActivity --es screen settings

# 截图
adb shell screencap -p /sdcard/x.png
adb pull /sdcard/x.png build\x.png
```

自检日志里应当看到的关键行：

```
kernel pkgs=22~26
shell off -> tools 93 -> 83
llm svc / store svc / skills svc -> present
probe fs_list -> ok
```

调试脚本：
- `build\audit_tools.py` —— 清单工具 vs 包实现，双向对齐检查（应当两个"无"）
- `build\brace_check.py` —— 花括号配平检查（脚本改代码后必跑）
- `build\push_via_api.py` —— 走 GitHub API 推送（见第 8 节，现在不总是可用）

---

## 4. 架构（"一切皆插件"落到哪一层）

内核是 `Kernel.java`：包注册表 + 工具表 + 服务表 + 配置项 + 设置小节。

| 层 | 现状 |
|---|---|
| 工具（93 个） | 全部在能力包里，`Agent` 里**零**工具分发分支 |
| 能力包 | 14 个，各自编译成 `assets/pkgdex/<id>.dex`，启动时 `DexClassLoader` 按开关装载 |
| 服务包 | `llm` / `store` / `loop` / `skills` / `appearance` / `chat` |
| 界面包 | 设置页 6 节（模式与软件源 / 插件 / 环境 / MCP / 关于 / 模型服务）全部由包贡献 |
| 聊天外壳 | 用户气泡 / 助手气泡 / 输入条都由 `chat` 包提供 |
| 外部插件 | `.anp`（声明式）、`.dex` 同进程（指纹+签名）、`.dex` 独立进程（`:plugin`）、MCP 服务器 |

细节见 `ARCHITECTURE.md`、`PLUGINS.md`、`UI-PLUGINS.md`。

**宿主仍持有**：顶栏、消息容器、业务动作、Markdown 流式渲染、Activity 结构。
这是刻意的取舍（拆它们会长成一个 UI 框架），不是遗漏。

---

## 5. 发版流程

版本号有 **4 处**要一起改：

1. `android/AndroidManifest.xml` —— `versionName` + `versionCode`
2. `update.json` —— `version`
3. `android/src/com/arsnova/agens/AbTools.java` —— `vX.Y/abt.zip`

然后：

```powershell
.\build-apk.ps1
adb install -r ArsNovaAgens.apk          # 先装、先验证
git add -A; git commit -m "..."
git push origin HEAD:master              # 失败时见第 8 节
gh release create vX.Y ArsNovaAgens.apk --title "..." --notes-file build\release-notes-X.Y.md
```

发布说明写在 `build/release-notes-X.Y.md`。

---

## 6. 当前进展与未完成项

**已完成并验证**：工具/服务/界面包化、插件四形态、模型多服务商接入（含档位映射）、作者工具链（`plugin_new` / `plugin_lint` / `plugin_pack` / `plugin_sign`）、改名换标（应用名/包名/仓库/图标）。

**未完成 / 未验证**（接手后优先处理）：

1. **环境准备页全屏** —— 98.7 把 `hideSystemBars()` 移到 `onCreate` 最前后**没有截图验证**（那页要走完启动动画授权流程才出现）。
2. **启动动画残余字样** —— 98.2 修了两处硬编码 `'D E E P S E E K'`（字母间带空格），但后续 rollback 把它一起退了；需重新确认。
3. **旧档案板页面** —— 98.5 回退到 98.2 后，`DossierActivity` 回来了，`StartupActivity` 仍打开它（旧样式）。98.3/98.4 曾尝试切换+删除，**因缺少 `setResult` 导致启动流程卡死**，已回退。正确做法：切到 `SetupActivity` 的同时补上 result 回传。
4. **死代码** —— `SetupActivity.buildDossier()` + `DossierSetup.java` 在 `dossier=false` 后不可达，但仍编译进包。
5. **webdist 前端包** —— 本地 Web 控制台（`dev_webui`）是压缩产物，标题改了、内部字符串未清。

---

## 7. 踩过的坑（别重复）

- **两条入口会分叉**：启动路径与自检路径曾各走一套装包逻辑，导致自检里 `kernel pkgs=0`。现在统一 `Pkgs.loadDex()`。
- **`PkgApp*` 通配会把 `PkgAppearance` 一起搬走** → 启动 `NoClassDefFoundError`。构建脚本必须精确匹配 `^PkgX($|\.class$)`。
- **跨 ClassLoader 的包私有访问** → `IllegalAccessError`。被包引用的宿主类/方法必须是 `public`。
- **启动动画缓存键**用的是 zip 长度，内容变了长度相同就永远不刷新；现在键是 `versionCode + 长度`。
- **CSS `content: attr(data-text)` 生成的文字**改不动 —— MutationObserver 看不到，只能改属性。
- **`startActivityForResult` + 目标 Activity 不 `setResult`** → 调用方卡住（98.3 事故根因）。
- **脚本按花括号切代码块**先后把 `MainActivity.java`、`SetupActivity.java` 切坏过两次（都从 git 恢复）。改动大时一次只删一段、每段编译一次。

---

## 8. 协作与发布注意

- **推送**：`build/push_via_api.py` 用 GitHub API 逐文件提交，会和本地历史分叉；历史上用过 `git push --force origin HEAD:master`。推之前先 `git fetch` 看清楚。
- **发布纪律**：没有真机截图验证的改动，不要发版。曾经因为"改了但执行不到那行"发过两次无效版本（98.6/98.7），用户很不满。
- **用户的关注点**：观感必须一致（截图对照）、不编造未验证的结论、改动要说清"已验证/未验证"。

---

## 9. 相关文档

- `ARCHITECTURE.md` —— 内核、包、加载方式、界面归属
- `PLUGINS.md` —— `.anp` 插件格式与作者工具链
- `UI-PLUGINS.md` / `UI-PACKAGING.md` —— 界面插件（同进程 dex / 独立进程）
- `DESIGN.md` —— 视觉规范（纸色 #F3ECDD / 墨黑 #151310 / 信号橙 #FF6A1A）
- `docs/` —— iOS 说明等
- 图标素材：`C:\Users\1\Documents\ArsNova-Agens-Icon`（含 `build_icon.py` 与各平台导出）

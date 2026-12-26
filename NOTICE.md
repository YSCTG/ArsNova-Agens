# 第三方组件声明

本项目（ArsNova Agens）自身的代码自 v34.8 起按 [PolyForm Noncommercial 1.0.0](LICENSE)
授权。**随 APK 一起分发的第三方组件仍按它们各自的许可，不受本项目协议约束。**

下面这些是打进 APK 或在构建期使用的组件。列在这里是为了在分享时一并带上。

| 组件 | 用途 | 许可 | 随包 / 来源 |
|---|---|---|---|
| Python 3.14（CPython，arm64） | 内嵌解释器，跑插件脚本 | PSF License | `assets/tools.zip` / `libpython3.14.so` |
| Node.js | 端上 JS 运行时（`node` 工具 / DSH 插件 / 编排脚本） | MIT | `assets/tools.zip` |
| git / gh / curl / jq | 命令行工具 | GPLv2 / MIT / curl / MIT | `assets/tools.zip` |
| npm 12.2.3 | 包管理器离线包 | Artistic License 2.0 | `assets/npm_site.zip` |
| LibreOffice（LOK / LibreOffice Viewer，F-Droid） | 文档排版与转 PDF、读文档（`liblo-native-code.so`、`lodex/classes2.dex`、`assets/{unpack,share,program}`） | MPL 2.0 | `tools/fetch-lok.ps1`（固定版本 + SHA-256 / 大小） |
| esbuild 0.28.2 | 端上打包 TS / 依赖 | MIT | `assets/esbuild/` |
| @deepseek-ai/cordis + cosmokit | 兼容 Cordis / DSH 插件的运行时 | MIT | `assets/cordis/` |
| Android SDK Build-Tools（aapt2 / zipalign / apksigner / d8） | 在手机上打包 APK | Apache License 2.0 | `assets/abt.zip` |
| Eclipse Compiler for Java（ecj） | 在手机上编译 Java 源码 | Eclipse Public License 2.0 | `assets/abt.zip` |
| android.jar（API 28，仅编译期） | 编译 Java 时的类型桩 | Apache License 2.0 | `assets/abt.zip` |
| Termux android-tools（adb 客户端） | 免电脑的 adb 通道 | Apache License 2.0（上游 AOSP） | `assets/tools.zip` |
| docx-preview | iOS 端 docx 渲染 | MIT | iOS 旁支 |
| JSZip | iOS 端解压 docx | MIT / GPLv3 双许可（本项目按 MIT 使用） | iOS 旁支 |
| SheetJS (xlsx) | iOS 端表格渲染 | Apache License 2.0 | iOS 旁支 |

说明：

- 这些组件的许可**允许商业使用**（LibreOffice 为 MPL 2.0：按其条款使用与分发，未修改其源码）；
  本项目对自身代码的限制不因此扩展到它们，也不因此放松。分发时请不要删掉它们的许可声明。
- 若你只使用本项目自身代码（不含上述二进制），只需遵守根目录 `LICENSE`。
- LibreOffice 引擎（约 196 MB 解压）与 `assets/tools.zip` 不入 git；`tools/fetch-lok.ps1`
  按固定版本与 SHA-256 从 F-Droid 官方仓库取得 LibreOffice Viewer APK 并拆出上述部件。
  `docs/libreoffice-verdict.md` 是早期评估的历史记录（101.100 起 LOK 引擎确实随包内置）。

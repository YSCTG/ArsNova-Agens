# ArsNova Agens · 技术文档

ArsNova Agens 是一个**跑在 Android 手机上的原生 Agent 运行时**。它把模型、终端、文件、界面操作和插件生态连成一套可执行系统，并且遵守一条硬约束：

> **一切皆插件** —— 能力住在包里，宿主只负责开窗、跑循环、守闸门。
>
> **官网落地页：[docs/index.html](index.html)**（GitHub Pages：产品介绍、AI 普惠与平权、亮点、架构、真机实拍、宣传片、3D 互动演示、路演 PDF 与下载）

---

## 文档索引

| 文档 | 讲什么 |
|---|---|
| [01 · 产品](01-product.md) | 它是什么、能做什么、明确不做什么 |
| [02 · 架构](02-architecture.md) | 内核 / 包 / 桥，一次请求的完整链路 |
| [03 · 包与工具](packages.md) | 29 个包、113 个工具、28 个能力（由源码生成） |
| [04 · 安全模型](04-security.md) | 三档权限、能力表、资源级授权、插件信任、审计与已知缺口 |
| ~~05 · 电脑协同~~ | 2026-12-18 已移出默认发行版 → [`extras/pc-bridge/`](../extras/pc-bridge/README.md) |
| [06 · 构建与发布](06-build.md) | 无 Gradle 的构建链、版本位、发布、产物校验 |
| [07 · 二次开发](07-contributing.md) | 加一个工具 / 一个包 / 搬一块界面进来的完整清单 |
| [08 · 技术交接](08-handoff.md) | 接手必读：硬约束、桥、链路、能力模型、踩坑清单、代码地图、术语 |
| [更新记录 CHANGELOG](../CHANGELOG.md) | 各版本改了什么（101.96 / 101.99 / 101.100 / Unreleased） |
| [安全披露 SECURITY](../SECURITY.md) | 怎么私密报告漏洞、范围与已知取舍 |

---

## 30 秒版本

```bash
# 手机上：装 APK，首次启动填一个 API key（只存进 Android Keystore）
# 之后全在手机里干活：写文件、跑命令、开应用、读屏、点界面、生成文档、搜网页
```

手机端**不需要电脑**也能干活。电脑协同（手机 ↕ 电脑 指挥另一台电脑上的 Agent）已在
2026-12-18 移出默认发行版，作为附带组件留在 [`extras/pc-bridge/`](../extras/pc-bridge/README.md)。

---

## 关键数字

| | 数字 |
|---|---|
| dex 包 | 29（每个包独立 `DexClassLoader`） |
| 工具 | 113，**全部**由包提供（宿主里没有工具定义） |
| 能力 | 28，三档权限（+ 虚拟屏 VD 档）下有不同默认决策 |
| 依赖 | 无 Gradle、无 AndroidX、无第三方 SDK |
| 构建 | `aapt2 → javac → d8 → zipalign → apksigner` |
| 包内 / 宿主 | 约 14.5k / 34.3k 行 Java（14,544 / 34,305 行；另有 `org/libreoffice/Bootstrap.java` 36 行） |

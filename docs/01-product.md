# 01 · 产品

## 一句话

**把一台 Android 手机变成能自己干活的 Agent 运行时 —— 原生、免 root、免电脑、不塞 Linux 容器。**

不是"聊天机器人套壳"：对话只是它的控制台，真正在做的是工具调用 —— 写文件、跑命令、开应用、
读屏、点界面、生成文档、抓网页、在手机上编译 APK。

## 它解决什么问题

手机上有一堆"只能手动做"的事：装应用、改设置、把一个网页里的东西整理成表格、
把一堆材料做成 docx / xlsx / pptx、定时跑一条自动化。这些事都不难，但都需要人在场。

ArsNova Agens 的定位是：**人不在场时也能推进**，并且每一步都能查。

## 能力一览

| 域 | 做什么 | 哪些包 |
|---|---|---|
| 终端与运行时 | 跑 shell、Python、Node；长任务放后台 | `shell` |
| 文件 | 读、写、编辑、glob、grep、快照恢复 | `fs` |
| 网络 | 多引擎搜索、抓正文、无头浏览器 | `web` |
| 安卓 | 列表、启动、装/卸、构建 APK | `app` |
| 界面控制 | 读界面树、点击滑动输入（无障碍 / Shizuku） | `ui` |
| 文档 | docx / xlsx / pptx / pdf 生成与读取、模板 | `office` |
| 媒体 | 图像处理、视频帧与音轨 | `media` |
| 智能体 | 子智能体、团队、工作流、评审 | `agent` `team` |
| 目标与调度 | 长期目标、定时任务 | `goal` `schedule` |
| 后台虚拟屏 | 在隐藏的虚拟屏上操作 App（需内置 Android shell 或 root） | `vdisplay` |
| 生态 | 自研插件、Cordis/npm 插件、市场 | `import` `pluginsui` `lab` |
| 安全 | 三档权限、资源级授权、审计 | `guard` |

完整清单见 [packages.md](packages.md)。

## 明确不做什么

写清楚"不做"也是产品的一部分：

- **不替你保管 key**。它只把 key 加密存进本机的 Android Keystore；不联网上传、不做账号体系。
- **不做云服务**。手机端没有我们的后端、没有账号、没有遥测；API key 只发给你配置的模型服务商。
  当你使用联网工具或功能（`web_search` 走 Bing/360 搜索、`net_fetch` 访问你/模型给出的 URL、`npm` / `py_install` 访问 npm registry / PyPI 及镜像、插件市场走 GitHub、检查更新走 jsDelivr / raw.githubusercontent.com / gh-proxy.org）时，会直接连接相应第三方站点。
- **不做沙箱承诺**。插件与宿在同进程同权限运行（见 [04-security](04-security.md)），
  所以"装插件"被当作**执行别人的代码**来对待。
- **不做无限制的自动化**。工作区内默认放行，出边界就拦 —— 边界定义在安全文档里。

## 三种使用者

1. **普通用户**：填 key，让它干活。默认"常规模式"，只有危险操作才问。
2. **进阶用户**：装生态插件、做长任务、用定时任务与子智能体编排。
3. **开发者**：写包、写插件、改宿主。从 [07-contributing](07-contributing.md) 开始。

> 2026-12-18：**电脑协同**（`relay` 包 / `arsnova://pair` 深链 / `pc-bridge/`）已移出默认发行版，
> 主线收窄为"手机本机的原生 Agent 运行时"。源码与恢复方法见 [`extras/pc-bridge/`](../extras/pc-bridge/README.md)。

## 与同类产品的差别

| | 多数手机 Agent | ArsNova Agens |
|---|---|---|
| 执行面 | 只会调 API | 真终端、真文件、真界面（无障碍/内置 ADB/Root） |
| 运行时 | 内嵌 Linux 容器（PRoot / Alpine / Ubuntu） | 原生 Android 进程，**不塞 Linux 用户态** |
| 架构 | 单体应用 | 内核 + 29 个独立 dex 包，可关可换 |
| 插件 | 自研格式 | 兼容 Cordis/npm 生态（真第三方插件可跑） |
| 安全 | 一句"请注意风险" | 三档策略 + 能力表 + 范围化授权 + 哈希链审计 |

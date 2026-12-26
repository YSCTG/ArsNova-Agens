# 包与工具总览

> 本表按 `Pkg*.java` 里的 `Kernel.Pkg` 与 `PkgTool` 声明整理（dex 列为 APK 内 `assets/pkgdex/<id>.dex`；2026-12-26 校正了 `clip_*` / `video_audio` 能力列与 dex 列，以源码为准）。

共 **29 个包**、**113 个工具**、**28 个能力**（2026-12-18：`relay` 已移出默认发行版；新增 `vdisplay` 后台虚拟屏：12 工具 / 4 能力；2026-12-20：`adb` 工具的 `action=shell` 改走新能力 `adb.shell`，恒 CONFIRM；2026-12-26：`adb` 的 `action=shell/import_key` → `adb.shell`、`install` → `pkg.install`、`uninstall` → `pkg.uninstall`（`ToolPolicy.adbCapability`），`app_run`/`apk_install` → `pkg.install`，`plugin_dsh_probe` → `code.exec`，`schedule_add` → 新能力 `schedule.add`；删除 `sys.settings`/`sys.input`）。


## 包

| 包 id | 名称 | dex | 工具数 | 设置节 |
|---|---|---|---:|---:|
| `about` | 关于 | `about.dex` | 0 | 1 |
| `agent` | 智能体与工作流 | `agent.dex` | 13 | 0 |
| `app` | 安卓应用与构建 | `app.dex` | 9 | 0 |
| `appearance` | 界面外观 | `appearance.dex` | 0 | 0 |
| `author` | 插件创作 | `author.dex` | 4 | 0 |
| `chat` | 聊天外观 | `chat.dex` | 0 | 0 |
| `core` | 基础交互 | `core.dex` | 3 | 0 |
| `devtools` | 开发与诊断 | `dev.dex` | 5 | 0 |
| `env` | 环境与权限 | `env.dex` | 0 | 1 |
| `fs` | 文件 | `fs.dex` | 9 | 0 |
| `goal` | 目标 | `goal.dex` | 3 | 0 |
| `guard` | 权限模式 | `guard.dex` | 0 | 1 |
| `import` | 生态全兼容 | `import.dex` | 5 | 0 |
| `lab` | 实验性插件 | `lab.dex` | 2 | 1 |
| `llm` | 模型接入 | `llm.dex` | 0 | 1 |
| `loop` | 循环策略 | `loop.dex` | 0 | 0 |
| `mcp` | MCP | `mcp.dex` | 0 | 1 |
| `media` | 图像与视频 | `media.dex` | 6 | 0 |
| `modesel` | 模式与软件源 | `modesel.dex` | 0 | 2 |
| `office` | 文档与表格 | `office.dex` | 6 | 0 |
| `pluginsui` | 插件管理界面 | `plugins.dex` | 0 | 1 |
| `schedule` | 定时任务 | `schedule.dex` | 3 | 0 |
| `shell` | 命令行与运行时 | `shell.dex` | 10 | 0 |
| `skills` | 技能 | `skills.dex` | 0 | 0 |
| `store` | 会话存储 | `store.dex` | 0 | 0 |
| `team` | 智能体团队 | `team.dex` | 10 | 0 |
| `ui` | 无障碍界面控制 | `ui.dex` | 5 | 0 |
| `vdisplay` | 后台虚拟屏 | `vdisplay.dex` | 12 | 1 |
| `web` | 网络与浏览器 | `web.dex` | 8 | 0 |

## 工具

每个工具声明一个能力（capability）。能力决定它在策略表里的档位与默认决策。

| 工具 | 能力 | 实现所在包 |
|---|---|---|
| `best_of` | `agent.spawn` | PkgAgent |
| `jury` | `agent.spawn` | PkgAgent |
| `loop` | `agent.spawn` | PkgAgent |
| `mcp_read` | `mcp.call` | PkgAgent |
| `mcp_resources` | `mcp.call` | PkgAgent |
| `plan_present` | `ui.inspect` | PkgAgent |
| `plan_submit` | `ui.inspect` | PkgAgent |
| `plugin_inspect` | `fs.read` | PkgAgent |
| `skill` | `fs.read` | PkgAgent |
| `subagent` | `agent.spawn` | PkgAgent |
| `ui_plugin_install` | `code.install` | PkgAgent |
| `workflow` | `agent.spawn` | PkgAgent |
| `workflow_script` | `shell` | PkgAgent |
| `adb` | 按 `action` 分派（`ToolPolicy.adbCapability`）：`shell` / `import_key` → `adb.shell`，`install` → `pkg.install`，`uninstall` → `pkg.uninstall`，其余 → `shell` | PkgApp |
| `apk_install` | `pkg.install` | PkgApp |
| `app_build` | `fs.write` | PkgApp |
| `app_launch` | `app.launch` | PkgApp |
| `app_list` | `app.list` | PkgApp |
| `app_new` | `fs.write` | PkgApp |
| `app_run` | `pkg.install` | PkgApp |
| `game_build` | `fs.write` | PkgApp |
| `game_new` | `fs.write` | PkgApp |
| `plugin_lint` | `fs.read` | PkgAuthor |
| `plugin_new` | `fs.write` | PkgAuthor |
| `plugin_pack` | `fs.write` | PkgAuthor |
| `plugin_sign` | `fs.write` | PkgAuthor |
| `ask_user` | `ui.inspect` | PkgCore |
| `notify` | `notify` | PkgCore |
| `todo` | `fs.read` | PkgCore |
| `dev_diag` | `fs.read` | PkgDev |
| `dev_export` | `fs.read` | PkgDev |
| `dev_info` | `fs.read` | PkgDev |
| `dev_selfcheck` | `fs.read` | PkgDev |
| `dev_webui` | `net.listen` | PkgDev |
| `clip_read` | `clip.read` | PkgFs |
| `clip_write` | `clip.write` | PkgFs |
| `fs_edit` | `fs.write` | PkgFs |
| `fs_glob` | `fs.read` | PkgFs |
| `fs_grep` | `fs.read` | PkgFs |
| `fs_list` | `fs.read` | PkgFs |
| `fs_read` | `fs.read` | PkgFs |
| `fs_restore` | `fs.write` | PkgFs |
| `fs_write` | `fs.write` | PkgFs |
| `goal_clear` | `agent.spawn` | PkgGoal |
| `goal_get` | `agent.spawn` | PkgGoal |
| `goal_set` | `agent.spawn` | PkgGoal |
| `plugin_dsh_install` | `code.install` | PkgImport |
| `plugin_dsh_postinstall` | `shell` | PkgImport |
| `plugin_dsh_probe` | `code.exec` | PkgImport |
| `plugin_dsh_remove` | `fs.write` | PkgImport |
| `plugin_import` | `code.install` | PkgImport |
| `plugin_find` | `fs.read` | PkgLab |
| `plugin_install` | `code.install` | PkgLab |
| `image_read` | `fs.read` | PkgMedia |
| `render` | `agent.render` | PkgMedia |
| `screenshot` | `screen.capture` | PkgMedia |
| `video_audio` | `fs.write` | PkgMedia |
| `video_frame` | `fs.read` | PkgMedia |
| `video_scan` | `fs.read` | PkgMedia |
| `vdisplay_caps` | `vdisplay.read` | PkgVScreen |
| `vdisplay_close` | `vdisplay.session` | PkgVScreen |
| `vdisplay_dump` | `vdisplay.read` | PkgVScreen |
| `vdisplay_gesture` | `vdisplay.act` | PkgVScreen |
| `vdisplay_handoff` | `vdisplay.session` | PkgVScreen |
| `vdisplay_input` | `vdisplay.act` | PkgVScreen |
| `vdisplay_launch` | `vdisplay.session` | PkgVScreen |
| `vdisplay_list` | `vdisplay.read` | PkgVScreen |
| `vdisplay_open` | `vdisplay.session` | PkgVScreen |
| `vdisplay_screenshot` | `vdisplay.capture` | PkgVScreen |
| `vdisplay_tap` | `vdisplay.act` | PkgVScreen |
| `vdisplay_type` | `vdisplay.act` | PkgVScreen |
| `office_pdf` | `fs.write` | PkgOffice |
| `office_preview` | `fs.write` | PkgOffice |
| `office_read` | `fs.read` | PkgOffice |
| `office_restyle` | `fs.write` | PkgOffice |
| `office_template` | `fs.write` | PkgOffice |
| `office_write` | `fs.write` | PkgOffice |
| `schedule_add` | `schedule.add` | PkgSchedule |
| `schedule_list` | `agent.spawn` | PkgSchedule |
| `schedule_remove` | `agent.spawn` | PkgSchedule |
| `job_kill` | `shell` | PkgShell |
| `job_list` | `fs.read` | PkgShell |
| `job_output` | `fs.read` | PkgShell |
| `job_start` | `shell` | PkgShell |
| `node` | `shell` | PkgShell |
| `npm` | `net.fetch` | PkgShell |
| `py_install` | `net.fetch` | PkgShell |
| `py_packages` | `fs.read` | PkgShell |
| `python` | `shell` | PkgShell |
| `sh` | `shell` | PkgShell |
| `task_create` | `agent.spawn` | PkgTeam |
| `task_get` | `agent.spawn` | PkgTeam |
| `task_list` | `agent.spawn` | PkgTeam |
| `task_update` | `agent.spawn` | PkgTeam |
| `team_collect` | `agent.spawn` | PkgTeam |
| `team_list` | `agent.spawn` | PkgTeam |
| `team_send` | `agent.spawn` | PkgTeam |
| `team_spawn` | `agent.spawn` | PkgTeam |
| `team_stop` | `agent.spawn` | PkgTeam |
| `team_wait` | `agent.spawn` | PkgTeam |
| `ui_dump` | `ui.inspect` | PkgUi |
| `ui_gesture` | `ui.act` | PkgUi |
| `ui_input` | `ui.act` | PkgUi |
| `ui_tap` | `ui.act` | PkgUi |
| `ui_type` | `ui.act` | PkgUi |
| `browser_click` | `net.fetch` | PkgWeb |
| `browser_enter` | `net.fetch` | PkgWeb |
| `browser_js` | `net.fetch` | PkgWeb |
| `browser_open` | `net.fetch` | PkgWeb |
| `browser_text` | `net.fetch` | PkgWeb |
| `browser_type` | `net.fetch` | PkgWeb |
| `net_fetch` | `net.fetch` | PkgWeb |
| `web_search` | `net.fetch` | PkgWeb |

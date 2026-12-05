package com.dshnative;

/**
 * 能力包装配表。
 *
 * 这里是**唯一**的"有哪些能力"清单：一个包、它拥有哪些工具、依赖谁。
 * 以前这份清单散在 2980 行 Agent 的 87 个 if 里，谁也说不清一共有多少能力。
 *
 * 迁移分两步：
 *   1. 先登记归属（declare）——工具立刻变成"可关闭的"，关掉就不进清单、调用被拒；
 *   2. 再把实现从 Agent 搬进包里（register + tools），office 已经搬完两个。
 * 两步都在同一张表里，所以"哪些搬了、哪些没搬"一眼可见。
 */
final class Pkgs {

    private Pkgs() {}

    private static boolean installed;

    static synchronized void installAll() {
        if (installed) return;
        installed = true;

        // —— 核心：不可关闭 ——
        Kernel.Pkg core = new Kernel.Pkg("core", "基础交互");
        core.core = true;
        core.version = "1.0";
        Kernel.register(core);
        Kernel.declare("core", "ask_user", "todo", "notify");

        // —— 文件 ——
        Kernel.Pkg fs = new Kernel.Pkg("fs", "文件");
        fs.version = "1.0";
        Kernel.register(fs);
        Kernel.declare("fs", "fs_read", "fs_write", "fs_edit", "fs_list", "fs_glob",
                "fs_grep", "clip_read", "clip_write");

        // —— 命令行与运行时 ——
        Kernel.Pkg shell = new Kernel.Pkg("shell", "命令行与运行时");
        shell.version = "1.0";
        shell.requires.add("fs");
        Kernel.register(shell);
        Kernel.declare("shell", "sh", "python", "node", "npm", "py_install", "py_packages",
                "job_start", "job_list", "job_output", "job_kill");

        // —— 网络与浏览器 ——
        Kernel.Pkg web = new Kernel.Pkg("web", "网络与浏览器");
        web.version = "1.0";
        Kernel.register(web);
        Kernel.declare("web", "web_search", "net_fetch", "browser_open", "browser_js",
                "browser_text", "browser_click", "browser_type", "browser_enter");

        // —— 媒体 ——
        Kernel.Pkg media = new Kernel.Pkg("media", "图像与视频");
        media.version = "1.0";
        media.requires.add("fs");
        Kernel.register(media);
        Kernel.declare("media", "image_read", "video_scan", "video_audio", "video_frame",
                "screenshot", "render");

        // —— 文档（已搬实现） ——
        PkgOffice.install();
        Kernel.declare("office", "office_write", "office_read", "office_template", "office_restyle");

        // —— 安卓应用 ——
        Kernel.Pkg app = new Kernel.Pkg("app", "安卓应用与构建");
        app.version = "1.0";
        app.requires.add("fs");
        Kernel.register(app);
        Kernel.declare("app", "app_list", "app_launch", "app_new", "app_run", "app_build",
                "apk_install", "adb", "game_new", "game_build");

        // —— 界面控制 ——
        Kernel.Pkg ui = new Kernel.Pkg("ui", "无障碍界面控制");
        ui.version = "1.0";
        Kernel.register(ui);
        Kernel.declare("ui", "ui_dump", "ui_tap", "ui_input", "ui_type", "ui_gesture");

        // —— 智能体 ——
        Kernel.Pkg agent = new Kernel.Pkg("agent", "智能体与工作流");
        agent.version = "1.0";
        Kernel.register(agent);
        Kernel.declare("agent", "subagent", "loop", "jury", "best_of", "workflow",
                "workflow_script", "plan_present", "plan_submit", "skill",
                "mcp_read", "mcp_resources", "plugin_inspect");

        // —— 目标 ——
        Kernel.Pkg goal = new Kernel.Pkg("goal", "目标");
        goal.version = "1.0";
        Kernel.register(goal);
        Kernel.declare("goal", "goal_get", "goal_set", "goal_clear");

        // —— 智能体团队 ——
        Kernel.Pkg team = new Kernel.Pkg("team", "智能体团队");
        team.version = "1.0";
        team.requires.add("agent");
        Kernel.register(team);
        Kernel.declare("team", "team_spawn", "team_send", "team_wait", "team_list",
                "team_stop", "team_collect", "task_create", "task_get", "task_list", "task_update");

        // —— 定时任务 ——
        Kernel.Pkg schedule = new Kernel.Pkg("schedule", "定时任务");
        schedule.version = "1.0";
        Kernel.register(schedule);
        Kernel.declare("schedule", "schedule_add", "schedule_list", "schedule_remove");

        // —— 开发工具 ——
        Kernel.Pkg dev = new Kernel.Pkg("devtools", "开发与诊断");
        dev.version = "1.0";
        Kernel.register(dev);
        Kernel.declare("devtools", "dev_diag", "dev_info", "dev_export", "dev_selfcheck", "dev_webui");
    }
}

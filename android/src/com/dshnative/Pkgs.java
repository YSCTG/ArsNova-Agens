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

        // —— 核心：不可关闭（实现已搬进包） ——
        PkgCore.install();

        // —— 文件（实现已搬进包） ——
        PkgFs.install();

        // —— 命令行与运行时（job_* 已搬；其余 6 个待抽 Run.java） ——
        PkgShell.install();

        // —— 网络与浏览器（实现已搬进包） ——
        PkgWeb.install();

        // —— 媒体（image_read / render 已搬实现） ——
        PkgMedia.install();
        Kernel.declare("media", "video_scan", "video_audio", "video_frame", "screenshot");

        // —— 文档（已搬实现） ——
        PkgOffice.install();
        Kernel.declare("office", "office_write", "office_read", "office_template", "office_restyle");

        // —— 安卓应用与构建（实现已搬进包） ——
        PkgApp.install();

        // —— 界面控制（实现已搬进包） ——
        PkgUi.install();

        // —— 智能体 ——
        Kernel.Pkg agent = new Kernel.Pkg("agent", "智能体与工作流");
        agent.version = "1.0";
        Kernel.register(agent);
        Kernel.declare("agent", "subagent", "loop", "jury", "best_of", "workflow",
                "workflow_script", "plan_present", "plan_submit", "skill",
                "mcp_read", "mcp_resources", "plugin_inspect");

        // —— 目标（实现已搬进包） ——
        PkgGoal.install();

        // —— 智能体团队 ——
        Kernel.Pkg team = new Kernel.Pkg("team", "智能体团队");
        team.version = "1.0";
        team.requires.add("agent");
        Kernel.register(team);
        Kernel.declare("team", "team_spawn", "team_send", "team_wait", "team_list",
                "team_stop", "team_collect", "task_create", "task_get", "task_list", "task_update");

        // —— 定时任务（实现已搬进包） ——
        PkgSchedule.install();

        // —— 开发工具（selfcheck / webui 已搬实现） ——
        PkgDev.install();
        Kernel.declare("devtools", "dev_diag", "dev_info", "dev_export");
    }
}

package com.arsnova.agens;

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
public final class Pkgs {

    private Pkgs() {}

    private static boolean installed;

    public static synchronized void installAll() {
        if (installed) return;
        installed = true;

        // —— 核心：不可关闭（实现已搬进包） ——
        // PkgCore.install();  —— 独立 dex，运行时装载

        // —— 文件（实现已搬进包） ——
        // PkgFs.install();  —— 独立 dex，运行时装载

        // —— 命令行与运行时（job_* 已搬；其余 6 个待抽 Run.java） ——
        // PkgShell.install();  —— 独立 dex，运行时装载

        // —— 网络与浏览器（实现已搬进包） ——
        // PkgWeb.install();  —— 独立 dex，运行时装载

        // —— 媒体（image_read / render 已搬实现） ——
        // PkgMedia.install();  —— 独立 dex，运行时装载
        Kernel.declare("media", "video_scan", "video_audio", "video_frame", "screenshot");

        // —— 文档（已搬实现） ——
        // PkgOffice.install();  —— 独立 dex，运行时装载

        // —— 安卓应用与构建（实现已搬进包） ——
        // PkgApp.install();  —— 独立 dex，运行时装载

        // —— 界面控制（实现已搬进包） ——
        // PkgUi.install();  —— 独立 dex，运行时装载

        // —— 智能体（只读那四个已搬；其余要等 agent/session 服务） ——
        // PkgAgent.install();  —— 独立 dex，运行时装载

        // —— 目标：独立 dex，运行时按需装载（见 PkgDex） ——
        // PkgGoal.install() 不在这里调用：它的类不在主 dex 里。

        // —— 智能体团队（team_spawn 之外的 9 个已搬） ——
        // PkgTeam.install();  —— 独立 dex，运行时装载

        // —— 定时任务：独立 dex，运行时按需装载（见 HostedPkg） ——
        // PkgSchedule.install() 不在这里调用。

        // —— 开发工具（selfcheck / webui 已搬实现） ——
        // PkgDev.install();  —— 独立 dex，运行时装载
        // PkgAuthor.install();  —— 独立 dex，运行时装载
        Kernel.declare("devtools", "dev_diag", "dev_info", "dev_export");

    }

    /** 给一个包打上"设置页里的显示名"；等价于原来的内置能力列表。 */
    public static void show(String pkgId, String label, String hint) {
        Kernel.Pkg p = Kernel.pkg(pkgId);
        if (p == null) return;
        p.label = label;
        p.hint = hint;
    }

    /** 原来 Plugin.BUILTINS 里那 8 项，现在由包自己声明。 */
    /**
     * 装载全部能力包（它们都在独立 dex 里）。
     * 启动路径与自检路径都调用这一个方法——之前自检绕过去了，导致工具全丢。
     */
    public static void loadDex(android.content.Context c) {
        Kernel.attach(c);
        Object[][] dexPkgs = {
                {"core", "PkgCore"}, {"fs", "PkgFs"}, {"shell", "PkgShell"}, {"web", "PkgWeb"},
                {"media", "PkgMedia"}, {"office", "PkgOffice"}, {"app", "PkgApp"}, {"ui", "PkgUi"},
                {"agent", "PkgAgent"}, {"team", "PkgTeam"}, {"dev", "PkgDev"}, {"author", "PkgAuthor"},
                {"lab", "PkgLab"}, {"mcp", "PkgMcp"},
                {"store", "PkgStore"}, {"skills", "PkgSkills"}, {"loop", "PkgLoop"},
                {"modesel", "PkgMode"}, {"plugins", "PkgPlugins"},
                {"about", "PkgAbout"}, {"env", "PkgEnv"},
                {"appearance", "PkgAppearance"},
                {"chat", "PkgChat"}, {"llm", "PkgLlm"},
                {"import", "PkgImport"},
                // relay（电脑协同）2026-12-18 移出默认发行版：源码/文档在 extras/pc-bridge/
                {"vdisplay", "PkgVScreen"},
                {"guard", "PkgGuard"}
        };
        for (Object[] it : dexPkgs) {
            String id = (String) it[0];
            Kernel.Pkg kp = Kernel.pkg(id);
            if (kp != null && !Kernel.isOn(c, kp)) continue;
            PkgDex.loadOptional(c, "pkgdex/" + id + ".dex", id, "com.arsnova.agens." + it[1]);
        }
        // 目标 / 定时任务：以前跑在 :plugin 独立进程（HostedPkg），但它们的真实状态在宿主这边 ——
        // 目标按会话 id 存 goals/<sid>.txt、定时任务写主进程的 prefs + AlarmManager。跨进程时
        // 目标会被写成 goals/hosted.txt（永远进不了系统提示）、定时任务写的 prefs 主进程读不到（H9）。
        // 所以这两个薄包改回主进程装载：仍是独立 dex 包，开关 / 工具清单 / 包 id 都不变。
        if (Kernel.pkg("goal") == null || Kernel.isOn(c, Kernel.pkg("goal"))) {
            PkgDex.loadOptional(c, "pkgdex/goal.dex", "goal", "com.arsnova.agens.PkgGoal");
        }
        if (Kernel.pkg("schedule") == null || Kernel.isOn(c, Kernel.pkg("schedule"))) {
            PkgDex.loadOptional(c, "pkgdex/schedule.dex", "schedule", "com.arsnova.agens.PkgSchedule");
        }
        // 服务与界面包：和启动路径共用同一个入口，避免"两条路径不一致"
        labelBuiltins();
        labelBuiltins();
    }

    /** 服务包按需装载：Agent 构造时可能早于启动路径，这里兜一下。 */
    public static void ensure(android.content.Context c, String id, String cls) {
        if (Kernel.pkg(id) != null) return;
        PkgDex.loadOptional(c, "pkgdex/" + id + ".dex", id, "com.arsnova.agens." + cls);
    }

    public static void labelBuiltins() {
        show("agent",    "子智能体",   "独立上下文跑一件事，只回结论");
        show("web",      "网页搜索",   "Bing RSS，返回标题 + 链接");
        show("loop",     "agent 循环", "同一件事反复做，见「完成」即停");
        show("shell",    "终端",       "/system/bin/sh（app 身份）");
        show("team",     "智能体团队", "并行派多个 teammate，共享工作区");
        show("devtools", "开发者工具", "诊断信息 / 导出会话");
        show("media",    "预览渲染",   "把 HTML / 网页渲染成卡片");
        show("skills",   "ArsNova Workflow", "工作流全面优化");
        show("vdisplay", "后台虚拟屏", "在隐藏的虚拟屏上操作 App（需内置 Android shell 或 root）");
    }
}

package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 能力包：智能体与工作流。
 *
 * 这一族先搬"只读、不碰会话状态"的工具，验证服务层的最小形态：
 * skill（读技能正文）、mcp_resources / mcp_read（读 MCP）、plugin_inspect（看扩展点）。
 *
 * 剩下的 subagent / workflow / team_* 要操作会话与子代理队列，
 * 得等 Kernel 里的 agent / session 服务定下来再搬——硬搬只会把 Agent 的
 * 内部结构原样复制一份，那不叫解耦。
 */
public final class PkgAgent {

    /**
     * 常驻工作纪律（系统提示的 prompt 扩展点贡献）。
     *
     * 为什么是"贡献"而不是写进 Agent：这五条属于 agent 包的行为策略，
     * 宿主只负责把注册表里的 prompt 拼进系统提示。改了内容、或者哪天换成
     * 插件提供的另一套纪律，动的是这里，不是 Agent。
     */
    public static final String DISCIPLINE =
            "【工作纪律·常驻】\n"
            + "1. 改之前先读：没读过的文件不改；改哪一段就先读那一段。\n"
            + "2. 不猜：接口、路径、配置、报错原因，去读、去跑，不要凭印象写。\n"
            + "3. 改完必验：动过文件之后必须跑一次能判定对错的检查（回读改动、跑该目录的测试或 lint、"
            + "Office 产物渲染一页），并在回复里贴出它的关键输出。\n"
            + "4. 报告分级：区分「已验证（附命令与输出）」和「未验证（说明为什么没跑）」，"
            + "不许把未验证说成完成。\n"
            + "5. 最小改动：只改完成这件事必需的；发现别的问题先说出来，不擅自扩大范围。";

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("agent", "智能体与工作流");
        p.version = "1.3";
        // 评审用哪几个模型——这是 agent 包自己的设置，不该是全局偏好
        p.config.add(new Kernel.Conf("jury_models", "string", "评审用的模型（逗号分隔，留空 = 主模型 + reasoner）", ""));
        p.tools.add(new SkillTool());
        p.tools.add(new McpResources());
        p.tools.add(new McpRead());
        p.tools.add(new PluginInspect());
        p.tools.add(new PlanPresent());
        p.tools.add(new PlanSubmit());
        p.tools.add(new Subagent());
        p.tools.add(new Loop());
        p.tools.add(new BestOf());
        p.tools.add(new Jury());
        p.tools.add(new Workflow());
        p.tools.add(new WorkflowScript());
        p.tools.add(new UiPluginInstall());
        // 常驻纪律走扩展点（prompt 贡献），不写死在宿主里。
        // 注意必须走 Ext.contributePrompt —— 构造 Contribution 是包私有的，
        // 独立 dex 里直接 new 会 IllegalAccessError（踩过）。
        Ext.contributePrompt("builtin.agent:discipline", DISCIPLINE);
        Kernel.register(p);
        Kernel.declare("agent", "skill", "mcp_resources", "mcp_read", "plugin_inspect",
                "plan_present", "plan_submit", "subagent", "loop", "best_of", "jury", "workflow", "workflow_script", "ui_plugin_install");
    }

    static final class SkillTool extends Kernel.PkgTool {
        public String name() { return "skill"; }
        public String capability() { return "fs.read"; }
        public String description() { return "读一个技能的正文（不给 name 就列目录）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name"}, new String[]{"string"}, new String[]{"技能 id"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Object svc = Kernel.service(ctx.app(), "skills");
            if (!(svc instanceof Skills)) return "错误：技能包已关闭（设置 → 插件 里可以打开）";
            Skills skills = (Skills) svc;
            String sid = a.optString("name", "").trim();
            if (sid.isEmpty()) return "错误：缺少 name";
            Skill.S s = Skill.byId(ctx.app(), sid);
            if (s == null) return "错误：没有 " + sid + " 这个技能。可用：" + skills.catalog();
            if (!ctx.gate("fs.read", "skill " + s.id)) return ctx.denied("fs.read");
            ctx.onTool("skill", s.id);
            String body = s.body == null ? "" : s.body;
            if (body.length() > 9000) body = body.substring(0, 9000) + "\n…（技能正文已截断）";
            return body;
        }
    }

    static final class McpResources extends Kernel.PkgTool {
        public String name() { return "mcp_resources"; }
        public String capability() { return "mcp.call"; }
        public String description() { return "列某个 MCP 服务器提供的资源。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"server"}, new String[]{"string"}, new String[]{"服务器名"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return Mcp.listResources(ctx.app(), a.optString("server", ""));
        }
    }

    static final class McpRead extends Kernel.PkgTool {
        public String name() { return "mcp_read"; }
        public String capability() { return "mcp.call"; }
        public String description() { return "读一个 MCP 资源。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"server", "uri"}, new String[]{"string", "string"},
                    new String[]{"服务器名", "资源 uri"}),
                    new String[]{"uri"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return Mcp.readResource(ctx.app(), a.optString("server", ""), a.optString("uri", ""));
        }
    }

    static final class PluginInspect extends Kernel.PkgTool {
        public String name() { return "plugin_inspect"; }
        public String capability() { return "fs.read"; }
        public String description() { return "看扩展点里各注册了多少条（detail=true 列明细）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"detail"}, new String[]{"boolean"}, new String[]{"是否列明细"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String which = a.optString("lint", "").trim();
            if (!which.isEmpty()) {
                java.io.File d = new java.io.File(Plugin.root(ctx.app()), which);
                if (!d.isDirectory()) return "错误：没有这个插件目录 " + which;
                java.io.File mf = new java.io.File(d, "manifest.json");
                try {
                    org.json.JSONObject m = new org.json.JSONObject(Plugin.readText(mf));
                    return PluginLint.report(PluginLint.check(d, m));
                } catch (Exception e) {
                    return "错误：manifest.json 读不出来（" + e.getMessage() + "）";
                }
            }

            StringBuilder sb = new StringBuilder();
            sb.append("扩展点：\n");
            for (String pt : new String[]{Ext.SIDEBAR, Ext.SETTINGS, Ext.PANEL,
                    Ext.PROMPT, Ext.TOOL, Ext.MESSAGE, Ext.TOOLSTYLE}) {
                java.util.List<Ext.Contribution> l = Ext.list(pt);
                sb.append("  ").append(pt).append("：").append(l.size()).append(" 条");
                if (a.optBoolean("detail", false)) {
                    for (Ext.Contribution c : l) {
                        sb.append("\n    · ").append(c.id)
                          .append("  「").append(c.label).append("」  来自 ").append(c.pluginId);
                    }
                }
                sb.append("\n");
            }
            sb.append("\n插件：\n");
            java.util.List<Plugin> ps = Plugin.installed(ctx.app());
            if (ps.isEmpty()) sb.append("  （无）\n");
            for (Plugin p : ps) {
                sb.append("  · ").append(p.manifest.optString("id", "?"))
                  .append("  ").append(p.manifest.optString("name", ""))
                  .append(Plugin.isOn(ctx.app(), p.id) ? "  [启用]" : "  [停用]");
                JSONObject con = p.manifest.optJSONObject("contributes");
                if (con != null) {
                    StringBuilder parts = new StringBuilder();
                    for (String k : new String[]{"sidebar", "settings", "panel", "prompt",
                            "message", "toolstyle"}) {
                        JSONArray arr = con.optJSONArray(k);
                        if (arr != null && arr.length() > 0) {
                            if (parts.length() > 0) parts.append(" ");
                            parts.append(k).append("=").append(arr.length());
                        }
                    }
                    if (parts.length() > 0) sb.append("  {").append(parts).append("}");
                }
                sb.append("\n");
            }
            return sb.toString();
        }
    }

    static final class PlanPresent extends Kernel.PkgTool {
        public String name() { return "plan_present"; }
        public String capability() { return "ui.inspect"; }
        public String description() { return "把计划摆给用户看一眼，他同意才继续。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"plan"}, new String[]{"string"}, new String[]{"计划正文"}),
                    new String[]{"plan"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String plan = a.optString("plan", "").trim();
            if (plan.isEmpty()) return "错误：plan 不能为空";
            boolean go = ctx.confirm("计划确认", plan);
            return go ? "用户同意，按计划执行。" : "用户没有同意，先别动手——问清楚要改哪里。";
        }
    }

    static final class PlanSubmit extends Kernel.PkgTool {
        public String name() { return "plan_submit"; }
        public String capability() { return "ui.inspect"; }
        public String description() { return "计划模式的闸：提交计划，批准了才继续。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"plan"}, new String[]{"string"}, new String[]{"计划正文"}),
                    new String[]{"plan"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String plan = a.optString("plan", "").trim();
            if (plan.isEmpty()) return "错误：plan 不能为空";
            boolean ok = ctx.confirm("plan", plan);
            if (!ok) return "用户没有批准这个计划。不要执行，先问清他要改哪里。";
            return "计划已批准。按计划执行；中途要改主意就再交一份新计划。";
        }
    }

    /** 子代理：把一件独立的事丢给另一个自己去做，跑完拿结论回来。 */
    static final class Subagent extends Kernel.PkgTool {
        public String name() { return "subagent"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "起一个子代理去做一件独立的事，它跑完把结论返回给你。"
                    + "适合：互不依赖的调研、多个文件的独立检查。不适合：需要连续讨论的活。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"task", "preset", "model"}, new String[]{"string", "string", "string"},
                    new String[]{"交给子代理的任务（要写清目标与验收）",
                            "可选：用哪个子代理预设（导入插件里的 agents/*.md，名字见技能目录 agent.*）",
                            "模型，留空用默认"}),
                    new String[]{"task"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String task = a.optString("task", "").trim();
            if (task.isEmpty()) return "错误：task 不能为空";

            // 子代理预设：agents/*.md 导入后会变成 agent.<名字> 技能，
            // 这里把那段正文当"角色与流程"塞进任务，等价于给子代理一份系统提示。
            String preset = a.optString("preset", "").trim();
            if (!preset.isEmpty()) {
                try {
                    for (Skill.S sk : Skill.enabled(ctx.app())) {
                        String id = sk.id == null ? "" : sk.id;
                        if (!id.equalsIgnoreCase(preset) && !id.equalsIgnoreCase("agent." + preset)) continue;
                        task = "【角色与流程】\n" + sk.body + "\n\n【任务】\n" + task;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
            ctx.onTool("subagent", (preset.isEmpty() ? "" : preset + " · ")
                    + (task.length() > 24 ? task.substring(0, 24) + "…" : task));
            return ctx.agent().spawn(task, a.optString("model", ""));
        }
    }

    /** 同一件事做 N 轮，每轮基于上一轮改进。 */
    static final class Loop extends Kernel.PkgTool {
        public String name() { return "loop"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "把同一件事做 N 轮，每一轮基于上一轮的结论继续改进，最后给出终稿。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"instruction", "rounds"}, new String[]{"string", "integer"},
                    new String[]{"要做的事（写清验收标准）", "轮数，默认 3"}),
                    new String[]{"instruction"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String ins = a.optString("instruction", "").trim();
            if (ins.isEmpty()) return "错误：instruction 不能为空";
            int rounds = Math.max(1, Math.min(8, a.optInt("rounds", 3)));
            ctx.onTool("loop", rounds + " 轮");
            return ctx.agent().loop(ins, rounds);
        }
    }

    /** 同一件事跑 N 个版本，再让一个子代理挑最好的。 */
    static final class BestOf extends Kernel.PkgTool {
        public String name() { return "best_of"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "同一个任务跑 N 个不同思路的版本，再让一个子代理挑出最好的作为最终结果。"
                    + "适合结果形状不确定的活（设计、文案、方案）；不适合有唯一正确答案的活。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"task", "n"}, new String[]{"string", "integer"},
                    new String[]{"任务（写清验收标准）", "候选数，2-5，默认 3"}),
                    new String[]{"task"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {

                        String task = a.optString("task", "").trim();
                        if (task.isEmpty()) return "错误：缺少 task";
                        int n = Math.max(2, Math.min(5, a.optInt("n", 3)));
                        ctx.onTool("best_of", n + " 个候选");
                        java.util.List<String> cands = new java.util.ArrayList<>();
                        for (int i = 1; i <= n; i++) {
                            String variant = task + "\n\n（这是第 " + i + " 版，"
                                    + "请用不同的思路/结构给出完整结果，不要解释你在做第几版。）";
                            cands.add(ctx.agent().spawn(variant, ""));
                        }
                        StringBuilder ask = new StringBuilder();
                        ask.append("同一个任务有 ").append(n).append(" 个版本，请挑出最好的那一版，")
                           .append("并把它作为最终结果直接给出（可以小幅修改融合，但不要输出评审过程）。\n\n任务：")
                           .append(task).append("\n\n");
                        for (int i = 0; i < cands.size(); i++) {
                            ask.append("版本").append(i + 1).append("：\n").append(cands.get(i)).append("\n\n");
                        }
                        String best = ctx.agent().spawn(ask.toString(), "");
                        return "从 " + n + " 个候选里选出的最终结果：\n" + best;
        
        }
    }

    /** 多模型评审：同一个人问几个模型，再把各家答案合并。 */
    static final class Jury extends Kernel.PkgTool {
        public String name() { return "jury"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "同一个问题交给多个模型分别回答，再把各家结论合并成一份（保留正确的、指出分歧）。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"task", "models"}, new String[]{"string", "string"},
                    new String[]{"问题", "模型列表，逗号分隔；留空用设置里的 jury_models"}),
                    new String[]{"task"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {

                        String task = a.optString("task", "").trim();
                        if (task.isEmpty()) return "错误：缺少 task";
                        java.util.List<String> models = juryModels(ctx, a.optString("models", ""));
                        if (models.size() < 2) {
                            return "错误：至少需要两个模型才有\"评审\"的意义；"
                                    + "可在参数里给 models（逗号分隔），或在设置里填 jury_models";
                        }
                        ctx.onTool("jury", models.size() + " 个模型");
                        StringBuilder sb = new StringBuilder();
                        java.util.List<String> answers = new java.util.ArrayList<>();
                        for (String m : models) {
                            String ans = ctx.agent().spawn(task, m);
                            answers.add(ans);
                            sb.append("【").append(m).append("】\n").append(ans).append("\n\n");
                        }
                        // 合成：让主模型读各方答案，给出一份合并结论
                        StringBuilder ask = new StringBuilder();
                        ask.append("下面是同一个问题由不同模型给出的回答。请合并成一份更好的结论：")
                           .append("保留各自正确的部分，明确指出分歧，不要罗列来源。\n\n问题：")
                           .append(task).append("\n\n");
                        for (int i = 0; i < answers.size(); i++) {
                            ask.append("回答").append(i + 1).append("：\n").append(answers.get(i)).append("\n\n");
                        }
                        String merged = ctx.agent().spawn(ask.toString(), "");
                        return "各家结论：\n\n" + sb + "合并后：\n" + merged;
        
        }
    }

    /** 模型清单：参数优先，其次设置里的 jury_models，最后用主模型 + reasoner 兜底。 */
    private static java.util.List<String> juryModels(Kernel.Ctx ctx, String fromTool) {
        String raw = fromTool == null ? "" : fromTool.trim();
        if (raw.isEmpty()) {
            // 包配置优先；没设过就回落到旧的全局偏好（兼容老用户）
            raw = Kernel.conf(ctx.app(), "agent", "jury_models");
            if (raw == null || raw.trim().isEmpty()) raw = Prefs.get(ctx.app()).getString("jury_models", "");
        }
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String part : raw.split(",")) {
                String m = part.trim();
                if (!m.isEmpty()) out.add(m);
            }
        }
        if (out.isEmpty()) {
            out.add(ctx.modelName());
            if (!"deepseek-reasoner".equals(ctx.modelName())) out.add("deepseek-reasoner");
        }
        return new java.util.ArrayList<>(out);
    }

    /** 声明式编排：tasks 串行，或 stages × items 流水线。 */
    static final class Workflow extends Kernel.PkgTool {
        public String name() { return "workflow"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "声明式编排：给 tasks 数组就串行跑；给 stages + items 就跑流水线（每个 item 依次过所有 stage）。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"tasks", "stages", "items"}, new String[]{"array", "array", "array"},
                    new String[]{"串行任务数组", "流水线阶段数组", "流水线数据项"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            ctx.onTool("workflow", "编排");
            return ctx.agent().workflow(a);
        }
    }

    /** JS 脚本编排：sub() 拿模型结果。 */
    static final class WorkflowScript extends Kernel.PkgTool {
        public String name() { return "workflow_script"; }
        public String capability() { return "shell"; }
        public String description() {
            return "用 JS 写编排流程，脚本里调 sub() 拿模型结果。适合条件分支、循环这类复杂流程。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"code", "max_rounds"}, new String[]{"string", "integer"},
                    new String[]{"JS 代码", "最多几轮，默认 4"}),
                    new String[]{"code"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String code = a.optString("code", "");
            if (code.trim().isEmpty()) return "错误：需要 code";
            if (!ctx.gate("shell", "workflow_script")) return ctx.denied("shell");
            // 2026-12-26（安全 Medium）：编排脚本跑在完整 Node 里（能 require('child_process') / fs.rmSync）——
            // 命中不可回滚模式就先确认（Headless / 后台会话必拒）。
            if (Run.dangerousCode(code)) {
                if (!ctx.confirm("危险代码（不可回滚）", Run.capForConfirm(code))) {
                    return "用户拒绝了这段编排脚本（命中不可回滚：执行外部命令 / 递归删除）。不要换个写法重试。";
                }
            }
            return ctx.agent().workflowScript(code, Math.max(1, Math.min(6, a.optInt("max_rounds", 4))));
        }
    }

    /**
     * 安装一个原生界面插件（.zip 里有 plugin.json + classes.dex）。
     *
     * 这个工具解决的是"装得上"的问题：插件目录在应用私有空间，普通用户没法 adb push。
     * 模型把 zip 放进工作区，调它一次就装好了。
     */
    static final class UiPluginInstall extends Kernel.PkgTool {
        public String name() { return "ui_plugin_install"; }
        public String capability() { return "code.install"; }
        public String description() {
            return "安装一个原生界面插件：给一个 .zip（内含 plugin.json 与 classes.dex），"
                    + "装好后侧栏会出现它的入口。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"}, new String[]{"zip 路径（工作区内）"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path";
            java.io.File f = new java.io.File(rel);
            if (!f.isAbsolute()) f = new java.io.File(ctx.workspace(), rel);
            if (!f.isFile()) return "错误：找不到 " + rel;
            ctx.onTool("ui_plugin_install", f.getName());
            return UiPlugins.installFromZip(ctx.app(), f);
        }
    }
}

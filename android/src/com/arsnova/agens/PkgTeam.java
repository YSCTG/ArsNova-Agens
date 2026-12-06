package com.arsnova.agens;

import org.json.JSONObject;

/**
 * 能力包：智能体团队。
 *
 * 10 个工具里 9 个只依赖 `Team` / `TeamBoard` 两个公共类，直接搬。
 * 只有 `team_spawn` 要创建子代理，得等 AgentService——先留在 Agent 里。
 */
public final class PkgTeam {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("team", "智能体团队");
        p.version = "1.1";
        p.requires.add("agent");
        p.tools.add(new Spawn());
        p.tools.add(new List());
        p.tools.add(new Collect());
        p.tools.add(new Send());
        p.tools.add(new Wait());
        p.tools.add(new Stop());
        p.tools.add(new TaskCreate());
        p.tools.add(new TaskList());
        p.tools.add(new TaskGet());
        p.tools.add(new TaskUpdate());
        Kernel.register(p);
        Kernel.declare("team", "team_spawn", "team_list", "team_collect", "team_send", "team_wait", "team_stop",
                "task_create", "task_list", "task_get", "task_update", "team_spawn");
    }

    static final class List extends Kernel.PkgTool {
        public String name() { return "team_list"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "列出团队成员与状态。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return Team.list(); }
    }

    static final class Collect extends Kernel.PkgTool {
        public String name() { return "team_collect"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "取某个成员的结果。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name"}, new String[]{"string"}, new String[]{"成员名"}),
                    new String[]{"name"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return Team.collect(a.optString("name", "")); }
    }

    static final class Send extends Kernel.PkgTool {
        public String name() { return "team_send"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "给某个成员发消息。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"to", "message"}, new String[]{"string", "string"},
                    new String[]{"成员名", "消息正文"}),
                    new String[]{"to", "message"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return Team.send(a.optString("to", ""), a.optString("message", ""));
        }
    }

    static final class Wait extends Kernel.PkgTool {
        public String name() { return "team_wait"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "等成员状态变化（最多 timeout 秒）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"timeout"}, new String[]{"integer"}, new String[]{"超时秒数，默认 60"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return Team.waitChange(a.optInt("timeout", 60)); }
    }

    static final class Stop extends Kernel.PkgTool {
        public String name() { return "team_stop"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "中断某个成员。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name"}, new String[]{"string"}, new String[]{"成员名"}),
                    new String[]{"name"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return Team.interrupt(a.optString("name", "")); }
    }

    static final class TaskCreate extends Kernel.PkgTool {
        public String name() { return "task_create"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "在共享任务板上建一个任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"subject", "description", "blockedBy"},
                    new String[]{"string", "string", "string"},
                    new String[]{"标题", "详情", "依赖的任务 id，逗号分隔"}),
                    new String[]{"subject", "description"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String bl = a.optString("blockedBy", "");
            java.util.List<String> deps = new java.util.ArrayList<>();
            for (String x : bl.split(",")) if (!x.trim().isEmpty()) deps.add(x.trim());
            return TeamBoard.create(ctx.app(), a.optString("subject", ""),
                    a.optString("description", ""), deps);
        }
    }

    static final class TaskList extends Kernel.PkgTool {
        public String name() { return "task_list"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "列任务（可按状态过滤）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"status"}, new String[]{"string"}, new String[]{"pending/in_progress/completed"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return TeamBoard.list(ctx.app(), a.optString("status", ""));
        }
    }

    static final class TaskGet extends Kernel.PkgTool {
        public String name() { return "task_get"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "读一个任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"任务 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return TeamBoard.get(ctx.app(), a.optString("id", ""));
        }
    }

    static final class TaskUpdate extends Kernel.PkgTool {
        public String name() { return "task_update"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "改任务（claim/complete/release/edit/reassign）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id", "action", "expectedRevision", "owner", "subject", "description"},
                    new String[]{"string", "string", "integer", "string", "string", "string"},
                    new String[]{"任务 id", "动作", "乐观锁版本", "负责人", "标题", "详情"}),
                    new String[]{"id", "action"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return TeamBoard.update(ctx.app(), a.optString("id", ""), a.optString("action", ""),
                    a.optInt("expectedRevision", 0), a.optString("owner", ""),
                    a.optString("subject", ""), a.optString("description", ""));
        }
    }

    /** 起一个团队成员：有名字，之后能 send / collect / stop。 */
    static final class Spawn extends Kernel.PkgTool {
        public String name() { return "team_spawn"; }
        public String capability() { return "agent.spawn"; }
        public String description() {
            return "起一个团队成员去做一件事。成员有名字，之后可以 team_send 追加消息、team_collect 取结果。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "task"}, new String[]{"string", "string"},
                    new String[]{"成员名（小写短横线）", "交给它的任务"}),
                    new String[]{"name", "task"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String nm = a.optString("name", "").trim();
            String task = a.optString("task", "").trim();
            if (nm.isEmpty() || task.isEmpty()) return "错误：name 和 task 都要给";
            ctx.onTool("team_spawn", nm);
            return ctx.agent().spawnMember(nm, task);
        }
    }
}

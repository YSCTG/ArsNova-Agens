package com.arsnova.agens;

import org.json.JSONObject;

/**
 * 能力包：目标。
 *
 * 第三个真正搬进内核实现的包（前两个：文档、文件）。
 * 目标很简单——一句话，挂在会话上，每轮带着——但它的归属以前埋在 Agent 里。
 */
public final class PkgGoal {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("goal", "目标");
        p.version = "1.1";
        p.tools.add(new Set());
        p.tools.add(new Get());
        p.tools.add(new Clear());
        Kernel.register(p);
    }

    static final class Set extends Kernel.PkgTool {
        public String name() { return "goal_set"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "给当前会话定一个目标：后面的轮次都会带着它，做完用 goal_clear。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"text"}, new String[]{"string"}, new String[]{"目标，一句话"}),
                    new String[]{"text"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String g = a.optString("text", "").trim();
            if (g.isEmpty()) return "错误：text 不能为空";
            Goal.set(ctx.app(), ctx.sessionId(), g);
            ctx.onTool("goal", g.length() > 20 ? g.substring(0, 20) + "…" : g);
            return "目标已记下：" + g + "\n（后面的轮次都会带着它，做完记得 goal_clear）";
        }
    }

    static final class Get extends Kernel.PkgTool {
        public String name() { return "goal_get"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "读当前目标。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String g = Goal.get(ctx.app(), ctx.sessionId());
            return g.isEmpty() ? "当前没有设定目标。" : "当前目标：" + g;
        }
    }

    static final class Clear extends Kernel.PkgTool {
        public String name() { return "goal_clear"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "清除目标。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Goal.clear(ctx.app(), ctx.sessionId());
            return "目标已清除。";
        }
    }
}

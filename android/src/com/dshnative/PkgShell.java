package com.dshnative;

import org.json.JSONObject;

/**
 * 能力包：命令行与运行时。
 *
 * 这一族分两批搬：
 *   ✅ job_*（4 个）——只依赖 `Jobs` 这个公共类，干净利落；
 *   ⏳ sh / python / node / npm / py_install / py_packages——它们要 `Tools.ensure`、
 *      `Shell.runApp`、`runProcess`、`downloadBytes`、`dangerousCommand` 这些
 *      Agent 私有辅助，得先抽成公共工具类（`Run.java`）才搬得动。
 *      硬搬过一次，32 个编译错误，回退了——不留跑不通的代码。
 */
public final class PkgShell {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("shell", "命令行与运行时");
        p.version = "1.1";
        p.requires.add("fs");
        p.tools.add(new JobStart());
        p.tools.add(new JobList());
        p.tools.add(new JobOutput());
        p.tools.add(new JobKill());
        Kernel.register(p);
        // 另外 6 个仍是"只登记归属"，实现在 Agent 里
        Kernel.declare("shell", "sh", "python", "node", "npm", "py_install", "py_packages");
    }

    static final class JobStart extends Kernel.PkgTool {
        public String name() { return "job_start"; }
        public String capability() { return "shell"; }
        public String description() { return "起一个后台命令，立刻返回任务 id；用 job_output 看输出。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"command", "label"}, new String[]{"string", "string"},
                    new String[]{"要执行的命令", "显示名"}),
                    new String[]{"command"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String cmd = a.optString("command", "").trim();
            if (cmd.isEmpty()) return "错误：command 不能为空";
            Jobs.Job j = Jobs.start(ctx.app(), cmd, a.optString("label", ""));
            ctx.onTool("job_start", j.label);
            return "已启动后台任务 " + j.id + "（" + j.label + "）。用 job_output 看输出，job_list 看全部。";
        }
    }

    static final class JobList extends Kernel.PkgTool {
        public String name() { return "job_list"; }
        public String capability() { return "fs.read"; }
        public String description() { return "列后台任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            java.util.List<Jobs.Job> all = Jobs.all();
            if (all.isEmpty()) return "没有后台任务。";
            StringBuilder sb = new StringBuilder();
            for (Jobs.Job j : all) {
                sb.append(j.id).append("  ").append(j.label).append("  ").append(j.status()).append('\n');
            }
            return sb.toString();
        }
    }

    static final class JobOutput extends Kernel.PkgTool {
        public String name() { return "job_output"; }
        public String capability() { return "fs.read"; }
        public String description() { return "读后台任务的输出（wait 秒内等它出结果）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id", "wait"}, new String[]{"string", "integer"},
                    new String[]{"任务 id", "等待秒数"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            Jobs.Job j = Jobs.get(id);
            if (j == null) return "错误：没有这个任务 " + id;
            String out = Jobs.output(j, Math.max(0, a.optInt("wait", 0)) * 1000L);
            if (out.length() > 8000) out = "…（只显示尾部）\n" + out.substring(out.length() - 8000);
            return "[" + j.id + " " + j.status() + "]\n" + out;
        }
    }

    static final class JobKill extends Kernel.PkgTool {
        public String name() { return "job_kill"; }
        public String capability() { return "shell"; }
        public String description() { return "结束后台任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"任务 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Jobs.Job j = Jobs.get(a.optString("id", "").trim());
            if (j == null) return "错误：没有这个任务";
            Jobs.kill(j);
            return "已请求结束 " + j.id;
        }
    }
}

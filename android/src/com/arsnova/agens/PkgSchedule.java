package com.arsnova.agens;

import org.json.JSONObject;

/**
 * 能力包：定时任务。
 *
 * 从 Agent 搬来的实现，加上它自己的 schema。
 * 依赖内核的 sessionId / app 两个钩子，别的不碰宿主。
 */
public final class PkgSchedule {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("schedule", "定时任务");
        p.version = "1.1";
        p.tools.add(new List());
        p.tools.add(new Add());
        p.tools.add(new Remove());
        Kernel.register(p);
    }

    static final class List extends Kernel.PkgTool {
        public String name() { return "schedule_list"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "列出定时任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            java.util.List<Schedule.Task> all = Schedule.list(ctx.app());
            if (all.isEmpty()) return "没有定时任务。";
            StringBuilder sb = new StringBuilder();
            for (Schedule.Task t : all) {
                sb.append(t.id).append("  ").append(t.name)
                  .append("  每 ").append(t.intervalMin).append(" 分钟")
                  .append(t.enabled ? "" : "  （已停用）").append('\n');
            }
            return sb.toString();
        }
    }

    static final class Add extends Kernel.PkgTool {
        public String name() { return "schedule_add"; }
        /**
         * 定时任务到点由 ScheduleRunService 以 Headless（无人值守）跑模型写的 prompt ——
         * 创建它必须经用户确认（schedule.add：CONFIRM + 后台/无人值守会话硬拒，H-2）。
         */
        public String capability() { return "schedule.add"; }
        public String description() {
            return "建定时任务。间隔用 minutes；也可以给 cron、daily(HH:mm)、weekly(「1,3,5 09:00」)。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"name", "prompt", "minutes", "cron", "daily", "weekly"},
                    new String[]{"string", "string", "integer", "string", "string", "string"},
                    new String[]{"任务名", "到点要做什么", "间隔分钟，默认 60",
                            "cron 表达式（分 时 日 月 周）", "每天几点，如 09:00", "每周，如「1,3,5 09:00」"}),
                    new String[]{"name", "prompt"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String nm = a.optString("name", "").trim();
            String pr = a.optString("prompt", "").trim();
            int mins = Math.max(1, a.optInt("minutes", 60));
            String cron = a.optString("cron", "").trim();
            String daily = a.optString("daily", "").trim();
            String weekly = a.optString("weekly", "").trim();
            if (nm.isEmpty() || pr.isEmpty()) return "错误：name 和 prompt 都要给";

            // 三种写法互斥：cron 表达式 / 每天 HH:mm / 每周「1,3,5 09:00」
            if (!daily.isEmpty()) {
                String[] hm = daily.split(":");
                if (hm.length != 2) return "错误：daily 要写成 HH:mm，例如 09:00";
                cron = Integer.parseInt(hm[1].trim()) + " " + Integer.parseInt(hm[0].trim()) + " * * *";
            } else if (!weekly.isEmpty()) {
                String[] parts = weekly.trim().split("\\s+");
                if (parts.length != 2) return "错误：weekly 要写成「1,3,5 09:00」（1=周一，7=周日）";
                String[] hm = parts[1].split(":");
                if (hm.length != 2) return "错误：weekly 的时间要写成 HH:mm";
                String dows = parts[0].replace("7", "0");
                cron = Integer.parseInt(hm[1].trim()) + " " + Integer.parseInt(hm[0].trim())
                        + " * * " + dows;
            }
            try {
                Schedule.Task t = Schedule.add(ctx.app(), nm, pr, mins, cron);
                ctx.onTool("schedule_add", nm);
                String when = t.cron.isEmpty()
                        ? "每 " + mins + " 分钟"
                        : ("cron「" + t.cron + "」，下次 " + Schedule.describeNext(t));
                return "已建定时任务 " + (t == null ? "" : t.id) + "（" + nm + "，" + when + "）。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }
    }

    static final class Remove extends Kernel.PkgTool {
        public String name() { return "schedule_remove"; }
        public String capability() { return "agent.spawn"; }
        public String description() { return "删除定时任务。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"任务 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Schedule.remove(ctx.app(), a.optString("id", "").trim());
            Schedule.arm(ctx.app());
            return "已删除。";
        }
    }
}

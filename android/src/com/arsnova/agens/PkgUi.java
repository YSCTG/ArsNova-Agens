package com.arsnova.agens;

import org.json.JSONObject;

/**
 * 能力包：无障碍界面控制。
 *
 * 5 个工具全靠 `UiAgentService`，本来就是薄封装——搬起来干净利落。
 * 它们需要的宿主钩子只有 gate / denied / onTool，一个都没多要。
 */
public final class PkgUi {

    public static final int UI_MAX_NODES = 400;

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("ui", "无障碍界面控制");
        p.version = "1.1";
        p.tools.add(new Dump());
        p.tools.add(new Tap());
        p.tools.add(new Input());
        p.tools.add(new Gesture());
        p.tools.add(new TypeText());
        Kernel.register(p);
    }

    static final class Dump extends Kernel.PkgTool {
        public String name() { return "ui_dump"; }
        public String capability() { return "ui.inspect"; }
        public String description() {
            return "把当前界面的可访问节点树读出来（文本/位置/是否可点），image=true 时再截一张图。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"max_nodes", "image"}, new String[]{"integer", "boolean"},
                    new String[]{"最多几个节点，默认 400", "是否同时截图"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String dump = uiDump(ctx, a.optInt("max_nodes", UI_MAX_NODES));
            if (a.optBoolean("image", false)) {
                UiAgentService svc0 = UiAgentService.get();
                if (svc0 == null) return dump + "\n（截图：无障碍服务没开，跳过）";
                String snap = svc0.captureObservation(ctx.app().getFilesDir());
                return dump + "\n截图：" + snap;
            }
            return dump;
        }
    }

    static final class Tap extends Kernel.PkgTool {
        public String name() { return "ui_tap"; }
        public String capability() { return "ui.act"; }
        public String description() { return "点界面元素：按文字、按索引或按坐标。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"text", "index", "x", "y", "observation"},
                    new String[]{"string", "integer", "integer", "integer", "string"},
                    new String[]{"要点的文字", "节点索引", "x 坐标", "y 坐标", "操作前的界面指纹"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            return uiTap(a, ctx);
        }
    }

    static final class Input extends Kernel.PkgTool {
        public String name() { return "ui_input"; }
        public String capability() { return "ui.act"; }
        public String description() { return "在坐标处输入文字，submit=true 时回车提交。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"x", "y", "text", "submit", "observation"},
                    new String[]{"integer", "integer", "string", "boolean", "string"},
                    new String[]{"x", "y", "要输入的文字", "是否提交", "操作前的界面指纹"}),
                    new String[]{"x", "y", "text"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            UiAgentService svc = UiAgentService.get();
            if (svc == null) return "错误：无障碍服务没开";
            String chk = svc.checkObservation(a.optString("observation", ""),
                    a.optInt("x", 0), a.optInt("y", 0));
            if (chk != null) return chk;
            return svc.input(a.optInt("x", 0), a.optInt("y", 0),
                    a.optString("text", ""), a.optBoolean("submit", false));
        }
    }

    static final class Gesture extends Kernel.PkgTool {
        public String name() { return "ui_gesture"; }
        public String capability() { return "ui.act"; }
        public String description() { return "执行一串手势（滑动/长按等），steps 是步骤数组。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"steps", "gap", "observation"},
                    new String[]{"array", "integer", "string"},
                    new String[]{"步骤数组", "每步间隔毫秒，默认 120", "操作前的界面指纹"}),
                    new String[]{"steps"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            UiAgentService svc = UiAgentService.get();
            if (svc == null) return "错误：无障碍服务没开";
            org.json.JSONArray st = a.optJSONArray("steps");
            if (st == null) return "错误：需要 steps 数组";
            String cg = svc.checkObservation(a.optString("observation", ""), 0, 0);
            if (cg != null && !cg.contains("不在")) return cg;
            return svc.gestureScript(st, a.optInt("gap", 120));
        }
    }


    /** 往输入框写字：无障碍 ACTION_SET_TEXT，写不进去退回剪贴板粘贴。
     *
     *  这个工具以前**只在清单里、没有实现**——模型调到它只会得到"没有这个工具"。
     *  搬家时顺手抓出来的，属于这次重构的附带收益。 */
    static final class TypeText extends Kernel.PkgTool {
        public String name() { return "ui_type"; }
        public String capability() { return "ui.act"; }
        public String description() {
            return "往输入框写字（无障碍 ACTION_SET_TEXT，不需要 root）。"
                    + "先 ui_dump 找输入框的 #序号，再用 index 指定；不传 index 就写进当前聚焦的输入框。"
                    + "整段替换，不是逐字敲。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"text", "index"}, new String[]{"string", "integer"},
                    new String[]{"要写入的文字", "ui_dump 里的 #序号（输入框那一行）"}),
                    new String[]{"text"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            UiAgentService svc = UiAgentService.get();
            if (svc == null) return "错误：无障碍服务没开";
            String text = a.optString("text", "");
            int index = a.has("index") ? a.optInt("index", -1) : -1;
            if (!ctx.gate("ui.act", "type " + text.length() + " chars")) return ctx.denied("ui.act");
            ctx.onTool("ui_type", text.length() + " 字符");
            return svc.setTextAt(index, text);
        }
    }

    // ===================== 实现（从 Agent 搬来） =====================

    public static String uiDump(Kernel.Ctx ctx, int max) {
        if (!ctx.gate("ui.read", "dump")) return ctx.denied("ui.read");
        if (max <= 0 || max > 300) max = PkgUi.UI_MAX_NODES;
        UiAgentService svc = UiAgentService.get();
        // 进程刚起来时服务可能还没连上（onServiceConnected 是异步的）。
        // 系统里明明开着，就别急着退化到 shell。
        if (svc == null && UiAgentService.isReady()) {
            for (int i = 0; i < 20 && svc == null; i++) {
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                svc = UiAgentService.get();
            }
        }
        String s;
        if (svc != null) {
            s = svc.dump(max);
        } else {
            return "错误：既没有无障碍，也没有 Shizuku（设置 → 环境 → Shizuku）";
        }
        // 把节点数打进工具卡：回灌给模型的正文不上屏，但"这次读到多少"应该看得见
        int nodes = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') nodes++;
        ctx.onTool("ui_dump", nodes + " 节点");
        return "点哪一项就用 ui_tap text=\"那句话\" 或 index=N\n" + s;
    }

    public static String uiTap(JSONObject a, Kernel.Ctx ctx) {
        UiAgentService svc = UiAgentService.get();

        if (svc == null) return "错误：既没有无障碍，也没有 Shizuku";
        String text = a.optString("text", "");
        int index = a.has("index") ? a.optInt("index", -1) : -1;
        boolean hasXY = a.has("x") && a.has("y");

        String target = !text.isEmpty() ? ("text=" + text)
                : (index >= 0 ? ("index=" + index) : (hasXY ? ("(" + a.optInt("x") + "," + a.optInt("y") + ")") : "?"));
        if (!ctx.gate("ui.act", "tap " + target)) return ctx.denied("ui.act");

        // 用坐标时，若带了 observation 就先核对界面没变
        if (hasXY && a.has("observation")) {
            String chk = svc.checkObservation(a.optString("observation", ""),
                    a.optInt("x", 0), a.optInt("y", 0));
            if (chk != null) return chk;
        }

        ctx.onTool("ui_tap", target);
        boolean done;
        if (!text.isEmpty()) done = svc.tapText(text);
        else if (index >= 0) done = svc.tapIndex(index);
        else if (hasXY) done = svc.tap(a.optInt("x"), a.optInt("y"));
        else return "错误：要给出 text、index 或 x/y 之一";

        if (!done) return "点击失败。" + (text.isEmpty() ? "" : "界面里没找到包含 \"" + text + "\" 的节点。") + "先 ui_dump 看一遍再决定。";
        return "已点击 " + target + "。界面可能变了，ui_dump 再看一次。";
    }
}

package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 内置工具目录（纯数据 + 参数 schema 辅助）。
 *
 * 从 Agent 里抽出来的：{@code buildTools()} 原先 433 行，夹在会话循环、HTTP 解析、
 * 思考模式处理之间，加或改一个工具要在一大坨状态代码里翻。
 * 工具定义本身只是"名字 + 描述 + 参数 + 需要的能力"，与对话逻辑无关。
 *
 * 能力门禁仍留在 Agent.add(...)：只有对应能力此刻开启，工具才进清单。
 */
public final class ToolCatalog {

    private ToolCatalog() {}

    public static int count(android.content.Context c) {
        int n = 0;
        for (String name : ALL_TOOL_NAMES) {
            if (Kernel.allowed(c, name)) n++;
        }
        return n;
    }

    /** 所有内置工具名（给 count 与自检用；漏写名字只会让计数偏小，不影响真实注册）。 */
    private static final java.util.Set<String> ALL_TOOL_NAMES = new java.util.LinkedHashSet<>(
            java.util.Arrays.asList("adb", "apk_install", "app_build", "app_launch", "app_list", "app_new", "app_run", "ask_user", "best_of", "browser_click", "browser_enter", "browser_js", "browser_open", "browser_text", "browser_type", "clip_read", "clip_write", "dev_diag", "dev_export", "dev_info", "dev_selfcheck", "dev_webui", "plugin_lint", "plugin_new", "plugin_pack", "fs_edit", "fs_restore", "fs_glob", "fs_grep", "fs_list", "fs_read", "fs_write", "game_build", "game_new", "goal_clear", "goal_get", "goal_set", "image_read", "job_kill", "job_list", "job_output", "job_start", "jury", "loop", "mcp_read", "mcp_resources", "net_fetch", "node", "notify", "npm", "office_pdf", "office_preview", "office_read", "office_restyle", "office_template", "office_write", "plan_present", "plan_submit", "plugin_inspect", "plugin_sign", "py_install", "py_packages", "python", "render", "schedule_add", "schedule_list", "schedule_remove", "screenshot", "sh", "skill", "subagent", "task_create", "task_get", "task_list", "task_update", "team_collect", "team_list", "team_send", "team_spawn", "team_stop", "team_wait", "todo", "ui_dump", "ui_gesture", "ui_plugin_install", "ui_input", "ui_tap", "ui_type", "video_audio", "video_frame", "video_scan", "web_search", "workflow", "workflow_script", "vdisplay_caps", "vdisplay_open", "vdisplay_launch", "vdisplay_list", "vdisplay_dump", "vdisplay_screenshot", "vdisplay_tap", "vdisplay_type", "vdisplay_input", "vdisplay_gesture", "vdisplay_handoff", "vdisplay_close"));

    /** 宿主认识的内置工具名（fail-closed 的兜底白名单）。 */
    public static boolean knows(String name) {
        return name != null && ALL_TOOL_NAMES.contains(name);
    }

    public static void note(String name) {
        ALL_TOOL_NAMES.add(name);
    }

    static void fill(Agent a) {
        final java.util.List<Kernel.PkgTool> all = Kernel.tools(a.ctx);
        // 唯一来源：能力包（内核注册）。以前这里还有一段手写的 86 个工具定义，
        // 全部与包重复、运行时被重名去重跳过——是死代码，已删除。
        // 逐个工具单独 try：一个包的 schema() 出错只该丢它自己，
        // 不该把排在它后面的所有工具一起吞掉。
        // 之前整个循环包在一个 catch 里，结果 relay 这种排在末尾的包整体消失，
        // 表现成"模型说某个工具不存在"，还查不出是谁的锅。
        for (Kernel.PkgTool t : all) {
            try {
                a.add(t.capability(), tool(t.name(), t.description(), t.schema()));
            } catch (Throwable e) {
                android.util.Log.e("ARN", "工具 schema 出错，跳过：" + t.name() + " → " + e);
            }
        }
    }

    public static JSONObject tool(String name, String desc, JSONObject params) throws Exception {
        JSONObject fn = new JSONObject();
        fn.put("name", name);
        fn.put("description", desc);
        fn.put("parameters", params);
        JSONObject t = new JSONObject();
        t.put("type", "function");
        t.put("function", fn);
        return t;
    }

    public static JSONObject schema(JSONObject properties, String[] required) throws Exception {
        JSONObject s = new JSONObject();
        s.put("type", "object");
        s.put("properties", properties);
        if (required != null && required.length > 0) {
            JSONArray r = new JSONArray();
            for (String x : required) r.put(x);
            s.put("required", r);
        }
        return s;
    }

    public static JSONObject props(String[] names, String[] types, String[] descs) throws Exception {
        JSONObject p = new JSONObject();
        if (types.length != names.length || descs.length != names.length) {
            throw new IllegalStateException("props 数组长度不一致: names=" + names.length
                    + " types=" + types.length + " descs=" + descs.length);
        }
        for (int i = 0; i < names.length; i++) {
            JSONObject o = new JSONObject();
            o.put("type", types[i]);
            o.put("description", descs[i]);
            p.put(names[i], o);
        }
        return p;
    }

    public static String[] requiredOf(JSONObject params) {
        JSONArray req = params == null ? null : params.optJSONArray("required");
        if (req == null) return new String[]{};
        String[] out = new String[req.length()];
        for (int i = 0; i < req.length(); i++) out[i] = req.optString(i, "");
        return out;
    }

    public static JSONObject obj(String name, String type, String desc) throws Exception {
        JSONObject p = new JSONObject();
        JSONObject o = new JSONObject();
        o.put("type", type);
        o.put("description", desc);
        p.put(name, o);
        return p;
    }
}

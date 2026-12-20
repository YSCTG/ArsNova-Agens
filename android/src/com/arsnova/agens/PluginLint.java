package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 插件清单校验。
 *
 * 以前 `valid()` 只回一个 boolean：错在哪、为什么被拒，作者完全不知道——
 * 装上没反应，只能猜。这个类把"为什么"说清楚。
 *
 * 校验分两级：
 *   error   拒绝装载（缺 id、申请不存在的能力、工具没有 impl…）
 *   warning 照常装载，但说出来（工具名会和内置冲突、缺 description…）
 */
public final class PluginLint {

    private PluginLint() {}

    public static final class Issue {
        public final boolean fatal;
        public final String where, why;
        Issue(boolean fatal, String where, String why) {
            this.fatal = fatal; this.where = where; this.why = why;
        }
        @Override public String toString() {
            return (fatal ? "✗ " : "! ") + where + "：" + why;
        }
    }

    public static List<Issue> check(File dir, JSONObject m) {
        List<Issue> out = new ArrayList<>();
        if (m == null) {
            out.add(new Issue(true, "manifest.json", "读不出来或者不是 JSON"));
            return out;
        }

        String id = m.optString("id", "").trim();
        if (id.isEmpty()) out.add(new Issue(true, "id", "不能为空（建议反向域名风格，如 com.example.weather）"));
        else if (!Market.safeName(id)) out.add(new Issue(true, "id", "只能有字母数字和 . _ -，且不能以 . 开头或结尾"));

        JSONArray caps = m.optJSONArray("capabilities");
        if (caps == null) out.add(new Issue(true, "capabilities", "必须是数组（没有能力就别申请，写 []）"));
        else {
            for (int i = 0; i < caps.length(); i++) {
                String c = caps.optString(i, "");
                if (Policy.cap(c) == null) {
                    out.add(new Issue(true, "capabilities", "不认识的能力 \"" + c + "\"（可用的见 PLUGINS.md）"));
                }
            }
        }

        JSONArray tools = m.optJSONArray("tools");
        int validTools = 0;
        if (tools != null) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject t = tools.optJSONObject(i);
                if (t == null) { out.add(new Issue(true, "tools[" + i + "]", "不是对象")); continue; }
                String tn = t.optString("name", "").trim();
                if (tn.isEmpty()) { out.add(new Issue(true, "tools[" + i + "]", "缺 name")); continue; }
                if (!tn.matches("[a-z0-9_]+")) {
                    out.add(new Issue(true, "tools[" + i + "]", "名字 \"" + tn + "\" 只能用小写字母、数字、下划线"));
                }
                if (!seen.add(tn)) out.add(new Issue(true, "tools[" + i + "]", "名字重复：" + tn));
                if (t.optString("description", "").trim().isEmpty()) {
                    out.add(new Issue(false, "tools[" + i + "]", "建议写 description——模型靠它决定什么时候用"));
                }

                JSONObject impl = t.optJSONObject("impl");
                if (impl == null) { out.add(new Issue(true, "tools[" + i + "].impl", "缺实现")); continue; }
                String kind = impl.optString("kind", "");
                String cap = PkgExt.capOf(kind);
                if (cap.isEmpty()) {
                    out.add(new Issue(true, "tools[" + i + "].impl.kind",
                            "不支持的动作 \"" + kind + "\"（可用：http / app / file / html / python）"));
                    continue;
                }
                if (caps != null && !contains(caps, cap)) {
                    out.add(new Issue(true, "tools[" + i + "]", kind + " 动作需要申请能力 " + cap));
                }
                // 各动作的必填字段
                if ("http".equals(kind) && impl.optString("url", "").trim().isEmpty()) {
                    out.add(new Issue(true, "tools[" + i + "].impl", "http 动作缺 url"));
                }
                if ("app".equals(kind) && impl.optString("package", "").trim().isEmpty()) {
                    out.add(new Issue(true, "tools[" + i + "].impl", "app 动作缺 package"));
                }
                if ("file".equals(kind) && impl.optString("path", "").trim().isEmpty()) {
                    out.add(new Issue(true, "tools[" + i + "].impl", "file 动作缺 path"));
                }
                if ("python".equals(kind) && impl.optString("code", "").trim().isEmpty()
                        && impl.optString("file", "").trim().isEmpty()) {
                    out.add(new Issue(true, "tools[" + i + "].impl", "python 动作缺 code 或 file"));
                }
                // schema 文件存在吗
                String sp = t.optString("schema", "").trim();
                if (!sp.isEmpty() && !new File(dir, sp).isFile()) {
                    out.add(new Issue(false, "tools[" + i + "].schema", "找不到文件 " + sp + "（会用空参数表）"));
                }
                validTools++;
            }
        }

        JSONArray skills = m.optJSONArray("skills");
        JSONArray panels = m.optJSONArray("panels");
        // 钩子也算"提供了东西"：只有 hooks.json 的插件（比如从别家导入的拦截器）
        // 本来就是独立起点，不能因为没工具就判死。
        JSONArray hooksArr = m.optJSONArray("hooks");
        if (validTools == 0 && (skills == null || skills.length() == 0)
                && (panels == null || panels.length() == 0)
                && (hooksArr == null || hooksArr.length() == 0)) {
            out.add(new Issue(true, "tools", "这个插件什么也没提供：至少给一个工具、技能、面板或钩子"));
        }
        return out;
    }

    private static boolean contains(JSONArray a, String v) {
        for (int i = 0; i < a.length(); i++) if (v.equals(a.optString(i, ""))) return true;
        return false;
    }

    /** 给人看的一段话：没问题就一句"通过"，有问题逐条列。 */
    public static String report(List<Issue> issues) {
        if (issues.isEmpty()) return "清单检查通过。";
        StringBuilder sb = new StringBuilder();
        int fatal = 0;
        for (Issue i : issues) {
            if (i.fatal) fatal++;
            sb.append(i.toString()).append('\n');
        }
        sb.append('\n').append(fatal == 0 ? "可以装载（有建议项）。" : "有 " + fatal + " 个致命问题，会被拒绝装载。");
        return sb.toString();
    }
}

package com.arsnova.agens;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * DSH Workflow：32 条技能，随 APK 一起发（assets/skills.json），插件还能再追加。
 *
 * 「集成」在这里的含义很具体：
 *  - 一个总开关（builtin.skills），关掉就完全不进系统提示、skill 工具也读不到
 *  - 常驻目录只列 {@link #ACTIVE} 那 11 条（省上下文，也免得多到每条都不执行）；
 *    其余仍可按 id 读到——总开关是全有或全无，没有"每技能一个开关"这种东西
 *  - 模型看到的是「技能目录 + 什么时候该读」，正文按需用 skill 工具取，不塞进每一轮
 */
public final class Skill {

    public static final class S {
        public final String id;
        public final String name;
        public final String desc;
        public final String body;

        public S(String id, String name, String desc, String body) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.body = body;
        }
    }

    private static List<S> cache;
    /** 内置技能的 id（用来区分"内置但没进常驻目录"和"插件带来的"）。 */
    private static java.util.Set<String> builtinIds = new java.util.HashSet<>();

    /**
     * 常驻目录只列这些，其余不进系统提示。
     *
     * 32 条全列是 3.7k 字符、每一轮都要付；更要紧的是规则越多，模型对每一条的执行率越低。
     * 所以常驻只留两类：手机场景真的会走的**长流程**，和三个中文产出模板。
     * PR 生命周期那几条（ship / pr / pr-comments / ready / revive / adopt / watch-pr）
     * 与桌面长会话那几条（catchup / context-reset / ledger / sharpen / help）仍留在 skills.json，
     * 被点名时按 id 照样读得到，只是不占常驻目录。
     * 插件带来的技能不受这个白名单限制，照旧全列。
     */
    private static final java.util.Set<String> ACTIVE = new java.util.HashSet<>(
            java.util.Arrays.asList(
                    "ds-plan-loop", "ds-verify-loop", "ds-review-loop",
                    "ds-unstick", "ds-lessons", "ds-jury", "ds-tdd", "ds-swarm",
                    "office-weekly", "office-retro", "office-proposal", "anp-plugin"));

    private Skill() {}

    /** 技能表变了（装了/卸了插件）要作废缓存。 */
    public static synchronized void invalidate() { cache = null; }

    public static synchronized List<S> all(Context c) { return all(c, true); }

    public static synchronized List<S> all(Context c, boolean includeLab) {
        if (cache != null && includeLab) return cache;
        List<S> out = new ArrayList<>();
        try {
            InputStream in = c.getAssets().open("skills.json");
            byte[] buf = new byte[in.available()];
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n <= 0) break;
                read += n;
            }
            in.close();
            JSONArray arr = new JSONArray(new String(buf, 0, read, "UTF-8"));
            builtinIds = new java.util.HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                builtinIds.add(o.optString("id"));
                out.add(new S(o.optString("id"), o.optString("name"),
                        o.optString("desc"), o.optString("body")));
            }
        } catch (Exception ignored) {}
        // 插件带来的技能：市场装的 + .anp 装的，两条通道都合并进来。
        // （之前只读了市场那条，导致 .anp 里声明的 skills 永远看不到。）
        List<JSONObject> fromPlugins = new ArrayList<>();
        try { fromPlugins.addAll(Market.installedSkills(c)); } catch (Throwable ignored) {}
        try { fromPlugins.addAll(Plugin.allSkills(c, includeLab)); } catch (Throwable ignored) {}
        try {
            for (JSONObject o : fromPlugins) {
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                boolean dup = false;
                for (S e : out) if (e.id.equals(id)) { dup = true; break; }
                if (!dup) out.add(new S(id, o.optString("name", id),
                        o.optString("desc", ""), o.optString("body", "")));
            }
        } catch (Throwable ignored) {}
        cache = out;
        return out;
    }

    public static S byId(Context c, String id) {
        if (id == null) return null;
        for (S s : all(c)) if (s.id.equals(id) || s.name.equals(id)) return s;
        return null;
    }

    /**
     * 进常驻目录的技能：内置的按 ACTIVE 白名单筛，插件带来的全要。
     * （正文不受此限——{@link #byId} 对全部技能有效，被点名时照样能读。）
     */
    public static List<S> enabled(Context c) { return enabled(c, true); }

    public static List<S> enabled(Context c, boolean includeLab) {
        java.util.Set<String> keep = activeIds(c);
        List<S> out = new ArrayList<>();
        for (S s : all(c, includeLab)) {
            if (!builtinIds.contains(s.id) || keep.contains(s.id)) out.add(s);
        }
        return out;
    }

    /** 常驻白名单：优先读技能包的 active 配置（PkgSkills），读不到才用内置默认。 */
    private static java.util.Set<String> activeIds(Context c) {
        String v = null;
        try { v = Kernel.conf(c, "skills", "active"); } catch (Throwable ignored) {}
        if (v == null || v.trim().isEmpty()) return ACTIVE;
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String one : v.split(",")) {
            String t = one.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out.isEmpty() ? ACTIVE : out;
    }

    public static int enabledCount(Context c) { return enabledCount(c, true); }

    public static int enabledCount(Context c, boolean includeLab) {
        return enabled(c, includeLab).size();
    }

    /** 一行一个：给系统提示用。描述截到 first sentence，省上下文。 */
    public static String catalog(Context c) { return catalog(c, true); }

    public static String catalog(Context c, boolean includeLab) {
        StringBuilder sb = new StringBuilder();
        for (S s : enabled(c, includeLab)) {
            String d = s.desc == null ? "" : s.desc.replace('\n', ' ').trim();
            int dot = d.indexOf(". ");
            if (dot > 20) d = d.substring(0, dot + 1);
            if (d.length() > 110) d = d.substring(0, 110) + "…";
            sb.append("- ").append(s.id);
            if (!d.isEmpty()) sb.append(" — ").append(d);
            sb.append('\n');
        }
        return sb.toString();
    }
}

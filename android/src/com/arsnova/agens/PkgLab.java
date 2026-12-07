package com.arsnova.agens;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

import org.json.JSONObject;

/**
 * 包：实验性插件（实验室）。
 *
 * 这是「ArsNova Mode」的另一半：那个模式里模型会自己找/写插件，这里给人开关。
 * 分工很明确 ——
 *   · 机器决定"找什么、写什么"（在 ArsNova Mode 里做）；
 *   · 人决定"能不能进日常"（在这里点一下）。
 *
 * 实验室里的插件 scope=lab，只在 ArsNova Mode 加载，Agens Mode 的工具清单一个字节都不受影响。
 * 点「提升到标准」= 把 manifest 的 scope 改成 user，下个会话起标准模式就能用；
 * 点「删除」= 整个目录删掉（模板写歪了就丢，不留在那里占上下文）。
 *
 * 另外两个工具是"先搜再写"的入口：能买到/装到就不自己造。
 */
public final class PkgLab {

    private PkgLab() {}

    /**
     * 独立 dex 包的入口：内核用反射调用，必须 public + 无参。
     * 有工具的包必须做成真插件（可开关、可单独装载），而不是编译在宿主里。
     */
    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("lab", "实验性插件");
        p.version = "1.1";
        p.label = "实验性插件";
        p.hint = "找现成实现 / 装市场条目（ArsNova Mode 用）";
        p.tools.add(new FindTool());
        p.tools.add(new InstallTool());
        p.sections.add(new LabSection());
        Kernel.register(p);
    }

    /** 有没有实验室产物（别的包要判断时用）。 */
    public static int count(Context c) {
        int n = 0;
        for (Plugin p : Plugin.installed(c)) if ("lab".equals(p.scope())) n++;
        return n;
    }

    /**
     * 先搜再写。
     *
     * 顺序是"能拿到就不自己造"：
     *   1) 已装插件（含实验室）—— 同一个东西别写第二遍
     *   2) 市场目录 —— 有就 plugin_install
     *   3) 全网（GitHub / npm）—— 找现成项目，能包一层就用，不能就移植
     * 都没有才让模型自己写。省 token，也省得造出一堆近似重复的东西。
     */
    static final class FindTool extends Kernel.PkgTool {
        public String name() { return "plugin_find"; }
        public String capability() { return "fs.read"; }
        public String description() {
            return "先搜再写：在本机已装插件、市场目录、以及全网（GitHub / npm）里找现成实现。"
                    + "写新插件之前先调它；where=web 才会联网搜。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"query", "where"},
                    new String[]{"string", "string"},
                    new String[]{"要找什么（中英文都行）", "local / web / all，默认 all"}),
                    new String[]{"query"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String q = a.optString("query", "").trim();
            String where = a.optString("where", "all").trim().toLowerCase();
            String ql = q.toLowerCase();
            StringBuilder sb = new StringBuilder();

            if (!"web".equals(where)) {
                for (Plugin pl : Plugin.installed(ctx.app())) {
                    String hay = (pl.id + " " + pl.name).toLowerCase();
                    if (!ql.isEmpty() && !hay.contains(ql)) continue;
                    sb.append("- 已装").append("lab".equals(pl.scope()) ? "（实验室）" : "（标准）")
                            .append(" ").append(pl.id).append(" — ").append(pl.name)
                            .append("（").append(pl.tools.length()).append(" 个工具）\n");
                }
                try {
                    for (JSONObject o : Market.plugins(ctx.app())) {
                        String id = o.optString("id", "");
                        String name = o.optString("name", id);
                        String hay = (id + " " + name).toLowerCase();
                        if (!ql.isEmpty() && !hay.contains(ql)) continue;
                        sb.append("- 市场 ").append(id).append(" — ").append(name)
                                .append("（用 plugin_install 装它）\n");
                    }
                } catch (Throwable ignored) {}
            }

            if (!"local".equals(where) && !q.isEmpty()) {
                sb.append(webSearch(q));
            }

            if (sb.length() == 0) {
                return "没有找到现成实现（本机、市场、GitHub/npm 都没有）。"
                        + "下一步：先确认内置工具里有没有能用的，确实没有才自己写插件。";
            }
            sb.append("\n怎么用：\n")
              .append("- 有线上 API 的 → 用 http 实现包一层（最安全，不跑别人的代码）\n")
              .append("- Python 库 → py_install 装上，再用 python 实现调它\n")
              .append("- 只有源码/JS 包 → 读它的核心逻辑，移植成一个 python 实现（别直接跑陌生代码）\n")
              .append("- 装好的先落实验室（scope=lab），验收通过再由人提升到标准\n")
              .append("\n什么时候放弃复用、自己写（命中任一条就走这条路）：\n")
              .append("- 评估写着「别用」：归档 / 两年没提交 / 两年没发版\n")
              .append("- 接入成本超过自己写：要移植一大段代码，或依赖跑不起来（要编译、要原生库、语言不通）\n")
              .append("- 它只做对了其中一半，剩下的要改的比写的还多\n")
              .append("- 已经为它花了 6 次工具调用还没跑通 —— 停手，自己写\n")
              .append("放弃时用一句话说明理由（例：pypdf 早归档了，自己写），然后直接写插件，别反复试。\n");
            return sb.toString();
        }

        /** 全网搜：GitHub 仓库 + npm 包。都是公开只读接口，不安装任何东西。 */
        private String webSearch(String q) {
            StringBuilder sb = new StringBuilder("\n【全网】\n");
            boolean any = false;
            try {
                String body = http("https://api.github.com/search/repositories?sort=stars&per_page=5&q="
                        + java.net.URLEncoder.encode(q, "UTF-8"));
                JSONObject o = new JSONObject(body);
                org.json.JSONArray items = o.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject r = items.optJSONObject(i);
                        if (r == null) continue;
                        any = true;
                        boolean archived = r.optBoolean("archived", false);
                        int stars = r.optInt("stargazers_count");
                        long days = daysSince(r.optString("pushed_at"));
                        sb.append("- GitHub ").append(r.optString("full_name"))
                                .append(" ★").append(stars)
                                .append(" · ").append(r.optString("language"))
                                .append(" · ").append(days < 0 ? "提交时间未知" : ("最近提交 " + days + " 天前"))
                                .append(archived ? " · 已归档" : "")
                                .append(" — ").append(cut(r.optString("description"), 80))
                                .append("\n    评估：").append(verdictGitHub(archived, stars, days)).append("\n");
                    }
                }
            } catch (Throwable t) {
                sb.append("- GitHub 搜不了：").append(cut(String.valueOf(t), 60)).append("\n");
            }
            try {
                String body = http("https://registry.npmjs.org/-/v1/search?size=5&text="
                        + java.net.URLEncoder.encode(q, "UTF-8"));
                JSONObject o = new JSONObject(body);
                org.json.JSONArray objs = o.optJSONArray("objects");
                if (objs != null) {
                    for (int i = 0; i < objs.length(); i++) {
                        JSONObject it = objs.optJSONObject(i);
                        JSONObject pkg = it == null ? null : it.optJSONObject("package");
                        if (pkg == null) continue;
                        any = true;
                        long days = daysSince(pkg.optString("date"));
                        double pop = -1;
                        JSONObject sc = it.optJSONObject("score");
                        JSONObject det = sc == null ? null : sc.optJSONObject("detail");
                        if (det != null) pop = det.optDouble("popularity", -1);
                        sb.append("- npm ").append(pkg.optString("name")).append("@").append(pkg.optString("version"))
                                .append(" · ").append(days < 0 ? "发布时间未知" : ("发布 " + days + " 天前"))
                                .append(pop >= 0 ? (" · 热度 " + Math.round(pop * 10) + "/10") : "")
                                .append(" — ").append(cut(pkg.optString("description"), 80))
                                .append("\n    评估：").append(verdictNpm(days, pop)).append("\n");
                    }
                }
            } catch (Throwable t) {
                sb.append("- npm 搜不了：").append(cut(String.valueOf(t), 60)).append("\n");
            }
            return any ? sb.toString() : "";
        }

        /** 一个仓库值不值得动手——先看这三条，再谈移植。 */
        private static String verdictGitHub(boolean archived, int stars, long days) {
            if (archived) return "别用，仓库已归档（没人维护，问题也没人修）";
            if (days < 0) return "谨慎，看不到提交时间";
            if (days > 730) return "别用，" + (days / 365) + " 年没提交了";
            if (stars < 30) return "谨慎，冷门仓库（星数 " + stars + "），当参考可以，当依赖不行";
            if (days > 365) return "谨慎，一年多没提交";
            return "可以考虑（星 " + stars + "，近期有提交）";
        }

        private static String verdictNpm(long days, double pop) {
            if (days < 0) return "谨慎，看不到发布时间";
            if (days > 730) return "别用，两年多没发版";
            if (pop >= 0 && pop < 0.05) return "谨慎，几乎没人用";
            return "可以考虑";
        }

        /** 距今多少天（ISO 时间串）；解析不了返回 -1。 */
        private static long daysSince(String iso) {
            if (iso == null || iso.length() < 10) return -1;
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
                f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                java.util.Date d = f.parse(iso.substring(0, 10));
                if (d == null) return -1;
                long diff = System.currentTimeMillis() - d.getTime();
                return diff / (24L * 3600L * 1000L);
            } catch (Throwable t) {
                return -1;
            }
        }

        private static String cut(String s, int n) {
            if (s == null) return "";
            String t = s.replace('\n', ' ').trim();
            return t.length() > n ? t.substring(0, n) + "…" : t;
        }

        private static String http(String url) throws Exception {
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("Accept", "application/json");
                c.setRequestProperty("User-Agent", "ArsNova-Agens");
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                in.close();
                return bo.toString("UTF-8");
            } finally {
                try { if (c != null) c.disconnect(); } catch (Throwable ignored) {}
            }
        }

    }

    /** 从市场目录装一个（只认目录里已有的 id，不接受模型现编的地址）。 */
    static final class InstallTool extends Kernel.PkgTool {
        public String name() { return "plugin_install"; }
        public String capability() { return "code.install"; }
        public String description() { return "从市场目录安装插件（id 必须来自 plugin_find 的结果）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"市场条目 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            if (id.isEmpty()) return "错误：需要 id";
            try {
                for (JSONObject o : Market.plugins(ctx.app())) {
                    if (!id.equals(o.optString("id", ""))) continue;
                    if (Market.installed(ctx.app(), id)) return "已经装过了：" + id;
                    Market.install(ctx.app(), o);
                    return "已从市场装好：" + o.optString("name", id)
                            + "。它出现在「插件」列表里，开关默认打开。";
                }
            } catch (Throwable t) {
                return "错误：安装失败 " + t;
            }
            return "错误：市场目录里没有 " + id + "（先用 plugin_find 搜一遍，别自己编 id）。";
        }
    }

    static final class LabSection implements Kernel.SettingsSection {
        public String id() { return "lab"; }
        public String title() { return "实验性插件"; }
        public int order() { return 25; }

        public void fill(final Context c, LinearLayout card, final Kernel.Rows r) {
            java.util.List<Plugin> labs = new java.util.ArrayList<>();
            for (Plugin p : Plugin.installed(c)) {
                if ("lab".equals(p.scope())) labs.add(p);
            }
            if (labs.isEmpty()) {
                r.row("实验室是空的", "切到「ArsNova Mode」做完一件事，让它把流程写成插件", null);
                return;
            }
            r.row("共 " + labs.size() + " 个实验室插件",
                    "只在「ArsNova Mode」里可见；提上来才会进 Agens Mode", null);
            for (final Plugin p : labs) {
                final String pkgId = "anp:" + p.id;
                final boolean on = Plugin.isOn(c, pkgId);
                String sub = p.tools.length() + " 个工具";
                if (p.skills.length() > 0) sub += " · " + p.skills.length() + " 个技能";
                if (!p.source().isEmpty()) sub += " · 来源 " + p.source();
                sub += " · 长按：提升到 Agens Mode / 删除";

                // 和别的插件一样：一行开关，管它在 ArsNova Mode 里跑不跑
                android.view.View row = r.toggle(p.name, sub, on,
                        new android.widget.CompoundButton.OnCheckedChangeListener() {
                            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                                Plugin.setOn(c, pkgId, checked);
                                Agent.rebuildActiveTools();
                                refresh(c);
                            }
                        });
                // 长按：提升到 Agens Mode（提上来）或删除
                if (row != null) {
                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(android.view.View v) {
                            SettingsActivity sa = (SettingsActivity) c;
                            DossierDialog d = DossierDialog.build(sa, p.name, "LAB PLUGIN",
                                    sa.msgBodyPub("提升到 Agens Mode = 把作用域从实验室改成通用，"
                                            + "Agens Mode 里也能用；\n"
                                            + "删除 = 整个目录移除，其他工具不受影响。"),
                                    "删除", "提升到 Agens Mode");
                            d.onNegative(new Runnable() {
                                @Override public void run() {
                                    Plugin.remove(c, p.id);
                                    refresh(c);
                                }
                            });
                            d.onPositive(new Runnable() {
                                @Override public void run() {
                                    Plugin.setScope(c, p.id, "user");
                                    refresh(c);
                                }
                            });
                            d.show();
                            return true;
                        }
                    });
                }
                r.divider();
            }
        }

        private void refresh(Context c) {
            try { ((SettingsActivity) c).recreate(); } catch (Throwable ignored) {}
        }
    }
}

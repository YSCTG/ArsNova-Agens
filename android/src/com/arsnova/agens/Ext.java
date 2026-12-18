package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 真正的插件化骨架：**扩展点 + 贡献注册 + 宿主消费**。
 *
 * 以前的"插件"只是往工具表里塞几条命令；界面还是写死的 Java。
 * 这里把界面也抽象成扩展点，宿主（MainActivity / SettingsActivity）不再
 * 直接 new 行，而是问注册表"这个扩展点有哪些贡献"，然后统一渲染。
 *
 * 扩展点（浏览器/桌面版类比 Electron 的 contribution points）：
 *   sidebar      侧栏条目
 *   settings     设置页行
 *   panel        独立页面（WebView 宿主，见 PanelActivity）
 *   tool         模型可调用的工具
 *   prompt       系统提示的附加段
 *
 * 贡献有两种来源，走同一条注册表：
 *   1. 内置（Builtins.java）：App 自己的功能也用贡献实现，证明机制不是花架子
 *   2. 插件（manifest 的 contributes 字段）：声明式，靠 action 触发
 *
 * 热插拔：注册/注销都通知监听者，界面按需重建；插件启用/停用/卸载即时生效。
 */
public final class Ext {

    private Ext() {}

    // ---------------- 扩展点 ----------------

    public static final String SIDEBAR = "sidebar";
    public static final String SETTINGS = "settings";
    public static final String PANEL = "panel";
    public static final String TOOL = "tool";
    public static final String PROMPT = "prompt";
    /**
     * 消息装饰：在聊天消息上方加一枚小标签。
     * 不做"替换整个气泡"——那等于把聊天界面重写一遍，风险远大于收益；
     * 但"按角色/内容给消息加注记"是插件真正想要的，也足够安全。
     */
    public static final String MESSAGE = "message";
    /**
     * 工具卡片样式：插件可以改某个工具卡的文案/图标/颜色。
     * 只覆盖样式，不替换布局——布局仍然由 {@link ToolCard} 掌握。
     */
    public static final String TOOLSTYLE = "toolstyle";
    /** 顶栏状态位：包可以往这里塞"电脑在线 / 索引中 / 正在同步"这类小字。 */
    public static final String STATUS = "status";

    /** 宿主需要为一个贡献渲染什么。 */
    public static final class Contribution {
        public final String id;            // 全局唯一（pluginId + ":" + localId）
        public final String pluginId;      // 来源插件；内置为 "builtin"
        public final String point;         // 扩展点
        public final String label;         // 显示文字
        public final String subtitle;      // 次要说明
        public final JSONObject data;      // 原始声明（action 等）
        public final Action action;        // 代码来源的动作（声明式来源为 null）

        // public：dev.dex 里的 Tests 会 new Ext.Contribution(...)
        public Contribution(String id, String pluginId, String point,
                     String label, String subtitle, JSONObject data, Action action) {
            this.id = id;
            this.pluginId = pluginId;
            this.point = point;
            this.label = label;
            this.subtitle = subtitle;
            this.data = data == null ? new JSONObject() : data;
            this.action = action;
        }
    }

    /** 贡献被点/被用时的动作。 */
    public interface Action {
        void run(Context c, JSONObject data);
    }

    // ---------------- 注册表 ----------------

    private static final Map<String, Contribution> items = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    public static void addListener(Runnable r) {
        if (r != null && !listeners.contains(r)) listeners.add(r);
    }

    public static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private static void notifyChanged() {
        for (Runnable r : listeners) {
            try { r.run(); } catch (Throwable ignored) {}
        }
    }

    /** 包往顶栏塞一条状态小字（Contribution 的构造器是包私有，跨加载器调不到）。 */
    public static void status(String id, String pluginId, String label, String subtitle) {
        try {
            JSONObject d = new JSONObject();
            d.put("label", label);
            register(new Contribution(id, pluginId, STATUS, label, subtitle, d, null));
        } catch (Throwable ignored) {}
    }

    public static void register(Contribution c) {
        if (c == null || c.id == null || c.id.isEmpty()) return;
        items.put(c.id, c);
        notifyChanged();
    }

    /**
     * 包贡献一段系统提示。**必须是 public 的入口**：独立 dex 里的包
     * （PkgAgent 等）跑在另一个 ClassLoader 上，直接 new Contribution 会因为
     * 构造器是包私有而抛 IllegalAccessError —— 被 catch 吞掉后表现就是
     * "代码写了、提示里没有"。贡献一律走这里。
     */
    public static void contributePrompt(String id, String text) {
        if (id == null || id.isEmpty() || text == null || text.trim().isEmpty()) return;
        try {
            JSONObject d = new JSONObject();
            d.put("text", text.trim());
            register(new Contribution(id, "builtin", PROMPT, "系统提示", "", d, null));
        } catch (Throwable ignored) {}
    }

    public static void unregister(String id) {
        if (items.remove(id) != null) notifyChanged();
    }

    /** 注销某个插件的全部贡献（停用/卸载时用）。 */
    public static void unregisterPlugin(String pluginId) {
        boolean changed = false;
        List<String> drop = new ArrayList<>();
        for (Contribution c : items.values()) {
            if (pluginId.equals(c.pluginId)) drop.add(c.id);
        }
        for (String id : drop) changed |= items.remove(id) != null;
        if (changed) notifyChanged();
    }

    public static List<Contribution> list(String point) {
        List<Contribution> out = new ArrayList<>();
        for (Contribution c : items.values()) {
            if (point == null || point.equals(c.point)) out.add(c);
        }
        // 内置在前，插件在后；同组按 label 排
        Collections.sort(out, new java.util.Comparator<Contribution>() {
            @Override public int compare(Contribution a, Contribution b) {
                boolean ba = "builtin".equals(a.pluginId), bb = "builtin".equals(b.pluginId);
                if (ba != bb) return ba ? -1 : 1;
                return a.label.compareTo(b.label);
            }
        });
        return out;
    }

    public static Contribution get(String id) {
        return items.get(id);
    }

    public static int count() {
        return items.size();
    }

    public static void clearAll() {
        items.clear();
        notifyChanged();
    }

    // ---------------- 声明式贡献（来自插件 manifest） ----------------

    /**
     * 从插件 manifest 的 contributes 注册。返回注册了几个。
     *
     * 声明格式：
     * ```json
     * "contributes": {
     *   "sidebar":  [ { "id":"x", "label":"标题", "subtitle":"副标题",
     *                   "action": { "type":"panel", "panel":"panelId" } } ],
     *   "settings": [ ... 同上 ... ],
     *   "panel":    [ { "id":"p1", "title":"面板标题", "html":"... " } ],
     *   "prompt":   [ { "id":"sec", "text":"给模型的附加说明" } ]
     * }
     * ```
     */
    public static int registerFromManifest(Context c, String pluginId, JSONObject manifest) {
        JSONObject con = manifest == null ? null : manifest.optJSONObject("contributes");
        if (con == null) return 0;
        int n = 0;
        for (String point : new String[]{SIDEBAR, SETTINGS, PANEL, TOOL, PROMPT, MESSAGE, TOOLSTYLE}) {
            JSONArray arr = con.optJSONArray(point);
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String local = o.optString("id", point + i);
                String id = pluginId + ":" + local;
                String label = o.optString("label", o.optString("title", local));
                Contribution c2 = new Contribution(id, pluginId, point, label,
                        o.optString("subtitle", ""), o, declarativeAction(pluginId, point, o));
                register(c2);
                n++;
            }
        }
        return n;
    }

    /** 声明式动作：目前支持打开面板、提示、跑插件工具三类。 */
    private static Action declarativeAction(final String pluginId, final String point,
                                            final JSONObject o) {
        final JSONObject action = o.optJSONObject("action");
        if (PANEL.equals(point)) {
            // panel 本身就是页面：点侧栏条目时通过 action 打开；没写 action 就默认打开自己
            return new Action() {
                @Override public void run(Context c, JSONObject ignored) {
                    String html = o.optString("html", "");
                    if (html.isEmpty()) {
                        android.widget.Toast.makeText(c, "这个面板没有内容",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    android.content.Intent i = new android.content.Intent(c, PanelActivity.class);
                    i.putExtra(PanelActivity.EXTRA_TITLE, o.optString("title", o.optString("label", "")));
                    i.putExtra(PanelActivity.EXTRA_HTML, html);
                    // 权限随面板一起带过去：只放行插件声明过的只读工具
                    org.json.JSONArray allow = o.optJSONObject("bridge") == null
                            ? null : o.optJSONObject("bridge").optJSONArray("tools");
                    if (allow != null) i.putExtra(PanelActivity.EXTRA_ALLOWED, allow.toString());
                    // 插件声明的能力一并带过去：面板桥按它决定能不能读写工作区。
                    // 没声明就不传，面板按默认（允许工作区内读写）。
                    org.json.JSONArray caps = o.optJSONArray("capabilities");
                    if (caps != null && caps.length() > 0) {
                        String[] arr = new String[caps.length()];
                        for (int ci = 0; ci < caps.length(); ci++) arr[ci] = caps.optString(ci, "");
                        i.putExtra(PanelActivity.EXTRA_CAPS, arr);
                    }
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                }
            };
        }
        if (action == null) return null;
        final String type = action.optString("type", "");
        return new Action() {
            @Override public void run(Context c, JSONObject data) {
                try {
                    if ("panel".equals(type)) {
                        String panelId = action.optString("panel", "");
                        Contribution target = Ext.get(pluginId + ":" + panelId);
                        if (target != null && target.action != null) {
                            target.action.run(c, target.data);
                        }
                    } else if ("toast".equals(type)) {
                        android.widget.Toast.makeText(c, action.optString("text", "来自插件"),
                                android.widget.Toast.LENGTH_SHORT).show();
                    } else if ("tool".equals(type)) {
                        android.widget.Toast.makeText(c,
                                "调用插件工具：" + action.optString("name", ""),
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                } catch (Throwable t) {
                    android.util.Log.w("Ext", "贡献执行失败: " + t);
                }
            }
        };
    }

    // ---------------- 两个"数据型"扩展点的读取助手 ----------------

    /**
     * 汇总所有 prompt 贡献，拼成系统提示里的一段。
     * 返回空串表示没有任何贡献（调用方就不用改提示）。
     */
    public static String promptText() {
        StringBuilder sb = new StringBuilder();
        for (Contribution c : list(PROMPT)) {
            String text = c.data.optString("text", "");
            if (text.isEmpty()) continue;
            sb.append("\n- ");
            if (!"builtin".equals(c.pluginId)) {
                sb.append(c.pluginId).append("：");
            }
            sb.append(text.trim());
        }
        return sb.toString();
    }

    /** 所有 tool 贡献的名字（给 dev_info / 设置页做清单用）。 */
    public static List<String> toolNames() {
        List<String> out = new ArrayList<>();
        for (Contribution c : list(TOOL)) out.add(c.label);
        return out;
    }


    // ---------------- 作用域注册（解决"贡献持有 Activity"的泄漏） ----------------

    private static final Map<String, List<String>> scopes = new ConcurrentHashMap<>();

    /**
     * 注册一个"跟着某个所有者走"的贡献。
     * 页面销毁时调 {@link #releaseScope} 一次性清掉，避免 Activity 被贡献持有而泄漏。
     */
    public static void registerScoped(String owner, Contribution c) {
        if (owner == null || c == null) return;
        register(c);
        List<String> ids = scopes.get(owner);
        if (ids == null) {
            ids = new CopyOnWriteArrayList<>();
            scopes.put(owner, ids);
        }
        if (!ids.contains(c.id)) ids.add(c.id);
    }

    /** 清掉某个所有者的全部贡献。 */
    public static void releaseScope(String owner) {
        List<String> ids = scopes.remove(owner);
        if (ids == null) return;
        boolean changed = false;
        for (String id : ids) changed |= items.remove(id) != null;
        if (changed) notifyChanged();
    }

    // ---------------- 消息装饰 ----------------

    /**
     * 找出匹配某条消息的装饰标签。
     * 声明格式：`{ "id":"x", "label":"插件标记",
     *              "match": { "role":"assistant", "contains":"插件" } }`
     * 不写 match 就等于匹配任何消息（插件自己负责别太吵）。
     */
    public static List<String> decoratorsFor(String role, String text) {
        List<String> out = new ArrayList<>();
        if (role == null) role = "";
        String body = text == null ? "" : text;
        for (Contribution c : list(MESSAGE)) {
            JSONObject m = c.data.optJSONObject("match");
            String wantRole = m == null ? "" : m.optString("role", "");
            String wantText = m == null ? "" : m.optString("contains", "");
            if (!wantRole.isEmpty() && !wantRole.equals(role)) continue;
            if (!wantText.isEmpty() && !body.contains(wantText)) continue;
            String label = c.data.optString("label", c.label);
            if (!label.isEmpty()) out.add(label);
        }
        return out;
    }


    /** 查某个工具的卡片样式；没有就返回 null（宿主用内置动词表）。 */
    public static JSONObject toolStyle(String tool) {
        if (tool == null) return null;
        for (Contribution c : list(TOOLSTYLE)) {
            if (tool.equals(c.data.optString("tool", ""))) return c.data;
        }
        return null;
    }

}

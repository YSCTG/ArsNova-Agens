package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

/**
 * 内置贡献的唯一注册处。
 *
 * 之前每个 Activity 各自 new 一批贡献注册进去，同一件事散在两个文件里，
 * 加一个内置入口要想"该注册在哪个页面"。现在集中在这里，App 启动时注册一次。
 *
 * 内置贡献用**宿主动作**（{@link ExtRenderer#dispatch}）回到页面功能，
 * 所以这里不需要持有任何 Activity 引用，也就不会泄漏、不会重复注册出多份。
 */
public final class Builtins {

    private Builtins() {}

    public static final String ACTION_SEARCH = "search_sessions";
    public static final String ACTION_WORKSPACE = "switch_workspace";
    public static final String ACTION_FILES = "open_files";

    /**
     * 幂等：真正的"已经注册过就不重复"。
     *
     * 以前用一个静态 boolean 记住，但页面销毁时 Ext.releaseScope("main") 会把贡献清掉，
     * 标记却还是 true —— 于是重建之后抽屉里那几行再也不会回来（或者点了没反应）。
     * 现在问 Ext 自己：查得到就说明还在。
     */
    public static synchronized void registerOnce() {
        if (Ext.get("builtin:main:search") != null) return;

        Ext.register(hostAction("builtin:main:search", Ext.SIDEBAR,
                "搜索会话", "在标题和正文里找", ACTION_SEARCH));

        Ext.register(hostAction("builtin:main:workspace", Ext.SIDEBAR,
                "⇄  切换 / 新建工作区", "", ACTION_WORKSPACE));

        Ext.register(hostAction("builtin:settings:files", Ext.SETTINGS,
                "文件浏览", "看工作区和下载里的文件", ACTION_FILES));
    }

    /** 造一个"点击后回到宿主动作"的贡献。 */
    private static Ext.Contribution hostAction(String id, String point,
                                               String label, String subtitle,
                                               final String actionName) {
        JSONObject data = new JSONObject();
        try {
            data.put("action", new JSONObject().put("type", "host").put("name", actionName));
        } catch (Exception ignored) {}
        return new Ext.Contribution(id, "builtin", point, label, subtitle, data,
                new Ext.Action() {
                    @Override public void run(Context c, JSONObject d) {
                        ExtRenderer.dispatch(c, actionName, d);
                    }
                });
    }
}

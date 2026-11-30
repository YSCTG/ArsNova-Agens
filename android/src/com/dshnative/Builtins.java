package com.dshnative;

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
    public static final String ACTION_ARTIFACTS = "open_artifacts";

    private static boolean registered = false;

    /** 幂等：重复调用只注册一次。 */
    public static synchronized void registerOnce() {
        if (registered) return;
        registered = true;

        Ext.register(hostAction("builtin:main:search", Ext.SIDEBAR,
                "搜索会话", "在标题和正文里找", ACTION_SEARCH));

        Ext.register(hostAction("builtin:main:workspace", Ext.SIDEBAR,
                "⇄  切换 / 新建工作区", "", ACTION_WORKSPACE));

        Ext.register(hostAction("builtin:main:artifacts", Ext.SIDEBAR,
                "成果物", "做出来的文档 / 网页 / APK", ACTION_ARTIFACTS));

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

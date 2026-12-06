package com.arsnova.agens;

import android.content.Context;
import android.view.View;

import org.json.JSONObject;

/**
 * 原生 UI 插件契约。
 *
 * 插件是一个 `.dex` + 一份 `plugin.json`，放在应用私有目录的 `uiplugins/<id>/` 下。
 * 宿主用 DexClassLoader 加载它，调用 {@link #build} 拿到一个真正的 Android View，
 * 塞进侧栏或整页显示——**完全是原生控件，不是网页**。
 *
 * 版本约定：宿主只加载 `api()` 认识的版本（当前 1）。不认识的插件会被拒绝，
 * 并在日志里说清楚原因，而不是崩溃。
 *
 * 提醒：插件代码和主程序同进程、同权限。装插件等于信任作者。
 * 想让插件跑在隔离的进程里，见 UI-PLUGINS.md 的"独立进程"一节。
 */
public interface UiPlugin {

    /** 契约版本。目前只有 1。 */
    int api();

    /** 唯一 id（小写、数字、点、横线）。 */
    String id();

    /** 侧栏里显示的标题。 */
    String title();

    /** 副标题（可以返回空串）。 */
    String subtitle();

    /**
     * 构建界面。
     *
     * @param props 宿主传进去的数据（当前是 {"workspace": 工作区绝对路径}）
     * @return 要显示的 View；返回 null 表示插件这次不想显示
     */
    View build(Context context, JSONObject props);
}

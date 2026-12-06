package com.example.rplug;

import com.arsnova.agens.RemotePlugin;

/**
 * 隔离进程示例插件：只返回页面描述，不碰 View。
 * 源码在这里，classes.dex 由它编译产出（见 android/rplug-sample-src/README.md）。
 */
public class SampleRemotePlugin implements RemotePlugin {

    public int api() { return 1; }

    public String id() { return "com.example.rplug"; }

    public String title() { return "隔离示例"; }

    public String page(String workspace) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            arr.put(new org.json.JSONObject().put("type", "heading").put("text", "隔离进程里的插件"));
            arr.put(new org.json.JSONObject().put("type", "text")
                    .put("text", "这个页面由 :plugin 进程返回，主进程只负责渲染。"));
            arr.put(new org.json.JSONObject().put("type", "text")
                    .put("text", "工作区：" + (workspace == null ? "" : workspace)));
            return new org.json.JSONObject().put("components", arr).toString();
        } catch (Throwable e) {
            return "{\"components\":[]}";
        }
    }
}

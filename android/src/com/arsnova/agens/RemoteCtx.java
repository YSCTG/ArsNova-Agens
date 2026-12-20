package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;

/**
 * 插件进程里的最小 Ctx。
 *
 * 托管的能力包跑在独立进程，没有界面、没有策略弹窗，所以这里：
 *   app / workspace 是真的（路径由主进程传进来前先落盘约定），
 *   其余全是安全空动作——gate 一律放行（主进程那侧已经过过闸门）。
 */
public final class RemoteCtx implements Kernel.Ctx {

    private final Context c;
    private final String sid;

    RemoteCtx(Context c) { this(c, ""); }

    RemoteCtx(Context c, String sid) {
        this.c = c;
        this.sid = sid == null ? "" : sid;
    }

    public Context app() { return c; }

    public File workspace() {
        try { return Ws.active(c); } catch (Throwable e) { return c.getFilesDir(); }
    }

    public void onTool(String name, String detail) {}
    public boolean gate(String cap, String target) { return true; }
    public String denied(String cap) { return "被拒绝：" + cap; }
    public void onMessage(String text) {}
    public String sessionId() { return sid.isEmpty() ? "hosted" : sid; }
    public void onRender(String html, String url) {}
    public void noteImageLabel(String label) {}
    public void onTodo(String summary) {}
    public String askChoice(String title, String[] options, boolean multi) { return null; }
    public boolean root() { return false; }
    public boolean confirm(String title, String text) { return false; }
    public String modelName() { return ""; }
    public void attachImage(File f) {}
    public Kernel.HostService host() { return null; }
    public Kernel.AgentService agent() { return null; }
}

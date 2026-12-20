package com.arsnova.agens;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

import dalvik.system.DexClassLoader;

/**
 * 插件宿主：跑在 `:plugin` 独立进程里。
 *
 * 主进程发一条 MSG_PAGE（带插件 id 与工作区），这里加载 .dex、调用插件、
 * 把页面描述（JSON 字符串）回传。插件崩了只死这个进程，主进程照常。
 */
public class PluginHostService extends Service {

    public static final int MSG_PAGE = 1;
    /** 托管能力包：取工具清单 / 调一个工具。 */
    public static final int MSG_PKG_LIST = 10;
    public static final int MSG_PKG_CALL = 11;
    public static final String K_DEX = "dex";
    public static final String K_CLASS = "cls";
    public static final String K_TOOL = "tool";
    public static final String K_ARGS = "args";
    /** 发起这次调用的会话 id（宿主透传；插件包里的 ctx.sessionId() 用它，不再是写死的 "hosted"）。 */
    public static final String K_SID = "sid";
    public static final String K_LIST = "list";
    public static final String K_RESULT = "result";
    public static final String K_ID = "id";
    public static final String K_WS = "ws";
    public static final String K_PAGE = "page";
    public static final String K_ERR = "err";

    private final Messenger messenger = new Messenger(new Handler(new Handler.Callback() {
        @Override public boolean handleMessage(Message msg) {
            if (msg.what == MSG_PKG_LIST || msg.what == MSG_PKG_CALL) {
                Bundle in = msg.getData();
                Bundle out = new Bundle();
                try {
                    String dex = in == null ? "" : in.getString(K_DEX, "");
                    String cls = in == null ? "" : in.getString(K_CLASS, "");
                    trace("取请求 dex=" + dex + " cls=" + cls + " what=" + msg.what);
                    ensurePkg(dex, cls);
                    trace("ensurePkg ok");
                    if (msg.what == MSG_PKG_LIST) {
                        String list = listTools();
                        trace("工具清单 " + list.length() + " 字节");
                        out.putString(K_LIST, list);
                    } else {
                        String tool = in.getString(K_TOOL, "");
                        String args = in.getString(K_ARGS, "{}");
                        String sid = in.getString(K_SID, "");
                        out.putString(K_RESULT, Kernel.call(tool, new org.json.JSONObject(args),
                                new RemoteCtx(PluginHostService.this, sid)));
                    }
                } catch (Throwable e) {
                    trace("异常 " + e);
                    out.putString(K_ERR, String.valueOf(e));
                }
                if (msg.replyTo != null) {
                    try {
                        Message reply = Message.obtain(null, msg.what);
                        reply.setData(out);
                        msg.replyTo.send(reply);
                    } catch (RemoteException ignored) {}
                }
                return true;
            }
            if (msg.what != MSG_PAGE) return false;
            Bundle in = msg.getData();
            String id = in == null ? "" : in.getString(K_ID, "");
            String ws = in == null ? "" : in.getString(K_WS, "");
            Bundle out = new Bundle();
            try {
                out.putString(K_PAGE, renderPage(id, ws));
            } catch (Throwable e) {
                out.putString(K_ERR, String.valueOf(e));
            }
            if (msg.replyTo != null) {
                try {
                    Message reply = Message.obtain(null, MSG_PAGE);
                    reply.setData(out);
                    msg.replyTo.send(reply);
                } catch (RemoteException ignored) {}
            }
            return true;
        }
    }));

    @Override public IBinder onBind(Intent intent) { return messenger.getBinder(); }

    /** 落盘打点（和主进程同一个文件，方便对照）。 */
    private static void trace(String line) {
        try (java.io.FileOutputStream fo =
                     new java.io.FileOutputStream("/sdcard/Download/pdftest.log", true)) {
            fo.write(("hsvc: " + line + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    /** 加载并调用插件；失败返回一段错误页描述，而不是抛出去。 */
    private String renderPage(String id, String ws) throws Exception {
        File dir = new File(getFilesDir(), "rplugins/" + id);
        File mf = new File(dir, "plugin.json");
        File dex = new File(dir, "classes.dex");
        if (!mf.isFile() || !dex.isFile()) return err("插件不存在：" + id);

        org.json.JSONObject m = new org.json.JSONObject(Plugin.readText(mf));
        String cls = m.optString("class", "");
        if (cls.isEmpty()) return err("plugin.json 缺 class");

        File opt = new File(getCodeCacheDir(), "rplug");
        //noinspection ResultOfMethodCallIgnored
        opt.mkdirs();
        DexClassLoader cl = new DexClassLoader(dex.getAbsolutePath(), opt.getAbsolutePath(),
                null, PluginHostService.class.getClassLoader());
        Object inst = cl.loadClass(cls).newInstance();
        if (!(inst instanceof RemotePlugin)) return err("类没实现 RemotePlugin");
        RemotePlugin p = (RemotePlugin) inst;
        if (p.api() != 1) return err("api 版本不匹配：" + p.api());
        String page = p.page(ws);
        return page == null ? err("插件返回空") : page;
    }

    /** 这个进程里已经装过哪些包（按 类名 → 是否安装）。 */
    private final java.util.Set<String> installed = new java.util.HashSet<>();

    /** 把可选能力包装进本进程（同一进程只装一次）。 */
    /** 本次装载新注册的包（插件进程里可能装了好几个，清单必须按包过滤）。 */
    private final java.util.List<Kernel.Pkg> justAdded = new java.util.ArrayList<>();

    private void ensurePkg(String assetDex, String cls) throws Exception {
        justAdded.clear();
        if (installed.contains(cls)) {
            // 已装过：同样要能列出这个包的工具，按类名反查
            for (Kernel.Pkg p : Kernel.packages()) {
                if (cls.endsWith(p.id) || cls.toLowerCase().contains(p.id)) justAdded.add(p);
            }
            return;
        }
        int before = Kernel.packages().size();
        File dir = new File(getFilesDir(), "pkgdex");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dex = new File(dir, new File(assetDex).getName());
        if (!dex.isFile() || dex.length() == 0) {
            InputStream in = getAssets().open(assetDex);
            FileOutputStream fo = new FileOutputStream(dex);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            fo.close();
            in.close();
        }
        File opt = new File(getCodeCacheDir(), "hostedpkg");
        //noinspection ResultOfMethodCallIgnored
        opt.mkdirs();
        DexClassLoader cl = new DexClassLoader(dex.getAbsolutePath(), opt.getAbsolutePath(),
                null, PluginHostService.class.getClassLoader());
        cl.loadClass(cls).getMethod("install").invoke(null);
        installed.add(cls);
        java.util.List<Kernel.Pkg> all = Kernel.packages();
        for (int i = before; i < all.size(); i++) justAdded.add(all.get(i));
    }

    /** 本进程内核里的全部工具（只有被托管的那几个）。 */
    private String listTools() throws Exception {
        org.json.JSONArray arr = new org.json.JSONArray();
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (Kernel.Pkg p : justAdded) for (Kernel.PkgTool t : p.tools) mine.add(t.name());
        for (Kernel.PkgTool t : Kernel.tools(this)) {
            if (!mine.isEmpty() && !mine.contains(t.name())) continue;
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("name", t.name());
            o.put("capability", t.capability());
            o.put("description", t.description());
            o.put("schema", t.schema());
            arr.put(o);
        }
        return arr.toString();
    }

    private static String err(String why) {
        return "{\"components\":[{\"type\":\"text\",\"text\":\"插件出错：" + why.replace("\"", "'")
                + "\",\"muted\":true}]}";
    }
}

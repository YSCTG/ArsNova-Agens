package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 能力包托管：把可选能力包跑在 `:plugin` 独立进程里。
 *
 * 为什么值得这么做：
 *   主进程里 DexClassLoader 加载过的类，ART 永远不会卸载——"关掉"只是不注册。
 *   放到独立进程后，关掉时停掉服务、进程退出，内存是真的还回去了。
 *
 * 代价：每次工具调用要走一次 IPC（几毫秒），并且 Ctx 只能是最小实现
 *      （app / workspace 真实，其余是空动作）——需要跟界面交互的包不能托管。
 */
public final class HostedPkg {

    private HostedPkg() {}

    /** 落盘打点：这一轮的教训是"看不见的失败"没法救，所以全程写文件。 */
    public static void trace(String line) {
        try (java.io.FileOutputStream fo =
                     new java.io.FileOutputStream("/sdcard/Download/pdftest.log", true)) {
            fo.write(("hosted: " + line + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    /**
     * 后台装载：启动时不能阻塞主线程去等 IPC（主线程在等 = 回调也进不来 = 死等）。
     * 内核的工具清单是每次对话现取的，所以晚几百毫秒注册没有副作用。
     */
    public static void installAsync(final Context c, final String pkgId, final String label,
                             final String dexName, final String cls) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() { install(c, pkgId, label, dexName, cls); }
        }, "hosted-" + pkgId);
        t.setDaemon(true);
        t.start();
    }

    /**
     * 把一个托管包注册进主进程的内核：工具清单从插件进程取，调用转发过去。
     *
     * @return 注册成功返回包 id；失败返回 null（启动阶段失败就当这个能力不存在）
     */
    public static String install(Context c, String pkgId, String label, String dexName, String cls) {
        trace("install 开始 " + pkgId + " dex=" + dexName);
        String listJson = RemoteCtxBridge.list(c, dexName, cls);
        trace("list 返回 " + (listJson == null ? "null" : listJson.length() + " 字节"));
        if (listJson == null) {
            trace("列表取不到 " + pkgId);
            return null;
        }
        try {
            org.json.JSONArray arr = new org.json.JSONArray(listJson);
            final Kernel.Pkg p = new Kernel.Pkg(pkgId, label);
            p.version = "hosted";
            for (int i = 0; i < arr.length(); i++) {
                final org.json.JSONObject o = arr.getJSONObject(i);
                p.tools.add(new HostedTool(c, dexName, cls, o));
            }
            Kernel.register(p);
            trace("已注册 " + pkgId + " 工具 " + p.tools.size() + " 个");
            return pkgId;
        } catch (Throwable e) {
            trace("注册失败 " + pkgId + "：" + e);
            return null;
        }
    }

    /** 一个跑在插件进程里的工具：主进程只留名字、说明、schema，调用转发。 */
    static final class HostedTool extends Kernel.PkgTool {
        private final Context c;
        private final String dexName;
        private final String cls;
        private final String name;
        private final String cap;
        private final String desc;
        private final org.json.JSONObject schema;

        HostedTool(Context c, String dexName, String cls, org.json.JSONObject o) throws Exception {
            this.c = c;
            this.dexName = dexName;
            this.cls = cls;
            this.name = o.getString("name");
            this.cap = o.optString("capability", "fs.read");
            this.desc = o.optString("description", "");
            this.schema = o.optJSONObject("schema");
        }

        public String name() { return name; }
        public String capability() { return cap; }
        public String description() { return desc; }
        public org.json.JSONObject schema() throws Exception {
            if (schema != null) return schema;
            org.json.JSONObject empty = new org.json.JSONObject();
            empty.put("type", "object");
            empty.put("properties", new org.json.JSONObject());
            return empty;
        }
        public String call(org.json.JSONObject a, Kernel.Ctx ctx) {
            ctx.onTool(name, "（独立进程）");
            String r = RemoteCtxBridge.call(c, dexName, cls, name, a.toString(), ctx.sessionId());
            return r == null ? "错误：独立进程没有响应（包可能被关掉了）" : r;
        }
    }
}

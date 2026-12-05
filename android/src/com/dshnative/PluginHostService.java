package com.dshnative;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.io.File;

import dalvik.system.DexClassLoader;

/**
 * 插件宿主：跑在 `:plugin` 独立进程里。
 *
 * 主进程发一条 MSG_PAGE（带插件 id 与工作区），这里加载 .dex、调用插件、
 * 把页面描述（JSON 字符串）回传。插件崩了只死这个进程，主进程照常。
 */
public class PluginHostService extends Service {

    public static final int MSG_PAGE = 1;
    public static final String K_ID = "id";
    public static final String K_WS = "ws";
    public static final String K_PAGE = "page";
    public static final String K_ERR = "err";

    private final Messenger messenger = new Messenger(new Handler(new Handler.Callback() {
        @Override public boolean handleMessage(Message msg) {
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

    private static String err(String why) {
        return "{\"components\":[{\"type\":\"text\",\"text\":\"插件出错：" + why.replace("\"", "'")
                + "\",\"muted\":true}]}";
    }
}

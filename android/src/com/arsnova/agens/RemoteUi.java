package com.arsnova.agens;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.widget.Toast;

import java.io.File;

/**
 * 主进程这一侧的客户端：连上 `:plugin` 进程的宿主服务，要一页界面描述。
 *
 * 拿回来的是 JSON，用 `PageSpec.render` 画成原生控件——
 * 插件进程只产出数据，碰不到主进程的 View 树。
 */
public final class RemoteUi {

    private RemoteUi() {}

    public static File root(Context c) {
        File d = new File(c.getFilesDir(), "rplugins");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** 列出已安装的隔离插件（读 plugin.json 的标题）。 */
    public static java.util.List<String[]> list(Context c) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            File mf = new File(d, "plugin.json");
            File dex = new File(d, "classes.dex");
            if (!mf.isFile() || !dex.isFile()) continue;
            try {
                org.json.JSONObject m = new org.json.JSONObject(Plugin.readText(mf));
                out.add(new String[]{m.optString("id", d.getName()),
                        m.optString("title", m.optString("id", d.getName()))});
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static final String SAMPLE_ID = "com.example.rplug";
    public static final String GONE_KEY = "rplug_sample_gone";

    /** 卸载：删目录；删的是示例就置标记，之后不再自动安装。 */
    public static void uninstall(Context c, String id) {
        // 2026-12-27（Low）：id 来自磁盘上的插件清单，可能是 "../.." —— 与安装侧同一套校验，越界不删
        if (id == null || !Market.safeName(id)) return;
        File rootDir = root(c);
        File dir = new File(rootDir, id);
        try {
            if (!dir.getCanonicalPath().startsWith(rootDir.getCanonicalPath() + File.separator)) return;
        } catch (Throwable t) { return; }
        wipe(dir);
        if (SAMPLE_ID.equals(id)) {
            Prefs.get(c).edit().putBoolean(GONE_KEY, true).apply();
        }
    }

    public static void wipe(File f) {
        try {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) wipe(k);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
    }

    /** 首启解出隔离示例插件，让"独立进程的界面"也能立刻看到。 */
    public static void installSample(Context c) {
        if (Prefs.get(c).getBoolean(GONE_KEY, false)) return;   // 用户删过，别再装回来
        try {
            File dir = new File(root(c), "com.example.rplug");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            for (String n : new String[]{"plugin.json", "classes.dex"}) {
                File dst = new File(dir, n);
                long want = -1;
                try {
                    android.content.res.AssetFileDescriptor fd = c.getAssets().openFd("rplug-sample/" + n);
                    want = fd.getLength();
                    fd.close();
                } catch (Throwable ignored) {}
                // 只按"文件存在"跳过会让升级后继续用旧样例（改名那次就是这样，
                // 界面上表现为"装好了但类找不到"）。长度一变就重解压。
                if (dst.isFile() && want > 0 && dst.length() == want) continue;
                java.io.InputStream in = c.getAssets().open("rplug-sample/" + n);
                java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
                byte[] buf = new byte[8192];
                int k;
                while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
                out.close();
                in.close();
            }
        } catch (Throwable e) {
            android.util.Log.w("ARNUI", "隔离示例安装失败：" + e);
        }
    }

    /** 请求一页描述；回调里给 JSON 字符串（失败时给 null 和原因）。 */
    public static void page(final Context c, final String id, final Callback cb) {
        final Intent it = new Intent(c, PluginHostService.class);
        final ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                final Messenger svc = new Messenger(binder);
                final Messenger reply = new Messenger(new Handler(new Handler.Callback() {
                    @Override public boolean handleMessage(Message msg) {
                        Bundle b = msg.getData();
                        String page = b == null ? null : b.getString(PluginHostService.K_PAGE);
                        String err = b == null ? null : b.getString(PluginHostService.K_ERR);
                        try { c.unbindService(this_conn); } catch (Throwable ignored) {}
                        if (page != null) cb.ok(page); else cb.fail(err == null ? "空响应" : err);
                        return true;
                    }
                }));
                Bundle data = new Bundle();
                data.putString(PluginHostService.K_ID, id);
                String ws = "";
                try { ws = Ws.active(c).getAbsolutePath(); } catch (Throwable ignored) {}
                data.putString(PluginHostService.K_WS, ws);
                Message m = Message.obtain(null, PluginHostService.MSG_PAGE);
                m.setData(data);
                m.replyTo = reply;
                try {
                    svc.send(m);
                } catch (RemoteException e) {
                    try { c.unbindService(this_conn); } catch (Throwable ignored) {}
                    cb.fail(String.valueOf(e));
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) { cb.fail("插件进程已断开"); }
            private final ServiceConnection this_conn = this;
        };
        try {
            c.bindService(it, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable e) {
            cb.fail(String.valueOf(e));
        }
    }

    interface Callback {
        void ok(String pageJson);
        void fail(String why);
    }
}

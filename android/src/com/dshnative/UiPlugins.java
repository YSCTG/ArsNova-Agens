package com.dshnative;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import dalvik.system.DexClassLoader;

/**
 * 原生 UI 插件的加载器。
 *
 * 目录约定：
 *
 *   <files>/uiplugins/<id>/
 *       plugin.json      {"id":"…","title":"…","subtitle":"…","class":"com.x.Y"}
 *       classes.dex      插件代码（javac + d8 产物）
 *
 * 加载成功的插件注册成侧栏的一行；点开是全屏 Dialog，内容是插件自己 new 出来的原生 View。
 *
 * 这里刻意做得"失败即关闭"：任何一个插件出错只影响它自己，宿主照常运行。
 */
final class UiPlugins {

    /** 契约版本：只加载这个版本。 */
    static final int API = 1;

    private UiPlugins() {}

    /** 一个已加载的插件。 */
    static final class Loaded {
        final String id, title, subtitle;
        final UiPlugin impl;
        Loaded(String id, String title, String subtitle, UiPlugin impl) {
            this.id = id; this.title = title; this.subtitle = subtitle; this.impl = impl;
        }
    }

    static File root(Context c) {
        File d = new File(c.getFilesDir(), "uiplugins");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** 首次运行时把内置的示例插件解到私有目录：让"能装界面插件"这件事可以立刻看到。 */
    static void installSample(Context c) {
        try {
            File dir = new File(root(c), "com.example.uiplug");
            File dex = new File(dir, "classes.dex");
            if (dex.isFile()) return;
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            java.io.InputStream in = c.getAssets().open("uiplug-sample/classes.dex");
            java.io.FileOutputStream out = new java.io.FileOutputStream(dex);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            java.io.InputStream mf = c.getAssets().open("uiplug-sample/plugin.json");
            java.io.FileOutputStream mo = new java.io.FileOutputStream(new File(dir, "plugin.json"));
            while ((n = mf.read(buf)) > 0) mo.write(buf, 0, n);
            mo.close();
            mf.close();
            android.util.Log.i("DSHUI", "示例界面插件已安装到 " + dir);
        } catch (Throwable e) {
            android.util.Log.w("DSHUI", "示例界面插件安装失败：" + e);
        }
    }

    /** 扫目录，返回所有能加载的插件（失败的跳过并记日志）。 */
    static List<Loaded> load(Context c) {
        installSample(c);
        List<Loaded> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            try {
                Loaded p = loadOne(c, d);
                if (p != null) out.add(p);
            } catch (Throwable e) {
                android.util.Log.w("DSHUI", "UI 插件加载失败 " + d.getName() + "：" + e);
            }
        }
        return out;
    }

    private static Loaded loadOne(Context c, File dir) throws Exception {
        File mf = new File(dir, "plugin.json");
        File dex = new File(dir, "classes.dex");
        if (!mf.isFile() || !dex.isFile()) return null;

        JSONObject m = new JSONObject(Plugin.readText(mf));
        String id = m.optString("id", "").trim();
        String cls = m.optString("class", "").trim();
        if (id.isEmpty() || cls.isEmpty()) {
            android.util.Log.w("DSHUI", "插件 " + dir.getName() + " 缺 id 或 class");
            return null;
        }

        File optDir = new File(c.getCodeCacheDir(), "uiplug");
        //noinspection ResultOfMethodCallIgnored
        optDir.mkdirs();
        DexClassLoader cl = new DexClassLoader(dex.getAbsolutePath(), optDir.getAbsolutePath(),
                null, UiPlugins.class.getClassLoader());

        Class<?> k = cl.loadClass(cls);
        Object inst = k.newInstance();
        if (!(inst instanceof UiPlugin)) {
            android.util.Log.w("DSHUI", "插件 " + id + " 的类没实现 UiPlugin");
            return null;
        }
        UiPlugin p = (UiPlugin) inst;
        if (p.api() != API) {
            android.util.Log.w("DSHUI", "插件 " + id + " 要求 api=" + p.api()
                    + "，宿主只支持 " + API + "，已跳过");
            return null;
        }
        return new Loaded(id, p.title() == null ? id : p.title(),
                p.subtitle() == null ? "" : p.subtitle(), p);
    }

    /** 把已加载的插件打开成全屏 Dialog。 */
    static void show(Context c, Loaded p) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFFF4F3F1);

        TextView head = new TextView(c);
        head.setText(p.title);
        head.setTextSize(17);
        head.setTextColor(0xFF1B1B1C);
        head.setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 10));
        box.addView(head);

        View body;
        try {
            JSONObject props = new JSONObject();
            props.put("workspace", Ws.active(c).getAbsolutePath());
            body = p.impl.build(c, props);
        } catch (Throwable e) {
            TextView err = new TextView(c);
            err.setText("插件出错：" + e);
            err.setTextSize(13);
            err.setTextColor(0xFFB00020);
            err.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 16));
            body = err;
        }
        if (body == null) {
            TextView none = new TextView(c);
            none.setText("（插件这次没有内容）");
            none.setTextSize(13);
            none.setTextColor(0xFF8A8886);
            none.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 16));
            body = none;
        }
        ScrollView sv = new ScrollView(c);
        sv.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        new AlertDialog.Builder(c)
                .setView(box)
                .setPositiveButton("关闭", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { d.dismiss(); }
                })
                .show();
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }
}

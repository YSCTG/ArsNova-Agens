package com.arsnova.agens;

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
public final class UiPlugins {

    /** 契约版本：只加载这个版本。 */
    public static final int API = 1;

    private UiPlugins() {}

    /** 用户删过示例就记住，下次启动别再装回来（删了又长出来，谁都会以为删除坏了）。 */
    public static final String SAMPLE_ID = "com.example.uiplug";
    public static final String GONE_KEY = "uiplug_sample_gone";

    /** 已安装的界面插件清单：只看目录读 plugin.json，不加载 dex，没有副作用。 */
    public static List<String[]> installed(Context c) {
        List<String[]> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            File mf = new File(d, "plugin.json");
            if (!mf.isFile()) continue;
            try {
                org.json.JSONObject m = new org.json.JSONObject(Plugin.readText(mf));
                out.add(new String[]{m.optString("id", d.getName()),
                        m.optString("title", m.optString("id", d.getName()))});
            } catch (Throwable ignored) {}
        }
        return out;
    }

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

    /** 一个已加载的插件。 */
    static final class Loaded {
        final String id, title, subtitle;
        final UiPlugin impl;
        public Loaded(String id, String title, String subtitle, UiPlugin impl) {
            this.id = id; this.title = title; this.subtitle = subtitle; this.impl = impl;
        }
    }

    public static File root(Context c) {
        File d = new File(c.getFilesDir(), "uiplugins");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /**
     * 从 zip 安装一个界面插件。
     *
     * 为什么要它：插件的目标目录在应用私有空间，普通用户没法 adb push 进去。
     * 有了这个入口，模型把 zip 放进工作区，调一次工具就装好了——
     * 能力才算真的可用，而不是"理论上支持"。
     *
     * zip 里必须有 plugin.json 和 classes.dex（可以在根，也可以在一个子目录里）。
     *
     * 注意：**类和方法都必须是 public**。调用方 ui_plugin_install 在独立 dex 里，
     * 跑在另一个 ClassLoader 上；包私有会抛 Illegal class access（踩过，表现是
     * 工具报错但没人看得出为什么）。
     */
    public static String installFromZip(Context c, File zip) throws Exception {
        if (zip == null || !zip.isFile()) return "错误：找不到 zip";
        if (!zip.getName().toLowerCase().endsWith(".zip")) return "错误：不是 .zip 文件";

        java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip);
        try {
            String jsonPath = null, dexPath = null;
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String n = e.getName();
                if (n.endsWith("plugin.json") && (jsonPath == null || n.length() < jsonPath.length())) jsonPath = n;
                if (n.endsWith("classes.dex") && (dexPath == null || n.length() < dexPath.length())) dexPath = n;
            }
            if (jsonPath == null) return "错误：zip 里没有 plugin.json";
            if (dexPath == null) return "错误：zip 里没有 classes.dex";

            String json = readEntry(zf, jsonPath);
            JSONObject m = new JSONObject(json);
            String id = m.optString("id", "").trim();
            String cls = m.optString("class", "").trim();
            if (id.isEmpty() || cls.isEmpty()) return "错误：plugin.json 缺 id 或 class";
            // 与市场/桌面导入同一套规则：只允许 [A-Za-z0-9._-]，不能以 . 开头或结尾
            //（"." / ".." 曾能通过旧正则，把 classes.dex 写到 files/ 根目录并立刻被加载）
            if (!Market.safeName(id)) return "错误：id 只能用字母数字和 . _ -，且不能以 . 开头或结尾";

            File rootDir = root(c);
            File dir = new File(rootDir, id);
            try {
                if (!dir.getCanonicalPath().startsWith(rootDir.getCanonicalPath() + File.separator)) {
                    return "错误：id 越界";
                }
            } catch (Throwable t) {
                return "错误：id 非法";
            }
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            writeOut(new File(dir, "classes.dex"), zf.getInputStream(zf.getEntry(dexPath)));
            // 记下 dex 指纹：以后被替换就能发现
            File dexFile = new File(dir, "classes.dex");
            JSONObject withHash = new JSONObject(json);
            withHash.put("sha256", sha256(dexFile));
            java.io.FileOutputStream fo = new java.io.FileOutputStream(new File(dir, "plugin.json"));
            fo.write(withHash.toString().getBytes("UTF-8"));
            fo.close();

            // 立刻试加载一次：坏的插件不该"装上了但点开报错"
            Loaded p0 = loadOne(c, dir);
            if (p0 == null) return "已解压到 " + dir + "，但加载失败（看日志 DSHUI）";
            return "已安装界面插件：" + p0.title + "（" + id + "）。侧栏里能看到它。";
        } finally {
            zf.close();
        }
    }

    private static String readEntry(java.util.zip.ZipFile zf, String name) throws Exception {
        java.io.InputStream in = zf.getInputStream(zf.getEntry(name));
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    private static void writeOut(File to, java.io.InputStream in) throws Exception {
        java.io.FileOutputStream out = new java.io.FileOutputStream(to);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close();
        in.close();
    }

    /** 首次运行时把内置的示例插件解到私有目录：让"能装界面插件"这件事可以立刻看到。 */
    public static void installSample(Context c) {
        if (Prefs.get(c).getBoolean(GONE_KEY, false)) return;   // 用户删过，别再装回来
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
            android.util.Log.i("ARNUI", "示例界面插件已安装到 " + dir);
        } catch (Throwable e) {
            android.util.Log.w("ARNUI", "示例界面插件安装失败：" + e);
        }
    }

    /** 扫目录，返回所有能加载的插件（失败的跳过并记日志）。 */
    public static List<Loaded> load(Context c) {
        // 自带的示例界面插件不再自动安装：全新安装应该是干净的
        List<Loaded> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            try {
                Loaded p = loadOne(c, d);
                if (p != null) out.add(p);
            } catch (Throwable e) {
                android.util.Log.w("ARNUI", "UI 插件加载失败 " + d.getName() + "：" + e);
            }
        }
        return out;
    }

    /** 文件的 sha256（十六进制小写）。 */
    public static String sha256(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** 校验签名：签名对象是 "dex 的 sha256 十六进制字符串"，算法 SHA256withECDSA。 */
    public static boolean verifySig(String dexSha256, String pubKeyB64, String sigB64) {
        try {
            byte[] key = android.util.Base64.decode(pubKeyB64, android.util.Base64.NO_WRAP);
            byte[] sig = android.util.Base64.decode(sigB64, android.util.Base64.NO_WRAP);
            java.security.PublicKey pk = java.security.KeyFactory.getInstance("EC")
                    .generatePublic(new java.security.spec.X509EncodedKeySpec(key));
            java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSA");
            s.initVerify(pk);
            s.update(dexSha256.getBytes("UTF-8"));
            return s.verify(sig);
        } catch (Throwable e) {
            android.util.Log.w("ARNUI", "验签异常：" + e);
            return false;
        }
    }

    private static Loaded loadOne(Context c, File dir) throws Exception {
        File mf = new File(dir, "plugin.json");
        File dex = new File(dir, "classes.dex");
        if (!mf.isFile() || !dex.isFile()) return null;

        JSONObject m = new JSONObject(Plugin.readText(mf));
        String id = m.optString("id", "").trim();
        String cls = m.optString("class", "").trim();
        if (id.isEmpty() || cls.isEmpty()) {
            android.util.Log.w("ARNUI", "插件 " + dir.getName() + " 缺 id 或 class");
            return null;
        }

        // 指纹校验：plugin.json 里带 sha256 就核对，防止装上之后被替换
        String want = m.optString("sha256", "").trim();
        if (!want.isEmpty()) {
            String got = sha256(dex);
            if (!want.equalsIgnoreCase(got)) {
                android.util.Log.w("ARNUI", "插件 " + id + " 的 dex 指纹不匹配（期望 "
                        + want.substring(0, Math.min(8, want.length())) + "…，实际 "
                        + got.substring(0, 8) + "…），拒绝加载");
                return null;
            }
        }

        // 来源签名：签的是 dex 的 sha256。首装信任（TOFU），之后换 key 就拒绝。
        String pub = m.optString("pubkey", "").trim();
        String sig = m.optString("sig", "").trim();
        if (!pub.isEmpty() && !sig.isEmpty()) {
            if (!verifySig(sha256(dex), pub, sig)) {
                android.util.Log.w("ARNUI", "插件 " + id + " 签名不匹配，拒绝加载");
                return null;
            }
            String trusted = Prefs.get(c).getString("uiplug_key_" + id, "");
            if (trusted.isEmpty()) {
                Prefs.get(c).edit().putString("uiplug_key_" + id, pub).apply();
                android.util.Log.i("ARNUI", "插件 " + id + " 首次安装，信任其签名 key");
            } else if (!trusted.equals(pub)) {
                android.util.Log.w("ARNUI", "插件 " + id + " 换了签名 key（已信任 "
                        + trusted.substring(0, Math.min(12, trusted.length())) + "…），拒绝加载");
                return null;
            }
        } else {
            android.util.Log.w("ARNUI", "插件 " + id + " 未签名（可安装，但来源不可验证）");
        }

        File optDir = new File(c.getCodeCacheDir(), "uiplug");
        //noinspection ResultOfMethodCallIgnored
        optDir.mkdirs();
        DexClassLoader cl = new DexClassLoader(dex.getAbsolutePath(), optDir.getAbsolutePath(),
                null, UiPlugins.class.getClassLoader());

        Class<?> k = cl.loadClass(cls);
        Object inst = k.newInstance();
        if (!(inst instanceof UiPlugin)) {
            android.util.Log.w("ARNUI", "插件 " + id + " 的类没实现 UiPlugin");
            return null;
        }
        UiPlugin p = (UiPlugin) inst;
        if (p.api() != API) {
            android.util.Log.w("ARNUI", "插件 " + id + " 要求 api=" + p.api()
                    + "，宿主只支持 " + API + "，已跳过");
            return null;
        }
        return new Loaded(id, p.title() == null ? id : p.title(),
                p.subtitle() == null ? "" : p.subtitle(), p);
    }

    /** 把已加载的插件打开成全屏 Dialog。 */
    public static void show(Context c, Loaded p) {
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

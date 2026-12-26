package com.arsnova.agens;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 换包名 / 换机时搬家。
 *
 * 为什么需要：Android 的数据都是按包名隔离的，改包名等于换了个应用——
 * 会话历史、插件、偏好全在新包名下看不见。授权（无障碍、Shizuku、文件、通知）
 * 也只能重新给一遍，这个没有技术手段绕。
 *
 * 能搬的：会话历史、插件文件、极少数无害的体验偏好（白名单）。
 * 走 /sdcard/ArsNovaAgens/.migrate 中转（两个包名都能读写共享存储）。
 *
 * 安全说明（2026-12 收紧，2026-12-26 安全 Medium 再收紧）：中转目录在共享存储里，
 * 别的 App / 文件管理器都能读写 ——
 *   · 偏好改为白名单导入/导出（MigratePolicy.importableKey）：凭据、API 地址、权限模式、
 *     插件同意记录（exec_ok_* / market_ok_*）、启用开关（plug_on_* / pkg_on_*）一律不搬；
 *   · 导入的插件：强制 lab 作用域 + 默认停用 + 清掉同意记录（要重新启用、重新同意）；
 *   · 不再冷启动自动导入：启动时只提示「发现上一版数据」，用户点「导入」才执行；
 *     meta.from 只是标签，不能当来源凭据（谁都能写 com.arsnova.agens）。
 */
public final class Migrate {

    public static final String DIR = ".migrate";

    private Migrate() {}

    private static File dir(Context c) {
        return new File(Ws.active(c), DIR);
    }

    public static boolean pending(Context c) {
        File d = dir(c);
        return new File(d, "meta.json").isFile();
    }

    /**
     * 导出方包名白名单。只是「看起来像自家写的」的弱标签 —— 别的 App 也能往 meta.json 里写
     * com.arsnova.agens，所以它不作为信任依据；真正的保护是偏好白名单 + 插件默认停用 + 无同意记录。
     */
    public static boolean knownFrom(String from) {
        if (from == null) return false;
        String f = from.trim();
        return f.startsWith("com.arsnova.agens") || f.startsWith("com.dshs");
    }

    /** 给确认框看的摘要（读 meta.json）；没有或读不出返回 null。 */
    public static JSONObject peek(Context c) {
        try {
            File mf = new File(dir(c), "meta.json");
            if (!mf.isFile()) return null;
            return new JSONObject(read(mf));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把当前应用的数据写到共享存储，供新包名的版本导入。不写任何凭据（key.txt 不再导出）。 */
    public static String export(Context c) {
        try {
            File d = dir(c);
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            int sessions = copyDir(new File(c.getFilesDir(), "sessions"), new File(d, "sessions"));
            int plugins = copyDir(new File(c.getFilesDir(), "plugins"), new File(d, "plugins"));

            // 偏好：只导出白名单里的无害体验键（凭据、地址、模式、同意记录、开关一律不落明文到共享存储）。
            SharedPreferences p = Prefs.get(c);
            JSONObject prefs = new JSONObject();
            for (String k : p.getAll().keySet()) {
                if (!MigratePolicy.importableKey(k)) continue;
                Object safe = MigratePolicy.sanitizeValue(k, p.getAll().get(k));
                if (safe != null) prefs.put(k, safe);
            }
            write(new File(d, "prefs.json"), prefs.toString(2).getBytes("UTF-8"));

            JSONObject meta = new JSONObject();
            meta.put("from", c.getPackageName());
            meta.put("at", System.currentTimeMillis());
            meta.put("sessions", sessions);
            meta.put("plugins", plugins);
            write(new File(d, "meta.json"), meta.toString(2).getBytes("UTF-8"));

            return "已导出：" + sessions + " 个会话、" + plugins + " 个插件 → " + d.getAbsolutePath()
                    + "\n（未导出 API key、令牌、API 地址、权限模式、插件同意记录等；换机器后重新填一次）";
        } catch (Exception e) {
            return "导出失败：" + e.getMessage();
        }
    }

    /**
     * 导入上一版导出的数据（只在用户在确认框里点了「导入」之后调用；不再冷启动自动执行）。
     * 偏好只认白名单（值也会清洗）；导入的插件默认停用、清同意记录、强制 lab 作用域（见类头安全说明）。
     * 2026-12-26 自审：任何一步失败都不能把「已拷进 files/plugins 的插件」留在启用态 ——
     * 所以插件拷贝 / 停用 / 清同意无论偏好解析是否成功都要跑完（偏好坏了只跳过偏好）。
     */
    public static String importIfPresent(Context c) {
        File d = dir(c);
        if (!new File(d, "meta.json").isFile()) return null;
        try {
            JSONObject meta = new JSONObject(read(new File(d, "meta.json")));
            if (!knownFrom(meta.optString("from", ""))) {
                return "拒绝导入：来源 " + meta.optString("from", "?") + " 不是 ArsNova 的自家包名";
            }

            // 1) 偏好：白名单 + 值清洗；prefs.json 坏了只跳过偏好，不中断后面的插件清理
            try {
                File pf = new File(d, "prefs.json");
                if (pf.isFile()) {
                    JSONObject prefs = new JSONObject(read(pf));
                    SharedPreferences.Editor e = Prefs.get(c).edit();
                    java.util.Iterator<String> it = prefs.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        if (!MigratePolicy.importableKey(k)) continue;   // 白名单：同意 / 模式 / 开关 / 凭据一律不导入
                        Object safe = MigratePolicy.sanitizeValue(k, prefs.get(k));
                        if (safe == null) continue;
                        if (safe instanceof Integer) e.putInt(k, (Integer) safe);
                        else e.putString(k, String.valueOf(safe));
                    }
                    e.apply();
                }
            } catch (Throwable t) {
                android.util.Log.w("ARNSEC", "迁移：prefs.json 解析失败，已跳过偏好: " + t);
            }

            // 2) 会话
            int sessions = copyDir(new File(d, "sessions"), new File(c.getFilesDir(), "sessions"));

            // 3) 插件：先按 manifest / 市场清单算出真正的 id（Plugin.id 取 manifest 的 id，不一定等于目录名），
            //    再拷贝；拷贝后逐个停用 + 清同意 + 强制 lab。id 伪装成内置（builtin.*）的直接删掉。
            File srcPlugins = new File(d, "plugins");
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            java.util.List<String> importedDirs = new java.util.ArrayList<>();
            java.util.List<String> dropDirs = new java.util.ArrayList<>();
            java.util.List<File> dropFiles = new java.util.ArrayList<>();
            File[] entries = srcPlugins.listFiles();
            if (entries != null) for (File en : entries) {
                String base = en.getName();
                if (base == null || base.isEmpty() || base.equals(".") || base.equals("..")) continue;
                if (en.isDirectory()) {
                    String id = pluginIdOf(new File(en, "manifest.json"), base);
                    if (id.startsWith("builtin.") || base.startsWith("builtin.")) { dropDirs.add(base); continue; }
                    ids.add(id);
                    ids.add(base);
                    importedDirs.add(base);
                } else if (base.endsWith(".json")) {
                    String stem = base.substring(0, base.length() - 5);
                    String id = pluginIdOf(en, stem);
                    if (id.startsWith("builtin.") || stem.startsWith("builtin.")) { dropFiles.add(en); continue; }
                    ids.add(id);
                    ids.add(stem);
                }
            }
            int plugins = copyDir(srcPlugins, new File(c.getFilesDir(), "plugins"));
            File dstPlugins = new File(c.getFilesDir(), "plugins");
            for (String b : dropDirs) deleteTree(new File(dstPlugins, b));
            for (File f : dropFiles) deleteTree(new File(dstPlugins, f.getName()));

            // 4) 重置同意与开关：全局清掉同意 / 信任键；导入的插件显式停用（内核包默认是开的）+ 强制 lab
            //    （bare 与 anp: 两套键都写 false —— 运行时读 bare，界面开关读写 anp: 前缀）
            SharedPreferences.Editor reset = Prefs.get(c).edit();
            boolean changed = false;
            for (String k : new java.util.ArrayList<>(Prefs.get(c).getAll().keySet())) {
                if (MigratePolicy.consentKey(k)) { reset.remove(k); changed = true; }
            }
            for (String id : ids) {
                reset.putBoolean("plug_on_" + id, false);
                reset.putBoolean("plug_on_anp:" + id, false);
                reset.putBoolean("plugin_on_" + id, false);
                reset.putBoolean("pkg_on_anp:" + id, false);
                reset.putBoolean("pkg_on_" + id, false);
                reset.remove("exec_ok_" + id).remove("market_ok_" + id)
                        .remove("plugin_cfg_" + id).remove("uiplug_key_" + id);
                changed = true;
            }
            if (changed) reset.apply();
            for (String dirName : importedDirs) forceLabScope(new File(dstPlugins, dirName));

            // 5) key.txt 不导入（自审：旧代码会把共享存储里的 key.txt 写进 Secret，和「凭据不导入」矛盾）
            //    —— 凭据只由用户自己重新填。

            // 搬完就删：残余内容不该长期留在共享存储里（含可能残留的 key.txt）
            deleteTree(d);
            return "已从上一版导入：" + sessions + " 个会话、" + plugins
                    + " 个插件（插件默认停用、需重新同意；凭据 / 模式 / 同意记录 / key.txt 不导入）";
        } catch (Throwable e) {
            return "导入失败：" + e.getMessage();
        }
    }

    /** 读插件清单里的 id（没有就读不出 → 用目录名 / 文件名兜底）。 */
    private static String pluginIdOf(File manifest, String fallback) {
        try {
            if (manifest != null && manifest.isFile()) {
                JSONObject m = new JSONObject(read(manifest));
                String id = m.optString("id", "").trim();
                if (!id.isEmpty()) return id;
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    /** 把导入插件的 manifest 的 scope 改成 lab（只在 ArsNova Mode 里可见）；失败忽略。 */
    private static void forceLabScope(File pluginDir) {
        try {
            File mf = new File(pluginDir, "manifest.json");
            if (!mf.isFile()) return;
            JSONObject m = new JSONObject(read(mf));
            m.put("scope", "lab");
            write(mf, m.toString().getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    // ---------------- 工具 ----------------

    private static String canonical(File f) {
        try { return f.getCanonicalPath(); } catch (Throwable t) { return ""; }
    }

    private static int copyDir(File from, File to) {
        if (from == null || !from.isDirectory()) return 0;
        //noinspection ResultOfMethodCallIgnored
        to.mkdirs();
        File[] fs = from.listFiles();
        if (fs == null) return 0;
        String base = canonical(from);
        int n = 0;
        for (File f : fs) {
            // 符号链接可能把拷贝带出 .migrate 目录（读 / 写到别处）或指向自己形成环 ——
            // 只认严格在源目录之内的真实路径（等于 base 自己的链接也拒绝，否则 copyDir 会无限递归）。
            String p = canonical(f);
            if (base.isEmpty() || p.isEmpty() || !p.startsWith(base + File.separator)) continue;
            File dst = new File(to, f.getName());
            try {
                if (f.isDirectory()) {
                    n += copyDir(f, dst);
                } else {
                    FileInputStream in = new FileInputStream(f);
                    FileOutputStream out = new FileOutputStream(dst);
                    byte[] buf = new byte[8192];
                    int k;
                    while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
                    in.close();
                    out.close();
                    n++;
                }
            } catch (Exception ignored) {}
        }
        return n;
    }

    private static void write(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        out.write(data);
        out.close();
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[(int) f.length()];
        int n = in.read(buf);
        in.close();
        return new String(buf, 0, Math.max(n, 0), "UTF-8");
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) deleteTree(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}

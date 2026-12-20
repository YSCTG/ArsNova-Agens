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
 * 能搬的：会话历史、插件、非敏感偏好、定时任务。
 * 走 /sdcard/ArsNovaAgens/.migrate 中转（两个包名都能读写共享存储）。
 *
 * 安全说明（2026-12 收紧）：中转目录在共享存储里，别的 App / 文件管理器都能读写 ——
 *   · 凭据（API key、GitHub token、外部指令令牌）、API 地址 base_url、权限模式、
 *     更新签名开关、能力包开关等敏感键既不导出也不导入（isSensitiveKey）；
 *   · 不再冷启动自动导入：启动时只提示「发现上一版数据」，用户点「导入」才执行；
 *     且只认自家包名（com.arsnova.agens* / com.dshs*）写出的 meta.json。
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

    /** 导出方包名白名单：迁移只在这几个自家包名之间搬（别人写的 meta.json 不认）。 */
    public static boolean knownFrom(String from) {
        if (from == null) return false;
        String f = from.trim();
        return f.startsWith("com.arsnova.agens") || f.startsWith("com.dshs");
    }

    /**
     * 共享存储里的 .migrate 可能被别的 App / 文件管理器改写，所以：
     *   · 不自动导入 —— 只在启动时提示，用户点「导入」才执行；
     *   · 凭据、地址、安全开关一律不导出也不导入（isSensitiveKey）。
     * 以前是每次冷启动无条件把 prefs.json 全量写回偏好：改掉 base_url 就能把 API key 带到攻击者主机。
     */
    public static boolean isSensitiveKey(String k) {
        if (k == null) return true;
        String s = k.toLowerCase(java.util.Locale.US);
        if (s.equals("base_url") || s.equals("ext_prompt_open") || s.equals("ext_token")
                || s.equals("perm_mode") || s.equals("update_allow_unsigned") || s.equals("market_url")
                || s.equals("github_token") || s.equals("migrated_done") || s.equals("migrate_approved")
                || s.equals("onboarded") || s.equals("startup_key_asked")
                || s.equals("adb_shell_enabled") || s.equals("adb_host") || s.equals("adb_last_ok")
                || s.equals("root_hint")) return true;
        String[] prefixes = {"adb_", "pc_", "relay_", "api_key", "ext_", "github_", "perm_", "market_",
                "pkg_on_", "update_", "secret", "migrat"};
        for (String p : prefixes) if (s.startsWith(p)) return true;
        String[] suffixes = {"_token", "_enc", "_key", "_secret", "_pair", "_password"};
        for (String p : suffixes) if (s.endsWith(p)) return true;
        return false;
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

    /** 把当前应用的数据写到共享存储，供新包名的版本导入。 */
    /** 是否连 API key 一起导出（明文）。默认不导出。 */
    public static boolean exportKey = false;

    public static String export(Context c) {
        try {
            File d = dir(c);
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            int sessions = copyDir(new File(c.getFilesDir(), "sessions"), new File(d, "sessions"));
            int plugins = copyDir(new File(c.getFilesDir(), "plugins"), new File(d, "plugins"));

            // 偏好：除了 "api_key_enc"（换包名解不开），整份 xml 复制过去也没用，
            // 拆成 JSON 更可控。
            SharedPreferences p = Prefs.get(c);
            JSONObject prefs = new JSONObject();
            for (String k : p.getAll().keySet()) {
                if (isSensitiveKey(k)) continue;   // 凭据/地址/安全开关不落明文到共享存储
                Object v = p.getAll().get(k);
                if (v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) {
                    prefs.put(k, v);
                }
            }
            write(new File(d, "prefs.json"), prefs.toString(2).getBytes("UTF-8"));

            // 明文密钥不再默认导出：导出目录可能落在共享存储，任何 App 都读得到。
            // 真要搬机器时由界面显式要求（afterExport 里提示用户自己去换 key 更稳妥）。
            if (exportKey) {
                String key = Secret.get(p);
                write(new File(d, "key.txt"), (key == null ? "" : key).getBytes("UTF-8"));
            }

            JSONObject meta = new JSONObject();
            meta.put("from", c.getPackageName());
            meta.put("at", System.currentTimeMillis());
            meta.put("sessions", sessions);
            meta.put("plugins", plugins);
            write(new File(d, "meta.json"), meta.toString(2).getBytes("UTF-8"));

            return "已导出：" + sessions + " 个会话、" + plugins + " 个插件 → " + d.getAbsolutePath()
                    + (exportKey ? "\n注意：key.txt 是明文，搬完请删掉这个目录。" : "\n（未导出 API key、令牌、API 地址等敏感项；换机器后重新填一次）");
        } catch (Exception e) {
            return "导出失败：" + e.getMessage();
        }
    }

    /**
     * 导入上一版导出的数据（只在用户在确认框里点了「导入」之后调用；不再冷启动自动执行）。
     * 来源必须是自家包名；敏感键（地址/令牌/权限模式/安全开关）一律跳过。
     */
    public static String importIfPresent(Context c) {
        File d = dir(c);
        if (!new File(d, "meta.json").isFile()) return null;
        try {
            JSONObject meta = new JSONObject(read(new File(d, "meta.json")));
            if (!knownFrom(meta.optString("from", ""))) {
                return "拒绝导入：来源 " + meta.optString("from", "?") + " 不是 ArsNova 的自家包名";
            }
            int sessions = copyDir(new File(d, "sessions"), new File(c.getFilesDir(), "sessions"));
            int plugins = copyDir(new File(d, "plugins"), new File(c.getFilesDir(), "plugins"));

            File pf = new File(d, "prefs.json");
            if (pf.isFile()) {
                JSONObject prefs = new JSONObject(read(pf));
                SharedPreferences.Editor e = Prefs.get(c).edit();
                java.util.Iterator<String> it = prefs.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (isSensitiveKey(k)) continue;
                    Object v = prefs.get(k);
                    if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
                    else if (v instanceof Integer) e.putInt(k, (Integer) v);
                    else if (v instanceof Long) e.putLong(k, (Long) v);
                    else e.putString(k, String.valueOf(v));
                }
                e.apply();
            }

            File kf = new File(d, "key.txt");
            if (kf.isFile()) {
                String key = read(kf).trim();
                if (!key.isEmpty()) Secret.put(Prefs.get(c), key);
            }

            // 搬完就删：明文 key 不该长期留在共享存储里
            deleteTree(d);
            return "已从上一版导入：" + sessions + " 个会话、" + plugins + " 个插件";
        } catch (Exception e) {
            return "导入失败：" + e.getMessage();
        }
    }

    // ---------------- 工具 ----------------

    private static int copyDir(File from, File to) {
        if (from == null || !from.isDirectory()) return 0;
        //noinspection ResultOfMethodCallIgnored
        to.mkdirs();
        File[] fs = from.listFiles();
        if (fs == null) return 0;
        int n = 0;
        for (File f : fs) {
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

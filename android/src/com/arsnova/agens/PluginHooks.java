package com.arsnova.agens;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * 插件的钩子。
 *
 * 插件在清单里声明 capabilities.hooks：
 *   [{"on": "tool.before", "file": "guard.py", "code": "<源码>"}]
 *
 * 运行方式：把事件以一行 JSON 写进子进程 stdin，读一行 JSON 回来：
 *   {"allow": true|false, "reason": "..."}
 *
 * 失败一律**放行**（fail-open）：插件坏了不该把整个 Agent 卡死，
 * 想强制拦截的插件必须在 stdout 明确回 allow:false。
 */
public final class PluginHooks {

    private static final String TAG = "ARN";

    private PluginHooks() {}

    /** 某个事件的脚本路径（安装时已落盘）。 */
    private static java.util.List<String[]> scripts(Context c, String event) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (JSONObject p : Market.enabledPlugins(c)) {
            JSONObject cap = p.optJSONObject("capabilities");
            org.json.JSONArray hooks = cap == null ? p.optJSONArray("hooks") : cap.optJSONArray("hooks");
            if (hooks == null) continue;
            for (int i = 0; i < hooks.length(); i++) {
                JSONObject h = hooks.optJSONObject(i);
                if (h == null) continue;
                if (!event.equals(h.optString("on", ""))) continue;
                String sc = h.optString("script", "");
                if (!sc.isEmpty() && new File(sc).isFile()) {
                    out.add(new String[]{p.optString("id", ""), sc});
                }
            }
        }
        return out;
    }

    /**
     * 跑一次钩子。
     * @return null 表示放行；否则是"拦截原因"（给模型看）
     */
    public static String before(Context c, String event, JSONObject payload) {
        for (String[] pair : scripts(c, event)) {
            String pluginId = pair[0];
            String script = pair[1];
            // 市场插件以前是"装完就在下一次工具调用时执行"，没有任何同意环节。
            // 现在必须在界面里被启用过（=同意）才跑，否则跳过并记账。
            if (!marketConsented(c, pluginId, script)) {
                Audit.record(c, pluginId, "跳过钩子", "未同意运行 " + new File(script).getName());
                continue;
            }
            try {
                String cmd = Python.commandFor(c, new File(script));
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd);
                pb.redirectErrorStream(true);
                Process p = pb.start();
                OutputStream os = p.getOutputStream();
                os.write((payload.toString() + "\n").getBytes("UTF-8"));
                os.flush();
                os.close();

                BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                String line = br.readLine();
                p.waitFor();

                if (line == null || line.trim().isEmpty()) continue;
                JSONObject o = new JSONObject(line.trim());
                if (!o.optBoolean("allow", true)) {
                    String reason = o.optString("reason", "被插件拦下");
                    Log.i(TAG, "钩子拦截 " + event + "：" + reason);
                    Audit.record(c, pluginId, "拦截", reason);
                    return reason;
                }
            } catch (Throwable t) {
                Log.i(TAG, "钩子执行失败（放行）：" + t);
                Audit.record(c, pluginId, "钩子异常", String.valueOf(t));
            }
        }
        return anpHooks(c, event, payload);
    }

    // ---------------- 市场插件的钩子同意 ----------------

    public static final String MARKET_OK = "market_ok_";

    /** 这个插件的钩子脚本有没有被同意过（脚本内容变了就算过期）。 */
    public static boolean marketConsented(Context c, String pluginId, String scriptPath) {
        if (pluginId == null || pluginId.isEmpty()) return false;
        String raw = Prefs.get(c).getString(MARKET_OK + pluginId, "");
        if (raw == null || raw.isEmpty()) return false;
        String now = sha256Of(new File(scriptPath));
        if (now.isEmpty()) return false;
        return raw.contains(now);
    }

    /**
     * 用户启用这个插件时调用一次：把当前的钩子脚本哈希 + 插件声明的 MCP 脚本哈希记下来。
     * 以后脚本被换掉，哈希对不上，钩子 / MCP 自动停用 —— 和 .anp 的同意模型一致。
     * （2026-12-20 H10：以前 MCP 脚本不在同意范围里，装个市场插件就会在下一次建 Agent 时自动起 Python。）
     */
    public static int recordMarketConsent(Context c, String pluginId, JSONObject plugin) {
        JSONObject cap = plugin.optJSONObject("capabilities");
        org.json.JSONArray hooks = cap == null ? plugin.optJSONArray("hooks") : cap.optJSONArray("hooks");
        if (hooks == null) hooks = plugin.optJSONArray("hooks");
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (int i = 0; hooks != null && i < hooks.length(); i++) {
            JSONObject h = hooks.optJSONObject(i);
            if (h == null) continue;
            String sc = h.optString("script", "");
            if (sc.isEmpty()) continue;
            String h2 = sha256Of(new File(sc));
            if (h2.isEmpty()) continue;
            sb.append(h2).append('\n');
            n++;
        }
        // 插件声明的 MCP stdio 脚本（server.py 等）也要同意过才起 Python
        JSONObject mcp = cap == null ? plugin.optJSONObject("mcp") : cap.optJSONObject("mcp");
        String ms = mcp == null ? "" : mcp.optString("script", "");
        if (!ms.isEmpty()) {
            String mh = sha256Of(new File(ms));
            if (!mh.isEmpty() && !sb.toString().contains(mh)) {
                sb.append(mh).append('\n');
                n++;
            }
        }
        if (n > 0) Prefs.get(c).edit().putString(MARKET_OK + pluginId, sb.toString()).apply();
        return n;
    }

    /** 插件清单里声明的 MCP 脚本路径（没有返回空串）。 */
    public static String mcpScriptOf(JSONObject plugin) {
        if (plugin == null) return "";
        JSONObject cap = plugin.optJSONObject("capabilities");
        JSONObject mcp = cap == null ? plugin.optJSONObject("mcp") : cap.optJSONObject("mcp");
        return mcp == null ? "" : mcp.optString("script", "");
    }

    // ---------------- .anp 插件（导入的生态插件） ----------------

    /** 同意记录：键名 + 是否仍然有效（脚本 hash 变了就算过期）。 */
    public static final String CONSENT_PREFIX = "exec_ok_";
    /** 自检用：最近一次钩子的执行情况。 */
    public static int lastRan = 0;
    public static String lastError = "";
    public static int lastHookCount = 0;

    public static org.json.JSONArray hashes(Plugin p) {
        org.json.JSONArray out = new org.json.JSONArray();
        org.json.JSONArray sc = p.manifest.optJSONArray("scripts");
        if (sc == null) return out;
        for (int i = 0; i < sc.length(); i++) {
            JSONObject o = sc.optJSONObject(i);
            if (o != null) out.put(o.optString("sha256", ""));
        }
        return out;
    }

    /** 同意是否有效：存的 hash 集合必须和当前脚本完全一致。 */
    public static boolean consented(Context c, Plugin p) {
        String raw = Prefs.get(c).getString(CONSENT_PREFIX + p.id, "");
        if (raw == null || raw.isEmpty()) return false;
        org.json.JSONArray now = hashes(p);
        if (now.length() == 0) return false;
        try {
            org.json.JSONArray ok = new JSONObject(raw).optJSONArray("hashes");
            if (ok == null || ok.length() != now.length()) return false;
            for (int i = 0; i < now.length(); i++) {
                boolean hit = false;
                for (int k = 0; k < ok.length(); k++) if (now.optString(i).equals(ok.optString(k))) { hit = true; break; }
                if (!hit) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 算脚本指纹（自检和导入器共用）。 */
    public static String sha256Of(File f) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            java.io.InputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static void grant(Context c, Plugin p) {
        try {
            org.json.JSONArray sc = p.manifest.optJSONArray("scripts");
            JSONObject o = new JSONObject().put("at", System.currentTimeMillis()).put("hashes", hashes(p));
            Prefs.get(c).edit().putString(CONSENT_PREFIX + p.id, o.toString()).apply();
            Audit.record(c, p.id, "exec", "允许执行外部代码（" + (sc == null ? 0 : sc.length()) + " 个脚本，hash 已记录）");
        } catch (Throwable ignored) {}
    }

    public static void revoke(Context c, Plugin p) {
        Prefs.get(c).edit().remove(CONSENT_PREFIX + p.id).apply();
        Audit.record(c, p.id, "exec", "已关闭外部代码执行");
    }

    /** 工具执行完：跑 post_tool 钩子，把它的输出当"提醒"追加给模型。失败即忽略。 */
    public static String after(Context c, JSONObject payload) {
        String mode = Prefs.get(c).getString("mode", "cordis");
        if (!"lab".equals(mode)) return null;
        String tool = payload.optString("tool", "");
        StringBuilder notes = new StringBuilder();
        for (Plugin p : Plugin.installed(c)) {
            if (!"lab".equals(p.scope())) continue;
            if (!Plugin.isOn(c, p.id)) continue;
            if (!consented(c, p)) continue;
            org.json.JSONArray hs = p.manifest.optJSONArray("hooks");
            if (hs == null) continue;
            for (int i = 0; i < hs.length(); i++) {
                JSONObject h = hs.optJSONObject(i);
                if (h == null || !"post_tool".equals(h.optString("event", ""))) continue;
                if (!matchTool(h.optString("match", "*"), tool)) continue;
                String out = runText(c, p, h, payload);
                if (out == null || out.trim().isEmpty()) continue;
                try {
                    JSONObject o = new JSONObject(out);
                    String note = o.optString("note", o.optString("remind", ""));
                    if (!note.isEmpty()) notes.append(note);
                } catch (Throwable ignored) {
                    if (out.length() < 500) notes.append(out);
                }
            }
        }
        return notes.length() == 0 ? null : notes.toString();
    }

    /** 跑一次脚本，原样返回 stdout（post 钩子用）。 */
    private static String runText(Context c, Plugin p, JSONObject h, JSONObject payload) {
        int timeout = h.optInt("timeoutMs", 5000);
        if (timeout <= 0 || timeout > 30000) timeout = 5000;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", h.optString("command", "true"));
            pb.redirectErrorStream(true);   // 2026-12-26：hook 写 >64KB stderr 不合并会卡在管道上
            pb.directory(new File(Plugin.root(c), p.id));
            File td = Tools.dir(c);
            if (td.isDirectory()) {
                pb.environment().put("PATH", new File(td, "bin").getAbsolutePath() + ":" + System.getenv("PATH"));
                pb.environment().put("LD_LIBRARY_PATH", new File(td, "lib").getAbsolutePath());
            }
            final Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            os.write((payload.toString() + "\n").getBytes("UTF-8"));
            os.close();
            final StringBuilder sb = new StringBuilder();
            final BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
            Thread rd = new Thread(new Runnable() {
                public void run() {
                    try {
                        String line;
                        while ((line = br.readLine()) != null) { if (sb.length() < 4096) sb.append(line).append('\n'); }
                    } catch (Throwable ignored) {}
                }
            });
            rd.setDaemon(true);
            rd.start();
            if (!proc.waitFor(timeout, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                return null;
            }
            rd.join(300);
            return sb.toString().trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 跑 .anp 插件里 pre_tool 的脚本：只认已同意、且 match 命中的。 */
    private static String anpHooks(Context c, String event, JSONObject payload) {
        if (!"tool.before".equals(event)) return null;
        String tool = payload.optString("tool", "");
        String mode = Prefs.get(c).getString("mode", "cordis");
        for (Plugin p : Plugin.installed(c)) {
            if (!"lab".equals(p.scope())) continue;
            // 隔离要彻底：实验室插件的钩子只在 ArsNova Mode 里生效
            if (!"lab".equals(mode)) continue;
            if (!Plugin.isOn(c, p.id)) continue;
            if (!consented(c, p)) continue;
            org.json.JSONArray hs = p.manifest.optJSONArray("hooks");
            if (hs == null) continue;
            lastHookCount = hs.length();
            for (int i = 0; i < hs.length(); i++) {
                JSONObject h = hs.optJSONObject(i);
                if (h == null || !"pre_tool".equals(h.optString("event", ""))) continue;
                if (!matchTool(h.optString("match", "*"), tool)) continue;
                String reason = runOne(c, p, h, tool, payload);
                if (reason != null) return reason;
            }
        }
        return null;
    }

    public static boolean matchTool(String matcher, String tool) {
        if (matcher == null || matcher.isEmpty() || "*".equals(matcher)) return true;
        String m = matcher.toLowerCase(), t = (tool == null ? "" : tool.toLowerCase());
        if (m.contains("|")) {
            for (String one : m.split("\\|")) if (!one.trim().isEmpty() && t.contains(one.trim())) return true;
            return false;
        }
        return t.contains(m);
    }

    /** 单条脚本：事件进 stdin，{allow,reason} 出 stdout；超时放行并记审计。 */
    private static String runOne(Context c, Plugin p, JSONObject h, String tool, JSONObject payload) {
        int timeout = h.optInt("timeoutMs", 5000);
        if (timeout <= 0 || timeout > 30000) timeout = 5000;
        try {
            lastRan++;
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", h.optString("command", "true"));
            pb.redirectErrorStream(true);   // 2026-12-26：hook 写 >64KB stderr 不合并会卡在管道上
            pb.directory(new File(Plugin.root(c), p.id));
            File td = Tools.dir(c);
            if (td.isDirectory()) {
                pb.environment().put("PATH", new File(td, "bin").getAbsolutePath() + ":" + System.getenv("PATH"));
                pb.environment().put("LD_LIBRARY_PATH", new File(td, "lib").getAbsolutePath());
            }
            final Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            JSONObject ev = new JSONObject(payload.toString()).put("plugin", p.id);
            os.write((ev.toString() + "\n").getBytes("UTF-8"));
            os.close();
            final StringBuilder sb = new StringBuilder();
            final BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"));
            Thread rd = new Thread(new Runnable() {
                public void run() {
                    try {
                        String line;
                        while ((line = br.readLine()) != null) { if (sb.length() < 4096) sb.append(line).append('\n'); }
                    } catch (Throwable ignored) {}
                }
            });
            rd.setDaemon(true);
            rd.start();
            if (!proc.waitFor(timeout, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly();
                Audit.record(c, p.id, "钩子", tool + " 超时（放行）");
                return null;
            }
            rd.join(300);
            String out = sb.toString().trim();
            if (out.isEmpty()) return null;
            JSONObject o = new JSONObject(out.split("\n")[0]);
            if (!o.optBoolean("allow", true)) {
                String reason = o.optString("reason", "被插件钩子拦下");
                Audit.record(c, p.id, "钩子", tool + " → 拒绝：" + reason);
                return reason;
            }
            Audit.record(c, p.id, "钩子", tool + " → 放行");
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            Audit.record(c, p.id, "钩子", tool + " 异常（放行）：" + t);
        }
        return null;
    }
}

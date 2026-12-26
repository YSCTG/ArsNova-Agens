package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 能力表 + 策略 + 审计。
 *
 * 这是整个 App 的安全边界，也是"模型看不到 root"的落点：
 * 模型只看到工具名，工具对应一条能力；能力落在哪一档由这里决定。
 *
 * 无 root 手机上的四档（由弱到强）：
 *   APP  —— 普通应用权限。文件、剪贴板、通知、Intent 拉起应用。
 *   A11Y —— 无障碍服务。读界面树、派发手势。这是"无 root 也能操作手机"的通用兜底。
 *   ADB  —— 内置自举到 uid 2000（自己配对，不装 Shizuku）。让 pm/settings/input 变快变稳。
 *   ROOT —— 有就用，没有就降级。永远不是默认档。
 *
 * 失败即关闭：能力所在档位不可用时，对应工具**不进工具清单**，而不是进了再报错。
 */
public final class Policy {

    public enum Tier { APP, A11Y, ADB, ROOT, VD }
    public enum Decision { AUTO, CONFIRM, DENY }

    public static final class Cap {
        public final String name;
        public final Tier tier;
        public final Decision decision;
        public final String desc;
        /** 备选档：任一档就绪即可（例如虚拟屏读取：无障碍跨屏 A11Y 或 helper 后端 VD）。 */
        public final Tier alt;
        Cap(String name, Tier tier, Decision decision, String desc, Tier alt) {
            this.name = name; this.tier = tier; this.decision = decision; this.desc = desc;
            this.alt = alt;
        }
    }

    private static final Map<String, Cap> CAPS = new LinkedHashMap<>();

    private static void put(String name, Tier t, Decision d, String desc) {
        CAPS.put(name, new Cap(name, t, d, desc, null));
    }

    private static void put(String name, Tier t, Decision d, String desc, Tier alt) {
        CAPS.put(name, new Cap(name, t, d, desc, alt));
    }

    static {
        put("fs.read",        Tier.APP,  Decision.AUTO,    "读文件/列目录");
        put("fs.write",       Tier.APP,  Decision.AUTO,    "写文件（工作区=整个手机，默认不拦）");
        put("app.list",       Tier.APP,  Decision.AUTO,    "列出已安装应用");
        put("app.launch",     Tier.APP,  Decision.AUTO,    "启动应用");
        put("clip.read",      Tier.APP,  Decision.AUTO,    "读剪贴板");
        put("clip.write",     Tier.APP,  Decision.AUTO,    "写剪贴板");
        put("notify",         Tier.APP,  Decision.AUTO,    "发通知");
        put("net.fetch",      Tier.APP,  Decision.AUTO,    "网络访问");
        put("net.listen",     Tier.APP,  Decision.AUTO,    "本机监听端口（本地服务给谁连）");
        put("agent.spawn",    Tier.APP,  Decision.AUTO,    "子智能体 / 循环");
        // 定时任务 = 到点无人值守执行模型写的 prompt（ScheduleRunService 用 Headless 监听器跑）。
        // 恒为 CONFIRM，后台/无人值守会话硬拒：不能再让模型自己悄悄排一条"清理…"到点执行（H-2）。
        put("schedule.add",   Tier.APP,  Decision.CONFIRM, "创建定时任务（到点无人值守执行）");
        put("mcp.call",       Tier.APP,  Decision.AUTO,    "调用 MCP server 的工具");
        put("agent.render",   Tier.APP,  Decision.AUTO,    "在对话里渲染 HTML/网页");
        put("screen.capture", Tier.APP,  Decision.AUTO,    "截屏（MediaProjection，需一次性授权）");
        put("ui.read",        Tier.A11Y, Decision.AUTO,    "读界面树");
        // 有工具声明的是 ui.inspect，表里却只有 ui.read ——
        // 未知能力一律 DENY，等于那个工具永远是坏的。
        put("ui.inspect",     Tier.A11Y, Decision.AUTO,    "读界面树（同上）");
        put("ui.act",         Tier.A11Y, Decision.AUTO,    "在界面上点击/滑动/输入");
        // 安装 / 卸载应用走内置 adb 客户端（AdbCli.install 用 argv 的 adb push + pm install）。
        // 它们和 adb.shell 一样挂 APP 档：真正的门槛在 AdbCli 里检查「Android shell 是否启用」，
        // 能力本身恒为 CONFIRM（三档都问）且后台/无人值守硬拒。
        // 以前这四个能力挂 Tier.ADB —— 而 Agent 里 adb 档恒为 false，等于永远 DENY，
        // 从来没有任何工具敢声明它们（2026-12-26 审计 H-1）。sys.settings / sys.input
        // 至今没有任何工具或闸门使用，已删除，不再画空头支票。
        put("pkg.install",    Tier.APP,  Decision.CONFIRM, "安装应用（内置 adb 的 pm install / 系统安装器）");
        put("pkg.uninstall",  Tier.APP,  Decision.CONFIRM, "卸载应用（内置 adb 的 pm uninstall）");
        // shell 不再只属于 root：以 app 自己的身份跑 /system/bin/sh 是允许的，
        // 有 root 就用 su，没有就用 app uid —— 终端能力对所有人开放，但每次都要确认。
        put("shell",          Tier.APP,  Decision.AUTO,    "终端（app 身份；不可回滚的命令仍会问一次）");
        // 设备内 adb（PkgApp.Adb 的 action=shell）：以 uid 2000 执行任意命令 —— 开了 android shell
        // 就等于把 shell 身份交出去，所以单独成能力、恒为 CONFIRM（三档模式都问，后台/定时一律拒）。
        // 虚拟屏的真实安全边界，见 docs/虚拟屏设计 §4「前置安全债」。
        put("adb.shell",      Tier.APP,  Decision.CONFIRM, "以 shell 身份（uid 2000）执行内置 adb 命令");
        // 下面三样以前混在 fs.write / net.fetch 里：
        // 能写文件就等于能装代码、能读网页就等于能把数据发出去 —— 这两条都不成立。
        put("code.install",   Tier.APP,  Decision.CONFIRM, "安装插件 / DEX / APK（=执行别人的代码）");
        put("code.exec",      Tier.APP,  Decision.CONFIRM, "运行外部来源的脚本（钩子等）");
        put("net.egress",     Tier.APP,  Decision.CONFIRM, "把本机数据发到外部");
        // 后台虚拟屏（PkgVScreen / vdisplay.dex）：
        //   read/capture/act 与 ui.* / screen.capture 对称：默认 AUTO，审批模式要问；
        //   session（建屏/启动 App/迁移/关屏）恒为 CONFIRM —— 三档模式都要确认。
        //   四个能力都挂 VD 档（内置 shell 已连 / root）：虚拟屏只有 VD 后端能建，
        //   没有后端时 read/capture/act 必然没有会话可用 —— 以前主档写 A11Y，开无障碍没开 shell 时
        //   8 个必败的 vdisplay_* 工具也会进清单；现在没有后端就整体不出现（fail-closed）。
        //   无障碍（A11Y）仍是 VD 后端之上的数据面（dump / 按文字点 / 写文字 / 手势），但不单独解锁工具。
        put("vdisplay.read",    Tier.VD,   Decision.AUTO,    "读后台虚拟屏的状态 / 窗口树");
        put("vdisplay.capture", Tier.VD,   Decision.AUTO,    "截后台虚拟屏的画面");
        put("vdisplay.act",     Tier.VD,   Decision.AUTO,    "在后台虚拟屏里点击 / 滑动 / 输入 / 按键");
        put("vdisplay.session", Tier.VD,   Decision.CONFIRM, "创建/关闭后台虚拟屏、在其中启动应用");
    }

    public static Cap cap(String name) { return CAPS.get(name); }

    /** 能力表里的全部能力名（顺序同表）。给自检与 JVM 单测用。 */
    public static java.util.List<String> names() { return new java.util.ArrayList<>(CAPS.keySet()); }

    // ---------------- 权限模式 ----------------
    //
    // 三档，用户自己选：
    //   审批 —— 需授权的操作都弹窗。最安全，也最打断。
    //   常规 —— 只有危险操作弹窗（默认）。
    //   自动 —— 除极危（装/跑别人代码、卸载、改系统）以外不弹窗。
    //
    // 没有第三档"智能判断"：那种东西最后要么等于自动化，要么等于全审批，
    // 却让人以为自己被保护着。

    public static final String MODE_APPROVE = "approve";   // 审批：需授权的操作都弹窗
    public static final String MODE_NORMAL  = "normal";    // 常规：危险操作弹窗（默认）
    public static final String MODE_AUTO    = "auto";      // 自动：除极危以外不弹窗

    /** 审批模式：这些都要先问过才做。 */
    private static final java.util.Set<String> ASK_APPROVE = new java.util.HashSet<>(java.util.Arrays.asList(
            "fs.write", "shell", "adb.shell", "code.install", "code.exec", "net.egress",
            "pkg.install", "pkg.uninstall", "schedule.add",
            "ui.act", "screen.capture", "mcp.call", "app.launch",
            "vdisplay.read", "vdisplay.capture", "vdisplay.act", "vdisplay.session"));

    /** 常规模式：只有不可回滚、越界、执行别人代码这几类才问。 */
    private static final java.util.Set<String> ASK_NORMAL = new java.util.HashSet<>(java.util.Arrays.asList(
            "code.install", "code.exec", "net.egress", "pkg.install", "pkg.uninstall",
            "schedule.add", "adb.shell", "vdisplay.session"));

    /** 自动模式：极危才问 —— 装/跑别人的代码、卸载、改系统设置。 */
    private static final java.util.Set<String> ASK_EXTREME = new java.util.HashSet<>(java.util.Arrays.asList(
            "code.install", "code.exec", "pkg.install", "pkg.uninstall", "adb.shell", "vdisplay.session"));

    /**
     * 后台/无人值守会话（用户切到别的会话、定时任务）一律硬拒的能力。
     * 这些是"不可回滚 / 修改系统 / 把 shell 身份交出去 / 操作隐藏屏"的一类：
     * 不能因为用户在交互会话里点过一次「本任务内都允许」就让后台任务也跟着放行。
     * 判定在 Agent.gate 里、查资源授权之前做（grant 只是省弹窗，不越过这条线）。
     */
    private static final java.util.Set<String> NEVER_BACKGROUND = new java.util.HashSet<>(java.util.Arrays.asList(
            "code.install", "code.exec", "pkg.install", "pkg.uninstall",
            "net.egress", "adb.shell", "schedule.add",
            "vdisplay.session", "vdisplay.act"));

    /** 这个能力是否禁止在后台/无头会话里自动放行。 */
    public static boolean neverAuto(String capName) {
        return capName != null && NEVER_BACKGROUND.contains(capName);
    }

    public static String mode(Context c) {
        String m = Prefs.get(c).getString("perm_mode", MODE_NORMAL);
        if (MODE_APPROVE.equals(m) || MODE_AUTO.equals(m) || MODE_NORMAL.equals(m)) return m;
        return MODE_NORMAL;
    }

    public static void setMode(Context c, String m) {
        String v = (MODE_APPROVE.equals(m) || MODE_AUTO.equals(m)) ? m : MODE_NORMAL;
        Prefs.get(c).edit().putString("perm_mode", v).apply();
    }

    public static boolean autoMode(Context c) { return MODE_AUTO.equals(mode(c)); }

    /** 极危：自动模式下也照问。 */
    public static boolean extreme(String capName) { return ASK_EXTREME.contains(capName); }

    // ---------------- 资源级授权（范围 + 期限） ----------------
    //
    // "允许写文件"太粗：写 ./out/x.txt 和写 ~/.ssh/authorized_keys 不是一回事。
    // 所以授权带范围（目录 / 主机）和期限，过点自动失效。

    public static final String GRANTS = "perm_grants";

    /** 一次授权：哪个能力、管哪个范围、什么时候过期。 */
    public static org.json.JSONArray grants(Context c) {
        String raw = Prefs.get(c).getString(GRANTS, "");
        if (raw == null || raw.isEmpty()) return new org.json.JSONArray();
        try {
            org.json.JSONArray all = new org.json.JSONArray(raw);
            org.json.JSONArray live = new org.json.JSONArray();
            long now = System.currentTimeMillis();
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONObject g = all.optJSONObject(i);
                if (g != null && g.optLong("until", 0) > now) live.put(g);
            }
            return live;
        } catch (Throwable t) {
            return new org.json.JSONArray();
        }
    }

    public static void grant(Context c, String cap, String scope, int minutes) {
        grant(c, cap, scope, minutes, null);
    }

    /**
     * 同上，带会话 id：「本任务内都允许」只在本会话有效。
     * 旧调用方（不带 sid）写出的授权 sid 为空，仍按旧语义对所有会话生效。
     */
    public static void grant(Context c, String cap, String scope, int minutes, String sid) {
        org.json.JSONArray all = grants(c);
        try {
            org.json.JSONObject g = new org.json.JSONObject();
            g.put("cap", cap);
            g.put("scope", scope == null ? "" : scope);
            if (sid != null && !sid.isEmpty()) g.put("sid", sid);
            g.put("until", System.currentTimeMillis() + Math.max(1, minutes) * 60000L);
            all.put(g);
        } catch (Throwable ignored) {}
        Prefs.get(c).edit().putString(GRANTS, all.toString()).apply();
    }

    public static void clearGrants(Context c) {
        Prefs.get(c).edit().remove(GRANTS).apply();
    }

    /** 从目标里提取"范围"：文件取所在目录，网址取主机，虚拟屏取会话槽名，其余空（=能力级）。 */
    public static String scopeOf(String cap, String target) {
        if (target == null) return "";
        String t = target.trim();
        if (cap != null && cap.startsWith("fs.")) {
            int cut = Math.max(t.lastIndexOf('/'), t.lastIndexOf('\\'));
            return cut > 0 ? t.substring(0, cut) : t;
        }
        if (cap != null && cap.startsWith("net.")) {
            try {
                java.net.URL u = new java.net.URL(t.replaceFirst("^\\S+\\s+", ""));
                return u.getHost();
            } catch (Throwable e) {
                return t;
            }
        }
        if (cap != null && cap.startsWith("vdisplay.")) {
            // 槽名形如 work1；工具名兜底（vdisplay_open…）不是范围
            if (t.matches("[A-Za-z0-9_-]{1,24}") && !t.startsWith("vdisplay_")) return t;
            return "";
        }
        return "";
    }

    /** 这个动作是否落在已有授权里（旧签名：不区分会话）。 */
    public static boolean granted(Context c, String cap, String target) {
        return granted(c, cap, target, null);
    }

    /**
     * 这个动作是否落在已有授权里。
     *
     * 边界规则（以前是裸 startsWith，能绕过）：
     *   · fs.*  —— 授权目录本身或其子目录（/a/b 放行 /a/b/c，不放行 /a/bc）；
     *   · net.* —— 主机相同或是其子域（example.com 不放行 example.com.evil.tld）；
     *   · vdisplay.* —— 只认会话槽名完全相等，且不接受空范围（全局）授权；
     *   · 其余 —— 空范围 = 能力级授权（8 小时内该类操作不再问），有范围则按路径边界比。
     * 带 sid 的授权只对同一会话有效；sid 为空的是旧式授权，对所有会话有效。
     */
    public static boolean granted(Context c, String cap, String target, String sid) {
        if (c == null || cap == null) return false;
        String scope = scopeOf(cap, target);
        org.json.JSONArray all = grants(c);
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject g = all.optJSONObject(i);
            if (g == null || !cap.equals(g.optString("cap", ""))) continue;
            String gsid = g.optString("sid", "");
            if (sid != null && !sid.isEmpty() && !gsid.isEmpty() && !gsid.equals(sid)) continue;
            if (scopeCovers(cap, scope, g.optString("scope", ""))) return true;
        }
        return false;
    }

    /**
     * 纯函数：授权范围 gs 是否覆盖目标范围 scope（便于 JVM 单测，不碰 Context）。
     *   · vdisplay.* —— 只认非空且完全相等的会话槽名（不接受空范围 = 全局授权）；
     *   · 空 gs —— 能力级授权（8 小时内该类操作不再问）；但目标没有范围（scope 为空）时不匹配带范围的授权；
     *   · fs.* —— 目录本身或子目录（/a/b 放行 /a/b/c，不放行 /a/bc）；
     *   · net.* —— 主机相同或其子域（example.com 放行 a.example.com，不放行 example.com.evil.tld）；
     *   · 其他 —— 相等或按 / 的路径边界。
     */
    public static boolean scopeCovers(String cap, String scope, String gs) {
        if (cap == null) return false;
        String s = scope == null ? "" : scope.trim();
        String g = gs == null ? "" : gs.trim();
        if (cap.startsWith("vdisplay.")) {
            return !g.isEmpty() && !s.isEmpty() && s.equals(g);
        }
        if (g.isEmpty()) return true;
        if (s.isEmpty()) return false;
        if (cap.startsWith("fs.")) {
            String base = g.endsWith("/") ? g.substring(0, g.length() - 1) : g;
            return s.equals(base) || s.startsWith(base + "/");
        }
        if (cap.startsWith("net.")) {
            String a = s.toLowerCase(java.util.Locale.US), b = g.toLowerCase(java.util.Locale.US);
            return a.equals(b) || a.endsWith("." + b);
        }
        return s.equals(g) || s.startsWith(g + "/");
    }

    /** 给确认框用的人话描述。 */
    public static String describe(String capName) {
        Cap c = CAPS.get(capName);
        if (c == null) return capName;
        return c.desc;
    }

    /** 这个能力在当前模式下要不要问。 */
    public static boolean needsApproval(Context c, String capName) {
        if (c == null || capName == null) return false;
        String m = mode(c);
        if (MODE_APPROVE.equals(m)) return ASK_APPROVE.contains(capName);
        if (MODE_AUTO.equals(m)) return ASK_EXTREME.contains(capName);
        return ASK_NORMAL.contains(capName);
    }

    /** 档位是否可用。ADB 档在 P2 自举完成前恒为 false。 */
    public static boolean tierReady(Tier t, boolean rootOk, boolean a11yOk, boolean adbOk) {
        return tierReady(t, rootOk, a11yOk, adbOk, false);
    }

    /** 同上，带虚拟屏后端档（VD：内置 shell 已开且连上，或设备有 root）。 */
    public static boolean tierReady(Tier t, boolean rootOk, boolean a11yOk, boolean adbOk, boolean vdOk) {
        switch (t) {
            case APP:  return true;
            // shell（Shizuku）能兑现无障碍档位：uiautomator dump / input tap / screencap 都是 shell 命令。
            case A11Y: return a11yOk || adbOk;
            case ADB:  return adbOk;
            case ROOT: return rootOk;
            case VD:   return vdOk;
            default:   return false;
        }
    }

    /** 某能力此刻的策略。档位不可用 → DENY（而不是降级去猜）。 */
    public static Decision decide(String capName, boolean rootOk, boolean a11yOk, boolean adbOk) {
        return decide(capName, rootOk, a11yOk, adbOk, false);
    }

    public static Decision decide(String capName, boolean rootOk, boolean a11yOk, boolean adbOk, boolean vdOk) {
        Cap c = CAPS.get(capName);
        if (c == null) return Decision.DENY;
        boolean ready = tierReady(c.tier, rootOk, a11yOk, adbOk, vdOk)
                || (c.alt != null && tierReady(c.alt, rootOk, a11yOk, adbOk, vdOk));
        if (!ready) return Decision.DENY;
        return c.decision;
    }

    public static String summary(boolean rootOk, boolean a11yOk, boolean adbOk) {
        return summary(rootOk, a11yOk, adbOk, false);
    }

    public static String summary(boolean rootOk, boolean a11yOk, boolean adbOk, boolean vdOk) {
        StringBuilder sb = new StringBuilder();
        for (Cap c : CAPS.values()) {
            boolean ready = tierReady(c.tier, rootOk, a11yOk, adbOk, vdOk)
                    || (c.alt != null && tierReady(c.alt, rootOk, a11yOk, adbOk, vdOk));
            if (!ready) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(c.name);
        }
        return sb.toString();
    }

    // ---------------- 审计：append-only + hash 链 ----------------

    /** 每条记录以上一条的哈希做前缀，改一条就断链。手机被拿走也能看出有没有被动过。 */
    public static final class Audit {
        private static final String FILE = "audit.log";
        private static String lastHash = null;
        private static int cachedCount = -1;   // 每次 UI 刷新都全量读一遍太浪费，缓存住
        private static String cachedDir = null;

        public static synchronized void append(File dir, String cap, String actor, String detail) {
            try {
                File f = new File(dir, FILE);
                if (lastHash == null) lastHash = tailHash(f);
                long t = System.currentTimeMillis();
                String body = t + "\t" + cap + "\t" + actor + "\t" + oneLine(detail, 300);
                String h = sha256(lastHash + body);
                FileWriter w = new FileWriter(f, true);
                w.write(h + "\t" + body + "\n");
                w.close();
                lastHash = h;
                if (cachedCount >= 0) cachedCount++;
            } catch (Exception ignored) {}
        }

        public static synchronized int count(File dir) {
            if (cachedCount >= 0 && dir != null && dir.getAbsolutePath().equals(cachedDir)) return cachedCount;
            try {
                File f = new File(dir, FILE);
                if (!f.isFile()) return 0;
                int n = 0;
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
                while (r.readLine() != null) n++;
                r.close();
                cachedCount = n;
                cachedDir = dir == null ? null : dir.getAbsolutePath();
                return n;
            } catch (Exception e) { return -1; }
        }

        private static String tailHash(File f) {
            try {
                if (!f.isFile()) return "GENESIS";
                String last = null;
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
                String line;
                while ((line = r.readLine()) != null) if (!line.isEmpty()) last = line;
                r.close();
                if (last == null) return "GENESIS";
                int tab = last.indexOf('\t');
                return tab > 0 ? last.substring(0, tab) : "GENESIS";
            } catch (Exception e) { return "GENESIS"; }
        }

        private static String sha256(String s) {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] d = md.digest(s.getBytes("UTF-8"));
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format("%02x", b));
                return sb.toString();
            } catch (Exception e) { return "00000000"; }
        }

        private static String oneLine(String s, int max) {
            if (s == null) return "";
            String o = s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
            return o.length() > max ? o.substring(0, max) + "…" : o;
        }
    }
}

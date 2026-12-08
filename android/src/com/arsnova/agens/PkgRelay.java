package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 包：电脑协同（relay）。
 *
 * 手机通过一个公共消息中继指挥电脑上的 Agent 干活 —— 两端都只做出站连接，
 * 所以在家、在公司、在 4G 上都能用，不需要公网 IP、不需要 VPN。
 *
 * 中继只看到密文：配对时手机拿到 (中继地址, 频道, 32 字节密钥)，
 * 之后的每条消息都是 AES-256-GCM 密文，中继服务商读不了。
 *
 * 配对：在电脑上跑 arsnova-node.mjs，它打印一行 `arsnova://pair?…`，
 * 粘进 App（或写进文件让 pc_setup 读）。
 */
public final class PkgRelay {

    private PkgRelay() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("relay", "电脑协同");
        p.version = "1.0";
        p.label = "电脑协同";
        p.hint = "通过中继指挥电脑上的 Agent（端到端加密）";
        p.tools.add(new SetupTool());
        p.tools.add(new PingTool());
        p.tools.add(new RunTool());
        p.tools.add(new FilesTool());
        p.tools.add(new TaskTool());     // 长任务：派完就走，回头再问
        p.tools.add(new HandoffTool());  // 任务接力：HANDOFF.md
        p.tools.add(new GitTool());      // 共享工作区：git
        p.sections.add(new RelaySection());
        Kernel.register(p);

        // 配对过电脑的话，顶栏给一个小字：电脑名字。谁想看就连上去 ping 一下。
        String name = nameOf(Kernel.app());
        if (!name.isEmpty()) {
            Ext.status("relay:status", "relay", "电脑", name + " · 已配对");
        }
    }

    // ---------------- 配对信息 ----------------

    static String pairString(Context c) { return Prefs.get(c).getString("pc_pair", ""); }

    static String relayOf(Context c) { return field(pairString(c), "relay"); }
    static String channelOf(Context c) { return field(pairString(c), "ch"); }
    static String keyOf(Context c) { return field(pairString(c), "key"); }
    static String nameOf(Context c) { return field(pairString(c), "name"); }

    /** 从 arsnova://pair?... 里取一个参数（不引依赖，手解即可）。 */
    static String field(String pair, String key) {
        if (pair == null || pair.isEmpty()) return "";
        int q = pair.indexOf('?');
        if (q < 0) return "";
        for (String kv : pair.substring(q + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e <= 0) continue;
            if (!kv.substring(0, e).equals(key)) continue;
            try {
                return java.net.URLDecoder.decode(kv.substring(e + 1), "UTF-8");
            } catch (Throwable t) {
                return kv.substring(e + 1);
            }
        }
        return "";
    }

    // ---------------- 加密 ----------------

    static byte[] keyBytes(Context c) {
        String k = keyOf(c);
        if (k.isEmpty()) return null;
        try { return android.util.Base64.decode(k, android.util.Base64.DEFAULT); }
        catch (Throwable t) { return null; }
    }

    static String seal(Context c, JSONObject obj) throws Exception {
        byte[] key = keyBytes(c);
        if (key == null) throw new Exception("还没配对");
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        ci.updateAAD(channelOf(c).getBytes("UTF-8"));
        // 线格式必须和电脑端（Node）一致：iv(12) || tag(16) || 密文
        // Java 的 GCM doFinal 返回「密文 || tag」，所以要拆开重排 ——
        // 直接拼成 iv||密文||tag 会让对面解不开（实测踩过）。
        byte[] ctTag = ci.doFinal(obj.toString().getBytes("UTF-8"));
        int ctLen = ctTag.length - 16;
        byte[] out = new byte[12 + ctTag.length];
        System.arraycopy(iv, 0, out, 0, 12);
        System.arraycopy(ctTag, ctLen, out, 12, 16);     // tag 在前
        System.arraycopy(ctTag, 0, out, 28, ctLen);      // 密文在后
        return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP);
    }

    static JSONObject open(Context c, String b64) throws Exception {
        byte[] key = keyBytes(c);
        byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
        byte[] iv = new byte[12];
        System.arraycopy(raw, 0, iv, 0, 12);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        ci.updateAAD(channelOf(c).getBytes("UTF-8"));
        // 还原成 Java 期望的「密文 || tag」
        int ctLen = raw.length - 28;
        byte[] ctTag = new byte[ctLen + 16];
        System.arraycopy(raw, 28, ctTag, 0, ctLen);
        System.arraycopy(raw, 12, ctTag, ctLen, 16);
        byte[] pt = ci.doFinal(ctTag, 0, ctTag.length);
        return new JSONObject(new String(pt, "UTF-8"));
    }

    // ---------------- 收发 ----------------

    static String topic(Context c, String side) {
        String ch = channelOf(c);
        return ch.isEmpty() ? "" : "arsnova-" + ch + "-" + side;
    }

    static void publish(Context c, String topic, String body) throws Exception {
        Throwable last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(relayOf(c).replaceAll("/+$", "") + "/" + topic).openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("Content-Type", "text/plain");
                OutputStream os = conn.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.close();
                int code = conn.getResponseCode();
                if (code < 400) return;
                last = new Exception("中继拒绝：" + code);
                if (code == 429) Thread.sleep(3000L * (attempt + 1));
            } catch (Throwable t) {
                last = t;
            } finally {
                if (conn != null) conn.disconnect();
            }
            try { Thread.sleep(800L * (attempt + 1)); } catch (InterruptedException ignored) {}
        }
        throw last instanceof Exception ? (Exception) last : new Exception(String.valueOf(last));
    }

    /**
     * 看护一个长任务：每 20 秒问一次，跑完发通知。
     *
     * 用守护线程而不是定时任务：任务通常就在这一小时内结束，
     * 用完即走；进程被杀就自然放弃（任务本身在电脑上照跑，下次 pc_task 还能查）。
     */
    static void watchTask(android.content.Context app, final String taskId, final String label) {
        final android.content.Context c = app.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                long deadline = System.currentTimeMillis() + 60L * 60_000L;   // 最多看一小时
                while (System.currentTimeMillis() < deadline) {
                    try { Thread.sleep(20_000); } catch (InterruptedException e) { return; }
                    try {
                        JSONObject cmd = new JSONObject();
                        cmd.put("type", "task").put("taskId", taskId);
                        JSONObject res = send(c, cmd, 25);
                        if (!res.optBoolean("taskDone")) continue;
                        String text = res.optString("text", "");
                        String head = text.replace("\n", " ").trim();
                        if (head.length() > 90) head = head.substring(0, 90) + "…";
                        notifyDone(c, "电脑跑完了 · " + label, head);
                        return;
                    } catch (Throwable ignored) {
                        // 中继抖一下就跳过这一轮，下一轮再问
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** 直接发系统通知（不经过对话，回合结束也能响）。 */
    static void notifyDone(android.content.Context c, String title, String body) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    c.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String ch = "relay";
            int sdk = android.os.Build.VERSION.SDK_INT;
            if (sdk >= android.os.Build.VERSION_CODES.O) {
                nm.createNotificationChannel(new android.app.NotificationChannel(
                        ch, "电脑协同", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.app.Notification.Builder b = (sdk >= android.os.Build.VERSION_CODES.O)
                    ? new android.app.Notification.Builder(c, ch)
                    : new android.app.Notification.Builder(c);
            b.setContentTitle(title).setContentText(body)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setAutoCancel(true);
            nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        } catch (Throwable ignored) {}
    }

    /**
     * 配对：给配对码或整条配对串，存下并握手。同步，必须放后台线程。
     * @return 给用户看的一句话
     */
    public static String pairNow(Context c, String codeOrPair, String relay) {
        String pair = codeOrPair == null ? "" : codeOrPair.trim();
        if (pair.startsWith("arsnova://pair")) {
            // 二维码/深链可能被截断（缺 ch 或 key）：先验一下，别把半条串存进去
            if (field(pair, "ch").isEmpty() || field(pair, "key").isEmpty()) {
                return "配对串不完整（缺 ch 或 key），请重新扫一次";
            }
            Prefs.get(c).edit().putString("pc_pair", pair).apply();
        } else {
            String code = pair.toUpperCase(java.util.Locale.US);
            JSONObject got = fetchByCode(relay == null || relay.isEmpty() ? "https://ntfy.sh" : relay, code);
            if (got == null) return "没取到配对码 " + code + "（可能已过期，回电脑上看新的）";
            String r = got.optString("pair", "");
            if (!r.startsWith("arsnova://pair")) return "这个码的内容不对：已过期或被覆盖";
            Prefs.get(c).edit().putString("pc_pair", r).apply();
        }
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "ping");
            JSONObject res = send(c, cmd, 25);
            if (!res.optBoolean("ok")) return "存下了，但握手失败：" + res.optString("text");
            StringBuilder sb = new StringBuilder("已接入：").append(nameOf(c));
            org.json.JSONArray ags = res.optJSONArray("agents");
            if (ags != null && ags.length() > 0) {
                sb.append("\n可指挥：");
                for (int i = 0; i < ags.length(); i++) sb.append(i > 0 ? "、" : "").append(ags.optString(i));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "配对完成，但握手没通（网络或中继问题）";
        }
    }

    /** 电脑端怎么启动（给用户抄）。 */
    static final String PC_CMD = "node arsnova-node.mjs";

    /** 设置里的「电脑协同」一节。 */
    static final class RelaySection implements Kernel.SettingsSection {
        public String id() { return "relay"; }
        public String title() { return "电脑协同"; }
        public int order() { return 14; }

        public void fill(final Context c, android.widget.LinearLayout card, final Kernel.Rows r) {
            final String name = nameOf(c);
            final boolean paired = !pairString(c).isEmpty();

            if (paired) {
                r.row("已接入：" + name, "点这里测一下连接（可能要等几秒）", new android.view.View.OnClickListener() {
                    @Override public void onClick(final android.view.View v) {
                        ((SettingsActivity) c).toastPub("正在联系 " + name + "…");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String msg;
                                try {
                                    JSONObject cmd = new JSONObject();
                                    cmd.put("type", "ping");
                                    JSONObject res = send(c, cmd, 25);
                                    msg = res.optBoolean("ok") ? ("电脑在线：" + name) : ("没回应：" + res.optString("text"));
                                } catch (Throwable t) { msg = "没通：" + t; }
                                final String m = msg;
                                ((android.app.Activity) c).runOnUiThread(new Runnable() {
                                    @Override public void run() { ((SettingsActivity) c).toastPub(m); }
                                });
                            }
                        }).start();
                    }
                });
                r.row("解除配对", "删掉这台电脑的配对信息（电脑端不受影响）", new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        Prefs.get(c).edit().remove("pc_pair").apply();
                        ((android.app.Activity) c).recreate();
                    }
                });
            } else {
                java.util.List<Kernel.Field> fs = new java.util.ArrayList<>();
                fs.add(new Kernel.Field("code", "电脑上显示的 8 位配对码", "", false));
                r.form("输入配对码", "电脑上双击 ArsNovaBridge.exe，它会显示 8 位码和二维码 —— 也可以直接用相机扫那个码",
                        "配对", fs, new Kernel.OnFormSave() {
                            @Override public void save(java.util.Map<String, String> v) {
                                final String code = v.get("code") == null ? "" : v.get("code").trim();
                                if (code.isEmpty()) return;
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        final String msg = pairNow(c, code, null);
                                        ((android.app.Activity) c).runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                ((SettingsActivity) c).toastPub(msg);
                                                ((android.app.Activity) c).recreate();
                                            }
                                        });
                                    }
                                }).start();
                            }
                        });
            }

            r.row("电脑端要准备什么", "一个文件：ArsNovaBridge.exe，双击就行；也可以装 Node 后跑 " + PC_CMD,
                    new android.view.View.OnClickListener() {
                        @Override public void onClick(android.view.View v) {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    c.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("arsnova",
                                        "ArsNovaBridge.exe（双击运行）"));
                                ((SettingsActivity) c).toastPub("已复制提示。电脑上双击 exe 即可");
                            }
                        }
                    });
        }
    }

    /** 按配对码去中继上取回配对串（电脑端只挂 10 分钟）。 */
    static JSONObject fetchByCode(String relay, String code) {
        HttpURLConnection conn = null;
        try {
            String url = relay.replaceAll("/+$", "") + "/arsnova-pair-" + code + "/json?poll=1";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/x-ndjson");
            if (conn.getResponseCode() >= 400) return null;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            String best = null;
            for (String line : bo.toString("UTF-8").split("\n")) {
                if (line.trim().isEmpty()) continue;
                JSONObject m;
                try { m = new JSONObject(line); } catch (Throwable t) { continue; }
                if (!"message".equals(m.optString("event"))) continue;
                best = m.optString("message", "");
            }
            if (best == null || best.contains("expired")) return null;
            JSONObject out = new JSONObject();
            out.put("pair", best.trim());
            return out;
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String readFile(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    static String randomId() {
        byte[] b = new byte[8];
        new Random().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    /**
     * 发一条命令并等回复。中继是"存储转发"，弱网下手机断一会儿也能补上，
     * 所以这里只需要耐心轮询。
     */
    static JSONObject send(Context c, JSONObject cmd, int waitSeconds) throws Exception {
        String id = randomId();
        cmd.put("id", id);
        boolean hadPair = !pairString(c).isEmpty();
        if (!hadPair) throw new Exception("还没配对：先跑电脑端的 arsnova-node.mjs，把配对串给我（pc_setup）");

        String up = topic(c, "up"), down = topic(c, "down");
        long since = System.currentTimeMillis() / 1000 - 2;
        publish(c, up, seal(c, cmd));

        long deadline = System.currentTimeMillis() + waitSeconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(
                        relayOf(c).replaceAll("/+$", "") + "/" + down + "/json?poll=1&since=" + since).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("Accept", "application/x-ndjson");
                int code = conn.getResponseCode();
                if (code < 400) {
                    InputStream in = conn.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    for (String line : bo.toString("UTF-8").split("\n")) {
                        if (line.trim().isEmpty()) continue;
                        JSONObject m;
                        try { m = new JSONObject(line); } catch (Throwable t) { continue; }
                        if (!"message".equals(m.optString("event"))) continue;
                        long t = m.optLong("time", 0);
                        if (t > since) since = t;
                        JSONObject res;
                        try { res = open(c, m.optString("message", "")); } catch (Throwable tt) { continue; }
                        if (id.equals(res.optString("id"))) return res;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
        }
        JSONObject timeout = new JSONObject();
        try {
            timeout.put("id", id).put("ok", false)
                    .put("text", "电脑还没回（" + waitSeconds + " 秒）。任务可能还在跑，用 pc_run 的同一个 id 查不了 ——"
                            + "这一版不做续查，重新发一次即可。");
        } catch (Throwable ignored) {}
        return timeout;
    }

    // ---------------- 工具 ----------------

    static final class SetupTool extends Kernel.PkgTool {
        public String name() { return "pc_setup"; }
        public String capability() { return "net.fetch"; }
        public String description() {
            return "接入一台电脑：给它从 arsnova-node.mjs 打印出来的配对串（arsnova://pair?…）。"
                    + "可以给字符串，也可以给一个文件路径（里面就一行）。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"pair", "path", "code", "relay"},
                    new String[]{"string", "string", "string", "string"},
                    new String[]{"配对串本身",
                            "或者：写着一行配对串的文件路径",
                            "或者：电脑上显示的 8 位配对码（最简单）",
                            "配合 code 用，默认 https://ntfy.sh"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            Context c = ctx.app();
            String pair = a.optString("pair", "").trim();
            String path = a.optString("path", "").trim();
            String code = a.optString("code", "").trim().toUpperCase(java.util.Locale.US);
            if (pair.isEmpty() && !code.isEmpty()) {
                // 配对码：电脑把那串东西短时间挂在 arsnova-pair-<码> 上
                JSONObject got = fetchByCode(a.optString("relay", "https://ntfy.sh"), code);
                if (got == null) return "没取到配对码 " + code + "（可能已过期，回电脑上看新的）";
                String r = got.optString("pair", "");
                if (!r.startsWith("arsnova://pair")) return "这个码的内容不对：已过期或被覆盖";
                pair = r;
            }
            if (pair.isEmpty() && !path.isEmpty()) {
                File f = new File(path);
                if (!f.isAbsolute()) f = new File(ctx.workspace(), path);
                if (!f.isFile()) return "错误：找不到 " + f.getAbsolutePath();
                pair = readFile(f).trim();
            }
            if (!pair.startsWith("arsnova://pair")) return "错误：不是配对串（应以 arsnova://pair 开头）";
            if (field(pair, "ch").isEmpty() || field(pair, "key").isEmpty()) return "错误：配对串缺 ch 或 key";

            Prefs.get(c).edit().putString("pc_pair", pair).apply();
            JSONObject cmd = new JSONObject();
            cmd.put("type", "ping");
            JSONObject res = send(c, cmd, 25);
            if (!res.optBoolean("ok")) return "存下了，但握手失败：" + res.optString("text");
            StringBuilder sb = new StringBuilder();
            sb.append("已接入：").append(field(pair, "name")).append("\n");
            sb.append("可指挥的 Agent：");
            org.json.JSONArray ags = res.optJSONArray("agents");
            if (ags == null || ags.length() == 0) sb.append("（这台电脑上一个都没找到）");
            else for (int i = 0; i < ags.length(); i++) sb.append(i > 0 ? "、" : "").append(ags.optString(i));
            return sb.toString();
        }
    }

    static final class PingTool extends Kernel.PkgTool {
        public String name() { return "pc_ping"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "看看那台电脑还在不在、能指挥哪些 Agent。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(new JSONObject(), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "ping");
            JSONObject res = send(ctx.app(), cmd, 20);
            if (!res.optBoolean("ok")) return "没通：" + res.optString("text");
            StringBuilder sb = new StringBuilder("电脑在线：" + res.optString("name") + "\n可指挥：");
            org.json.JSONArray ags = res.optJSONArray("agents");
            if (ags == null || ags.length() == 0) sb.append("（无）");
            else for (int i = 0; i < ags.length(); i++) sb.append(i > 0 ? "、" : "").append(ags.optString(i));
            return sb.toString();
        }
    }

    /**
     * 指挥电脑干活。三选一：
     *   agent=claude prompt="…"   → 让电脑上的 Claude Code 干
     *   cmd="npm test"            → 在电脑上跑一条命令（受白名单约束）
     */
    static final class RunTool extends Kernel.PkgTool {
        public String name() { return "pc_run"; }
        public String capability() { return "net.fetch"; }
        public String description() {
            return "指挥电脑干活：让电脑上的某个 Agent 跑一件事（agent + prompt），"
                    + "或在电脑上执行一条命令（cmd，受白名单约束）。等结果返回，默认最多等 120 秒。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"agent", "prompt", "cmd", "cwd", "wait"},
                    new String[]{"string", "string", "string", "string", "integer"},
                    new String[]{"Agent 名（claude / codex / …，见 pc_ping）",
                            "交给 Agent 的任务",
                            "要执行的命令（与 agent 二选一）",
                            "在电脑的哪个目录执行（相对用户主目录或绝对路径）",
                            "最多等几秒，默认 120"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            String agent = a.optString("agent", "").trim();
            String sh = a.optString("cmd", "").trim();
            String prompt = a.optString("prompt", "");
            String cwd = a.optString("cwd", "");
            boolean async = a.optInt("wait", 120) <= 0;
            if (!agent.isEmpty()) {
                cmd.put("type", async ? "agent_async" : "agent").put("agent", agent).put("prompt", prompt);
                if (async) {
                    cmd.put("wait", 0);
                }
            } else if (!sh.isEmpty()) {
                cmd.put("type", "sh").put("cmd", sh);
            } else {
                return "错误：给 agent+prompt 或 cmd 之一";
            }
            if (!cwd.isEmpty()) cmd.put("cwd", cwd);
            int wait = async ? 15 : Math.max(10, Math.min(300, a.optInt("wait", 120)));
            JSONObject res = send(ctx.app(), cmd, wait);
            String text = res.optString("text", "");
            if (!res.optBoolean("ok")) return "电脑那边没成功：\n" + text;
            if (async) {
                // 派完就走：挂一个看护线程，跑完发一条系统通知。
                // 之前只有 pc_task 能查，人得自己回来问 —— 二十多分钟的任务很容易忘了看。
                String tid = res.optString("taskId", "");
                if (tid.isEmpty()) {
                    // 老版本电脑端不回 taskId，从文案里捞
                    int at = text.indexOf("任务 ");
                    if (at >= 0) tid = text.substring(at + 3).replaceAll("[^0-9a-fA-F].*$", "");
                }
                if (!tid.isEmpty()) watchTask(ctx.app(), tid, agent.isEmpty() ? "命令" : agent);
            }
            return text.isEmpty() ? "(电脑没有输出)" : text;
        }
    }

    /** 长任务：派完就走，回头用 pc_task 问结果。 */
    static final class TaskTool extends Kernel.PkgTool {
        public String name() { return "pc_task"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "查一个派给电脑的长任务现在的状态和输出。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"}, new String[]{"任务 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "task").put("taskId", a.optString("id", ""));
            JSONObject res = send(ctx.app(), cmd, 30);
            return res.optBoolean("ok") ? res.optString("text") : "失败：" + res.optString("text");
        }
    }

    /** 任务接力：读写共享工作区里的 HANDOFF.md。 */
    static final class HandoffTool extends Kernel.PkgTool {
        public String name() { return "pc_handoff"; }
        public String capability() { return "net.fetch"; }
        public String description() {
            return "任务接力：读或写电脑上工作区的 HANDOFF.md。"
                    + "电脑端起 Agent 时会自动把它拼在提示词前面，所以接谁的活不用人复述。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"op", "content", "cwd"}, new String[]{"string", "string", "string"},
                    new String[]{"read / write", "write 时的正文", "电脑上的工作区目录"}),
                    new String[]{"op"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "handoff").put("op", a.optString("op", "read"));
            if (a.has("content")) cmd.put("content", a.optString("content", ""));
            if (a.has("cwd")) cmd.put("cwd", a.optString("cwd", ""));
            JSONObject res = send(ctx.app(), cmd, 45);
            return res.optBoolean("ok") ? res.optString("text") : "失败：" + res.optString("text");
        }
    }

    /** 共享工作区：git。 */
    static final class GitTool extends Kernel.PkgTool {
        public String name() { return "pc_git"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "在电脑的工作区里跑 git：status / diff / log / commit / push / pull。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"op", "cwd", "message"}, new String[]{"string", "string", "string"},
                    new String[]{"status / diff / log / commit / push / pull", "电脑上的仓库目录", "commit 时的说明"}),
                    new String[]{"op"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "git").put("op", a.optString("op", "status"));
            if (a.has("cwd")) cmd.put("cwd", a.optString("cwd", ""));
            if (a.has("message")) cmd.put("message", a.optString("message", ""));
            JSONObject res = send(ctx.app(), cmd, 120);
            return res.optBoolean("ok") ? res.optString("text") : "失败：" + res.optString("text");
        }
    }

    static final class FilesTool extends Kernel.PkgTool {
        public String name() { return "pc_files"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "读写电脑上的文件：列目录 / 读 / 写。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"op", "path", "content"}, new String[]{"string", "string", "string"},
                    new String[]{"list / read / write", "电脑上的路径", "write 时的内容"}),
                    new String[]{"op", "path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            JSONObject cmd = new JSONObject();
            cmd.put("type", "files").put("op", a.optString("op", "list")).put("path", a.optString("path", ""));
            if (a.has("content")) cmd.put("content", a.optString("content", ""));
            JSONObject res = send(ctx.app(), cmd, 60);
            return res.optBoolean("ok") ? res.optString("text") : "失败：" + res.optString("text");
        }
    }
}

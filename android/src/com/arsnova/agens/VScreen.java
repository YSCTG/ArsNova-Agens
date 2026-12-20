package com.arsnova.agens;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 后台虚拟屏的宿主原语（系统能力层，**不含任何工具定义 / 策略 / 提示词**）。
 *
 * 它只做三件事：
 *   1. 能力探测：{@link #probe} 看当前设备/权限/后端能不能用虚拟屏；
 *   2. 把打进 APK 的特权 helper（assets/vscreen/helper.dex）暂存到 /data/local/tmp，
 *      用内置 ADB shell(uid 2000) 或 root 拉起 app_process 进程；
 *   3. 通过 127.0.0.1 + 随机 token 的本地 socket 给它发白名单命令（open / launch /
 *      input / capture / close / list / ping）。
 *
 * 为什么不把工具放宿主：项目硬约束是"一切皆插件"——工具、后端选择、flag 阶梯、会话槽位、
 * 设置节、提示词全部在独立 dex 包 PkgVScreen（vdisplay.dex）里；宿主只留这一个原语。
 * 包被关掉 / 用户关掉内置 shell 且无 root 时，这里什么都不启动。
 */
public final class VScreen {

    private VScreen() {}

    /** 打进 APK 的特权 helper（app_process 里跑的 dex，零宿主依赖）。 */
    public static final String ASSET = "vscreen/helper.dex";

    private static final Object LOCK = new Object();
    private static Socket sock;
    private static BufferedReader in;
    private static BufferedWriter out;
    private static String token;
    private static int port;
    private static String mode;      // "shell" | "root"

    /** backendReady 的缓存：避免每次建工具清单都去 spawn adb。 */
    private static long adbCheckedAt = 0;
    private static boolean adbCached = false;

    private static boolean aliveLocked() {
        return sock != null && sock.isConnected() && !sock.isClosed();
    }

    public static boolean alive() {
        synchronized (LOCK) { return aliveLocked(); }
    }

    public static String mode() {
        synchronized (LOCK) { return aliveLocked() ? mode : ""; }
    }

    /**
     * 现在还"可能"有虚拟屏后端吗？——给 Policy 的 Tier.VD 做就绪判定（工具清单门禁）。
     * 便宜：只读 prefs 提示 + 最多每 15 秒查一次 adb。
     * 语义：已经开着的 helper 算；或者用户**已经**打开内置 shell 且能连上 adb，或者设备有 root。
     * 不自动开 adb、不自动提权。
     */
    public static boolean backendReady(Context c) {
        if (c == null) return false;
        synchronized (LOCK) { if (aliveLocked()) return true; }
        try {
            if (adbOk(c)) return true;
            if (Prefs.get(c).getBoolean("root_hint", false)) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * 内置 shell 是否可用（带 15 秒缓存）。
     * 先便宜地看 adb devices；如果上次连上过（adb_last_ok）但现在是空的 ——
     * app 重启 / 被系统回收后内置 adb server 丢了设备连接 —— 就顺手自愈重连一次，
     * 不然 vdisplay_* 工具会一直从清单里消失，直到有人手动再 connect。
     */
    private static boolean adbOk(Context c) {
        if (!(AdbCli.enabled(c) && AdbCli.installed(c))) return false;
        long now = SystemClock.elapsedRealtime();
        if (now - adbCheckedAt > 15000 || adbCheckedAt == 0) {
            adbCheckedAt = now;
            adbCached = AdbCli.connected(c);
            if (!adbCached && Prefs.get(c).getBoolean("adb_last_ok", false)) {
                adbCached = !AdbCli.ensureConnected(c).isEmpty();
                if (adbCached) android.util.Log.i("ARN", "虚拟屏后端：内置 adb 已自动重连");
            }
        }
        return adbCached;
    }

    /** 探测 JSON：给 vdisplay_caps 工具与设置节用。会做几次真实探测（adb devices / su -c id）。 */
    public static JSONObject probe(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("device", Build.MANUFACTURER + " " + Build.MODEL);
            o.put("a11y", UiAgentService.isReady());
            o.put("a11yCrossDisplay", Build.VERSION.SDK_INT >= 30);
            boolean adbInstalled = false, adbEnabled = false, adbConnected = false;
            try {
                adbInstalled = AdbCli.installed(c);
                adbEnabled = AdbCli.enabled(c);
                adbConnected = adbInstalled && adbEnabled && adbOk(c);
            } catch (Throwable ignored) {}
            o.put("adbInstalled", adbInstalled);
            o.put("adbEnabled", adbEnabled);
            o.put("adbConnected", adbConnected);
            boolean root = false;
            try { root = Shell.hasRoot(); } catch (Throwable ignored) {}
            o.put("root", root);
            boolean helper = helperBytes(c) != null;
            o.put("helperAsset", helper);
            o.put("helperRunning", alive());
            String m = alive() ? mode : (adbConnected ? "shell" : (root ? "root" : ""));
            o.put("backend", m);
            o.put("ready", !m.isEmpty());
        } catch (Throwable ignored) {}
        return o;
    }

    // ---------------------------------------------------------------- 启停

    /**
     * 确保 helper 在跑。返回空串 = 成功；否则是给模型/用户看的原因。
     */
    public static String ensureHelper(Context c) {
        synchronized (LOCK) {
            if (aliveLocked()) return "";
            if (c == null) return "没有 Context";
            boolean useShell = false;
            try { useShell = AdbCli.enabled(c) && AdbCli.installed(c); } catch (Throwable ignored) {}
            String why = "";
            if (useShell) {
                String r = start(c, true);
                if (r.isEmpty()) return "";
                why = "内置 shell 启动 helper 失败：" + r;
            }
            boolean root = false;
            try { root = Shell.hasRoot(); } catch (Throwable ignored) {}
            if (root) {
                String r = start(c, false);
                if (r.isEmpty()) return "";
                why = (why.isEmpty() ? "" : why + "；") + "root 启动 helper 失败：" + r;
            } else {
                why = why.isEmpty()
                        ? "没有可用的虚拟屏后端：先在 设置 → Android shell 打开并连上（或设备已 root）"
                        : why + "；设备也没有 root";
            }
            return why;
        }
    }

    /** 走 shell 或 root 把 helper 拉起来，并等到 ping 通。返回空串=成功。 */
    private static String start(Context c, boolean viaShell) {
        byte[] dex = helperBytes(c);
        if (dex == null) return "APK 里没有 " + ASSET + "（这个构建没打 helper）";
        // 暂存到共享存储（shell 能读；应用私有目录 shell 读不到）
        String staged;
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), "ArsNovaAgens/.vscreen");
            if (!dir.isDirectory() && !dir.mkdirs()) return "建不了暂存目录 " + dir;
            File f = new File(dir, "helper.dex");
            try (FileOutputStream fo = new FileOutputStream(f)) { fo.write(dex); }
            staged = f.getAbsolutePath();
        } catch (Throwable t) {
            return "helper 暂存失败：" + t;
        }
        String remoteDir = "/data/local/tmp/arsnova/vscreen";
        String remote = remoteDir + "/helper.dex";
        String tk = randomHex(16);
        int pt = pickPort();
        if (pt <= 0) return "找不到空闲的本地端口";
        // 暂存在 /sdcard（任何有存储权限的 App 都能写）。所以 cp 之后必须校验 sha256 再执行，
        // 被换过的 dex 一律拒起 —— 不能让它以 shell(uid 2000) 身份跑起来。
        final String want = sha256Hex(dex);
        String cmd = "mkdir -p " + remoteDir
                + "; cp '" + staged + "' '" + remote + "'"
                + "; H=$(sha256sum '" + remote + "' 2>/dev/null | cut -d' ' -f1)"
                + "; if [ -z \"$H\" ]; then echo NOSHA; elif [ \"$H\" != \"" + want + "\" ]; then echo BADHASH:$H; else "
                + "chmod 644 '" + remote + "'"
                + "; CLASSPATH='" + remote + "' /system/bin/app_process /system/bin com.arsnova.agens.vshelper.Main "
                + tk + " " + pt + " >/dev/null 2>&1 < /dev/null &"
                + " echo started; fi";
        String outText;
        if (viaShell) {
            outText = AdbCli.shell(c, cmd, 15000);
            if (outText == null || outText.startsWith("错误：")) return outText == null ? "adb shell 无输出" : outText;
        } else {
            Shell.Res r = Shell.runRoot(cmd, 15000);
            outText = r == null ? "" : (r.out == null ? "" : r.out);
        }
        if (outText.contains("BADHASH")) {
            android.util.Log.w("ARNSEC", "helper.dex sha256 不符，拒绝启动：" + trim(outText, 80));
            return "helper.dex 校验失败（暂存文件被改过，或拷贝不完整）";
        }
        if (outText.contains("NOSHA")) return "设备上没有 sha256sum，无法校验 helper.dex";
        if (!outText.contains("started")) return "helper 启动命令没有返回 started：" + trim(outText, 120);
        // 等 helper 监听上（最多 ~6 秒）
        long t0 = SystemClock.uptimeMillis();
        Throwable last = null;
        while (SystemClock.uptimeMillis() - t0 < 6000) {
            try {
                Socket s = new Socket();
                s.connect(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), pt), 400);
                s.setSoTimeout(5000);
                BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), "UTF-8"));
                JSONObject ping = new JSONObject();
                ping.put("token", tk);
                ping.put("cmd", "ping");
                bw.write(ping.toString());
                bw.write('\n');
                bw.flush();
                String line = br.readLine();
                if (line != null && new JSONObject(line).optBoolean("ok", false)) {
                    sock = s; in = br; out = bw; token = tk; port = pt; mode = viaShell ? "shell" : "root";
                    return "";
                }
                try { s.close(); } catch (Throwable ignored) {}
            } catch (Throwable t) { last = t; }
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
        }
        return "等了 6 秒没连上 helper" + (last == null ? "" : "（" + last.getMessage() + "）")
                + (outText == null || outText.trim().isEmpty() ? "" : " 启动输出：" + trim(outText, 160));
    }

    /**
     * 每条命令的读超时。helper 里 am start / input / move / inspect 都是同步 exec（各自 8–15 秒超时），
     * 以前 socket 固定 5 秒读超时：一条慢命令还没回话就先超时，之后读到的下一条响应会错位到上一条请求上。
     */
    private static int timeoutFor(String cmd) {
        if ("launch".equals(cmd) || "move".equals(cmd) || "input".equals(cmd) || "inspect".equals(cmd)) return 30000;
        if ("open".equals(cmd)) return 20000;
        if ("capture".equals(cmd)) return 15000;
        return 10000;
    }

    /** 上一次失败是不是「helper 丢了」（断连/超时/读写失败）—— 插件据此清掉本地会话表。 */
    private static volatile boolean sessionLost = false;

    public static boolean takeSessionLoss() {
        synchronized (LOCK) {
            boolean v = sessionLost;
            sessionLost = false;
            return v;
        }
    }

    /** 发一条命令并读回一行 JSON。调用方先 ensureHelper。 */
    public static JSONObject call(Context c, JSONObject req) throws Exception {
        synchronized (LOCK) {
            if (!aliveLocked()) throw new IllegalStateException("虚拟屏 helper 没在跑（先 vdisplay_open）");
            String cmd = req.optString("cmd", "");
            int to = timeoutFor(cmd);
            req.put("token", token);
            String line;
            try {
                sock.setSoTimeout(to);
                out.write(req.toString());
                out.write('\n');
                out.flush();
                line = in.readLine();
            } catch (java.net.SocketTimeoutException te) {
                sessionLost = true;
                closeSocketLocked();
                throw new IllegalStateException("虚拟屏 helper 响应超时（" + (to / 1000) + " 秒没回话），会话已失效；请重新 vdisplay_open");
            } catch (java.io.IOException ioe) {
                sessionLost = true;
                closeSocketLocked();
                throw new IllegalStateException("虚拟屏 helper 连接断了（" + ioe.getMessage() + "），请重新 vdisplay_open");
            }
            if (line == null) {
                sessionLost = true;
                closeSocketLocked();
                throw new IllegalStateException("虚拟屏 helper 断开了（进程被系统杀了？重新 vdisplay_open）");
            }
            return new JSONObject(line);
        }
    }

    /** 停掉 helper（断开 socket → helper 自毁并释放虚拟屏）。 */
    public static void stop(Context c) {
        synchronized (LOCK) {
            try {
                if (aliveLocked()) {
                    JSONObject q = new JSONObject();
                    q.put("token", token);
                    q.put("cmd", "exit");
                    out.write(q.toString());
                    out.write('\n');
                    out.flush();
                }
            } catch (Throwable ignored) {}
            closeSocketLocked();
        }
    }

    private static void closeSocketLocked() {
        try { if (sock != null) sock.close(); } catch (Throwable ignored) {}
        sock = null; in = null; out = null; token = null; port = 0; mode = null;
    }

    // ---------------------------------------------------------------- 小工具

    private static byte[] helperBytes(Context c) {
        try (InputStream is = c.getAssets().open(ASSET)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 字节的 SHA-256 十六进制（小写）。给 helper 校验用。 */
    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String randomHex(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static int pickPort() {
        try (java.net.ServerSocket ss = new java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return ss.getLocalPort();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String trim(String s, int n) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() > n ? t.substring(0, n) + "…" : t;
    }
}
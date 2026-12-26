package com.arsnova.agens.vshelper;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Constructor;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台虚拟屏的 helper：以 shell(uid 2000) 或 root 身份跑在 app_process 里的特权进程。
 *
 * 为什么需要它：普通 App 建的虚拟屏是 untrusted 的，系统拒绝把别的 App 的 Activity 放上去；
 * 只有 shell/root 能用 TRUSTED 公有虚拟屏（Android 13+）、am start --display、input -d。
 *
 * 它只做白名单原语（open / launch / input / capture / close / list / ping），
 * 不提供任意 shell；只绑 127.0.0.1 + 128-bit 随机 token；宿主断连或 45 秒没有有效命令就自毁，
 * 并把虚拟屏释放掉（否则会留下一个没有主的屏）。
 *
 * 由 build-apk.ps1 编成 assets/vscreen/helper.dex —— 零宿主依赖（app_process 里没有宿主的类）。
 */
public final class Main {

    // 隐藏 flag（不在公开 SDK 里；数值来自 AOSP DisplayManager.java）
    private static final int F_PUBLIC = 1 << 0;
    private static final int F_OWN_CONTENT_ONLY = 1 << 3;
    private static final int F_SUPPORTS_TOUCH = 1 << 6;
    private static final int F_ROTATES_WITH_CONTENT = 1 << 7;
    private static final int F_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int F_TRUSTED = 1 << 10;
    private static final int F_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int F_ALWAYS_UNLOCKED = 1 << 12;
    private static final int F_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int F_OWN_FOCUS = 1 << 14;
    private static final int F_STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    private static final long IDLE_MS = 45_000;

    private static String token = "";
    private static Context ctx;
    private static DisplayManager dm;
    private static Handler frameHandler;
    private static final Map<Integer, Session> SESSIONS = new HashMap<>();
    private static volatile long lastValidAt = SystemClock.uptimeMillis();
    private static volatile boolean stop = false;
    /** 宿主连着的时候不按空闲超时退（模型可能想很久）；只有"等宿主来连"或"宿主断连"才自毁。 */
    private static volatile boolean clientConnected = false;

    private Main() {}

    static final class Session {
        final int displayId, width, height, density, flags;
        final VirtualDisplay vd;
        final ImageReader reader;
        final Object lock = new Object();
        Image held;

        Session(int id, int w, int h, int d, int fl, VirtualDisplay vd, ImageReader r) {
            this.displayId = id; this.width = w; this.height = h; this.density = d;
            this.flags = fl; this.vd = vd; this.reader = r;
        }

        void onImage(Image img) {
            Image old;
            synchronized (lock) { old = held; held = img; }
            if (old != null) { try { old.close(); } catch (Throwable ignored) {} }
        }

        void close() {
            synchronized (lock) {
                if (held != null) { try { held.close(); } catch (Throwable ignored) {} held = null; }
            }
            try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
            try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        }
    }

    // ---------------------------------------------------------------- 入口

    public static void main(String[] args) {
        try {
            token = args.length > 0 ? args[0] : "";
            int port = args.length > 1 ? Integer.parseInt(args[1]) : 0;
            if (token.isEmpty() || port <= 0) {
                System.err.println("usage: Main <token> <port>");
                System.exit(2);
                return;
            }
            init();
            HandlerThread ht = new HandlerThread("vs-frames");
            ht.start();
            frameHandler = new Handler(ht.getLooper());
            lastValidAt = SystemClock.uptimeMillis();

            Thread guard = new Thread(new Runnable() {
                public void run() {
                    while (!stop) {
                        try { Thread.sleep(2000); } catch (InterruptedException e) { break; }
                        if (!clientConnected && SystemClock.uptimeMillis() - lastValidAt > IDLE_MS) {
                            System.err.println("idle timeout");
                            shutdown();
                        }
                    }
                }
            }, "vs-guard");
            guard.setDaemon(true);
            guard.start();

            ServerSocket ss = new ServerSocket(port, 2, InetAddress.getByName("127.0.0.1"));
            while (!stop) {
                Socket s;
                try { s = ss.accept(); } catch (Throwable t) { break; }
                serve(s);
            }
        } catch (Throwable t) {
            try { t.printStackTrace(); } catch (Throwable ignored) {}
            shutdown();
        }
    }

    private static void init() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        Context sys = (Context) at.getMethod("getSystemContext").invoke(thread);
        Context use = sys;
        if (android.os.Process.myUid() == 2000) {
            // DisplayManagerService 按「包名 ↔ binder uid」校验：shell uid 要配 com.android.shell 的 Context
            try { use = sys.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY); }
            catch (Throwable t) { use = sys; }
        }
        ctx = use;
        Constructor<DisplayManager> c = DisplayManager.class.getDeclaredConstructor(Context.class);
        c.setAccessible(true);
        dm = c.newInstance(ctx);
    }

    // ---------------------------------------------------------------- 连接

    private static void serve(Socket s) throws Exception {
        // 2026-12-27（Low）：以前一 accept 就置 clientConnected=true 且单线程阻塞 serve、断开就 shutdown ——
        // 任意本地 App 连上来不说话就能阻止 45s 空闲自毁，或连一下就触发 shutdown 饿死宿主。
        // 现在：未带正确 token 的连接最多占 5 秒、3 次错误即断、不触发 shutdown；只有认证过的宿主断开才 shutdown。
        boolean wasClient = false;
        try {
            try { s.setSoTimeout(5000); } catch (Throwable ignored) {}
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), "UTF-8"));
            String line;
            int bad = 0;
            while (!stop && (line = in.readLine()) != null) {
                boolean ok;
                try { ok = token.equals(new JSONObject(line).optString("token", "")); } catch (Throwable t) { ok = false; }
                if (!ok) {
                    out.write(err("token").toString());
                    out.write('\n');
                    out.flush();
                    if (++bad >= 3) break;
                    continue;
                }
                if (!clientConnected) {
                    clientConnected = true;
                    wasClient = true;
                    try { s.setSoTimeout(0); } catch (Throwable ignored) {}
                }
                String resp = handle(line);
                out.write(resp);
                out.write('\n');
                out.flush();
            }
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) {}
            if (wasClient) {
                clientConnected = false;
                // 认证过的宿主断开 = 宿主没了/关了：把屏释放掉再退出
                shutdown();
            }
        }
    }

    private static String handle(String line) {
        try {
            JSONObject req = new JSONObject(line);
            if (!token.equals(req.optString("token", ""))) {
                return err("token").toString();
            }
            lastValidAt = SystemClock.uptimeMillis();
            String cmd = req.optString("cmd", "");
            if ("ping".equals(cmd)) {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("uid", android.os.Process.myUid());
                r.put("sdk", Build.VERSION.SDK_INT);
                r.put("model", Build.MODEL);
                return r.toString();
            }
            if ("open".equals(cmd)) return openDisplay(req).toString();
            if ("launch".equals(cmd)) return launch(req).toString();
            if ("input".equals(cmd)) return input(req).toString();
            if ("capture".equals(cmd)) return capture(req).toString();
            if ("close".equals(cmd)) return close(req).toString();
            if ("list".equals(cmd)) return list().toString();
            if ("inspect".equals(cmd)) return inspect(req).toString();
            if ("move".equals(cmd)) return move(req).toString();
            if ("exit".equals(cmd)) { shutdown(); return ok().toString(); }
            return err("不认识的命令：" + cmd).toString();
        } catch (Throwable t) {
            return err(String.valueOf(t)).toString();
        }
    }

    private static JSONObject ok() {
        try { JSONObject o = new JSONObject(); o.put("ok", true); return o; } catch (Throwable t) { return new JSONObject(); }
    }

    private static JSONObject err(String msg) {
        try { JSONObject o = new JSONObject(); o.put("ok", false); o.put("error", msg); return o; } catch (Throwable t) { return new JSONObject(); }
    }

    private static void shutdown() {
        if (stop) return;
        stop = true;
        try {
            synchronized (SESSIONS) {
                for (Session s : SESSIONS.values()) { try { s.close(); } catch (Throwable ignored) {} }
                SESSIONS.clear();
            }
            if (frameHandler != null) {
                try { frameHandler.getLooper().quitSafely(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        System.exit(0);
    }

    // ---------------------------------------------------------------- 命令

    private static JSONObject openDisplay(JSONObject req) throws Exception {
        int w = req.optInt("width", 720), h = req.optInt("height", 1280), dpi = req.optInt("density", 320);
        if (w < 200 || h < 200 || w > 2400 || h > 4000 || dpi < 120 || dpi > 640) return err("尺寸/密度不合法");
        int sdk = Build.VERSION.SDK_INT;
        int base = F_PUBLIC | F_OWN_CONTENT_ONLY | F_SUPPORTS_TOUCH | F_ROTATES_WITH_CONTENT | F_DESTROY_CONTENT_ON_REMOVAL;
        List<Integer> ladder = new ArrayList<>();
        if (sdk >= 34) ladder.add(base | F_TRUSTED | F_OWN_DISPLAY_GROUP | F_ALWAYS_UNLOCKED | F_TOUCH_FEEDBACK_DISABLED | F_OWN_FOCUS | F_STEAL_TOP_FOCUS_DISABLED);
        if (sdk >= 33) ladder.add(base | F_TRUSTED | F_OWN_DISPLAY_GROUP | F_ALWAYS_UNLOCKED | F_TOUCH_FEEDBACK_DISABLED);
        if (sdk >= 31) ladder.add(base | F_OWN_DISPLAY_GROUP);
        ladder.add(base);
        // 去重（低版本上多条可能相同）
        List<Integer> tries = new ArrayList<>();
        for (int f : ladder) if (!tries.contains(f)) tries.add(f);

        String lastMsg = "";
        for (int flags : tries) {
            ImageReader reader = null;
            VirtualDisplay vd = null;
            try {
                final ImageReader r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
                reader = r;
                final Session[] holder = new Session[1];
                r.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                    @Override public void onImageAvailable(ImageReader rr) {
                        Image img = null;
                        try { img = rr.acquireLatestImage(); } catch (Throwable ignored) {}
                        if (img == null) return;
                        Session s = holder[0];
                        if (s == null) { try { img.close(); } catch (Throwable ignored) {} return; }
                        s.onImage(img);
                    }
                }, frameHandler);
                vd = dm.createVirtualDisplay("arsnova-vdisplay", w, h, dpi, r.getSurface(), flags);
                if (vd == null) throw new IllegalStateException("createVirtualDisplay 返回 null");
                int id = vd.getDisplay().getDisplayId();
                if (id <= 0) throw new IllegalStateException("displayId=" + id);
                Session s = new Session(id, w, h, dpi, flags, vd, r);
                holder[0] = s;
                synchronized (SESSIONS) { SESSIONS.put(id, s); }
                JSONObject o = ok();
                o.put("displayId", id);
                o.put("flags", flags);
                o.put("trusted", (flags & F_TRUSTED) != 0);
                o.put("ownFocus", (flags & F_OWN_FOCUS) != 0);
                o.put("width", w);
                o.put("height", h);
                o.put("density", dpi);
                o.put("sdk", sdk);
                return o;
            } catch (Throwable t) {
                lastMsg = String.valueOf(t);
                try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
                try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
            }
        }
        return err("建虚拟屏失败：" + lastMsg);
    }

    private static JSONObject launch(JSONObject req) throws Exception {
        int displayId = req.optInt("displayId", -1);
        String component = req.optString("component", "").trim();
        if (displayId < 0 || component.isEmpty()) return err("参数缺 displayId / component");
        if (!component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")) return err("component 格式不对（要 pkg/.Activity）");
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/am");
        cmd.add("start");
        cmd.add("--display");
        cmd.add(String.valueOf(displayId));
        cmd.add("-f");
        cmd.add("0x18800000");   // NEW_TASK | MULTIPLE_TASK | EXCLUDE_FROM_RECENTS
        cmd.add("-n");
        cmd.add(component);
        String out = exec(cmd, 15000);
        // am start 的失败以前不看：把 Error/Exception 当成功返回，模型以为起来了
        if (out.contains("Error:") || out.contains("does not exist") || out.contains("Exception")
                || out.contains("Permission Denial")) {
            return err("am start 失败：" + (out.length() > 240 ? out.substring(0, 240) : out));
        }
        // 再查一次 am stack list：任务必须真的出现在目标 display 上（有的 ROM 会静默丢回主屏或拦掉）
        String pkg = component.substring(0, component.indexOf('/'));
        int taskId = -1, rootTask = -1;
        long t0 = SystemClock.uptimeMillis();
        while (SystemClock.uptimeMillis() - t0 < 3000) {
            List<TaskInfo> all = parseStacks(exec(java.util.Arrays.asList("/system/bin/am", "stack", "list"), 8000));
            for (TaskInfo ti : all) {
                if (ti.displayId != displayId) continue;
                if (ti.pkg.equals(pkg) || ti.topComponent.startsWith(pkg + "/")) {
                    taskId = ti.taskId; rootTask = ti.rootTaskId; break;
                }
            }
            if (taskId >= 0) break;
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
        }
        JSONObject o = ok();
        o.put("out", out);
        if (taskId < 0) {
            o.put("ok", false);
            o.put("error", "am start 已执行，但 3 秒内 " + pkg + " 没有出现在 display " + displayId
                    + " 上（可能被系统丢回主屏或启动被拦截）");
            return o;
        }
        o.put("taskId", taskId);
        o.put("rootTaskId", rootTask);
        return o;
    }

    private static JSONObject input(JSONObject req) throws Exception {
        int displayId = req.optInt("displayId", -1);
        JSONArray arr = req.optJSONArray("argv");
        if (displayId < 0 || arr == null || arr.length() == 0) return err("参数缺 displayId / argv");
        if (arr.length() > 12) return err("argv 太长");
        String sub = String.valueOf(arr.opt(0));
        if (!("tap".equals(sub) || "swipe".equals(sub) || "keyevent".equals(sub)
                || "text".equals(sub) || "longpress".equals(sub) || "roll".equals(sub))) {
            return err("不支持的 input 子命令：" + sub);
        }
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/input");
        cmd.add("-d");
        cmd.add(String.valueOf(displayId));
        for (int i = 0; i < arr.length(); i++) {
            String v = String.valueOf(arr.opt(i));
            if (v.length() > 300) return err("参数太长");
            if (i > 0 && (v.contains("\n") || v.contains("\r"))) return err("参数含换行");
            if (i > 0 && v.startsWith("-")) return err("参数不能以 - 开头");
            cmd.add(v);
        }
        String out = exec(cmd, 15000);
        JSONObject o = ok();
        o.put("out", out);
        return o;
    }

    private static Session sessionOf(JSONObject req) {
        int id = req.optInt("displayId", -1);
        synchronized (SESSIONS) { return SESSIONS.get(id); }
    }

    private static JSONObject capture(JSONObject req) throws Exception {
        Session s = sessionOf(req);
        if (s == null) return err("没有这个虚拟屏");
        Image img;
        synchronized (s.lock) { img = s.held; }
        if (img == null) return err("还没有画面帧（App 可能还没起来，稍等再试）");
        Image.Plane plane = img.getPlanes()[0];
        ByteBuffer buf = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        int w = img.getWidth(), h = img.getHeight();
        if (pixelStride != 4) return err("不支持的像素布局 pixelStride=" + pixelStride);
        byte[] out = new byte[w * h * 4];
        buf.position(0);
        if (rowStride == w * 4) {
            buf.get(out, 0, out.length);
        } else {
            byte[] row = new byte[w * 4];
            for (int y = 0; y < h; y++) {
                buf.position(y * rowStride);
                buf.get(row, 0, w * 4);
                System.arraycopy(row, 0, out, y * w * 4, w * 4);
            }
        }
        JSONObject o = ok();
        o.put("width", w);
        o.put("height", h);
        o.put("data", android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP));
        return o;
    }

    private static JSONObject close(JSONObject req) throws Exception {
        if (req.optBoolean("all", false)) {
            synchronized (SESSIONS) {
                for (Session s : SESSIONS.values()) { try { s.close(); } catch (Throwable ignored) {} }
                SESSIONS.clear();
            }
            return ok();
        }
        int id = req.optInt("displayId", -1);
        Session s;
        synchronized (SESSIONS) { s = SESSIONS.remove(id); }
        if (s != null) s.close();
        return ok();
    }

    private static JSONObject list() throws Exception {
        JSONArray a = new JSONArray();
        synchronized (SESSIONS) {
            for (Session s : SESSIONS.values()) {
                JSONObject o = new JSONObject();
                o.put("displayId", s.displayId);
                o.put("width", s.width);
                o.put("height", s.height);
                o.put("density", s.density);
                o.put("flags", s.flags);
                o.put("trusted", (s.flags & F_TRUSTED) != 0);
                o.put("ownFocus", (s.flags & F_OWN_FOCUS) != 0);
                a.put(o);
            }
        }
        JSONObject o = ok();
        o.put("sessions", a);
        return o;
    }

    // ---------------------------------------------------------------- 观察 / 迁移（敏感屏交还）

    static final class TaskInfo {
        int taskId, rootTaskId, displayId;
        boolean visible;
        String pkg = "", topComponent = "";
    }

    /** 解析 `am stack list`：RootTask 行给出 id/displayId，后面的 taskId 行都属于它。 */
    private static List<TaskInfo> parseStacks(String out) {
        List<TaskInfo> list = new ArrayList<>();
        if (out == null) return list;
        int curRoot = -1, curDisplay = -1;
        java.util.regex.Pattern pRoot = java.util.regex.Pattern.compile("^RootTask id=(\\d+).*displayId=(-?\\d+)");
        java.util.regex.Pattern pTask = java.util.regex.Pattern.compile("^\\s+taskId=(\\d+):\\s+(\\S+)");
        java.util.regex.Pattern pTop = java.util.regex.Pattern.compile("topActivity=ComponentInfo\\{([^}]+)\\}");
        for (String line : out.split("\n")) {
            java.util.regex.Matcher m = pRoot.matcher(line);
            if (m.find()) {
                try { curRoot = Integer.parseInt(m.group(1)); curDisplay = Integer.parseInt(m.group(2)); }
                catch (Throwable ignored) {}
                continue;
            }
            m = pTask.matcher(line);
            if (m.find() && curRoot >= 0) {
                TaskInfo t = new TaskInfo();
                try { t.taskId = Integer.parseInt(m.group(1)); } catch (Throwable ignored) {}
                t.rootTaskId = curRoot;
                t.displayId = curDisplay;
                t.pkg = m.group(2);
                int slash = t.pkg.indexOf('/');
                if (slash > 0) t.pkg = t.pkg.substring(0, slash);
                t.visible = line.contains("visible=true");
                java.util.regex.Matcher mt = pTop.matcher(line);
                if (mt.find()) t.topComponent = mt.group(1);
                list.add(t);
            }
        }
        return list;
    }

    /**
     * 看某块虚拟屏上现在是什么：任务/包名（来自 am stack list）+ 是否有 FLAG_SECURE 窗口
     * （来自 dumpsys window windows 的 fl=…SECURE…）。只读，不改画面。
     * 敏感屏策略（哪些包算敏感、命中后怎么办）在 PkgVScreen（插件包）里，不在 helper。
     */
    private static JSONObject inspect(JSONObject req) throws Exception {
        int displayId = req.optInt("displayId", -1);
        if (displayId < 0) return err("缺 displayId");
        String amOut = exec(java.util.Arrays.asList("/system/bin/am", "stack", "list"), 8000);
        // 2026-12-26（安全 Medium）：inspect 任何一步失败（超时 / 命令报错 / 输出解析不出来）都 fail-closed ——
        // 以前超时只拼一段 "[超时]" 仍返回 ok:true + secure=false，上层把「查不到」当成「不敏感」，
        // FLAG_SECURE / 银行 App 的拦截会被静默跳过。am 输出解析不出任何任务也算失败（fast failure 不再漏）。
        if (timedOut(amOut)) return err("inspect 超时：无法确认敏感状态");
        List<TaskInfo> all = parseStacks(amOut);
        if (all.isEmpty()) return err("inspect 失败：读不到任务栈（无法确认敏感状态）");

        String winOut = exec(java.util.Arrays.asList("/system/bin/dumpsys", "window", "windows"), 8000);
        if (timedOut(winOut)) return err("inspect 超时：无法确认敏感状态");
        if (winOut == null || !winOut.contains("Window #")) return err("inspect 失败：读不到窗口列表（无法确认敏感状态）");
        boolean secure = false;
        List<String> securePkgs = new ArrayList<>();
        int curDisp = -1;
        String curPkg = "";
        boolean curSecure = false, inWin = false;
        java.util.regex.Pattern pPkg = java.util.regex.Pattern.compile("(?:^|\\s)package=(\\S+)");
        String[] lines = winOut == null ? new String[0] : winOut.split("\n");
        for (String line : lines) {
            String tr = line.trim();
            if (tr.startsWith("Window #")) {
                if (inWin && curDisp == displayId && curSecure) {
                    secure = true;
                    if (!curPkg.isEmpty() && !securePkgs.contains(curPkg)) securePkgs.add(curPkg);
                }
                inWin = true; curDisp = -1; curPkg = ""; curSecure = false;
                continue;
            }
            if (!inWin) continue;
            if (tr.startsWith("mDisplayId=")) {
                String v = tr.substring("mDisplayId=".length());
                int sp = v.indexOf(' ');
                if (sp >= 0) v = v.substring(0, sp);
                try { curDisp = Integer.parseInt(v); } catch (Throwable ignored) {}
            } else if (tr.contains("package=")) {
                java.util.regex.Matcher mp = pPkg.matcher(tr);
                if (mp.find()) curPkg = mp.group(1);
            } else if (tr.startsWith("fl=")) {
                for (String tok : tr.substring(3).trim().split("\\s+")) {
                    if ("SECURE".equals(tok)) { curSecure = true; break; }
                }
            }
        }
        if (inWin && curDisp == displayId && curSecure) {
            secure = true;
            if (!curPkg.isEmpty() && !securePkgs.contains(curPkg)) securePkgs.add(curPkg);
        }

        JSONArray ta = new JSONArray();
        TaskInfo top = null;
        for (TaskInfo t : all) {
            if (t.displayId != displayId) continue;
            JSONObject x = new JSONObject();
            x.put("taskId", t.taskId);
            x.put("rootTaskId", t.rootTaskId);
            x.put("package", t.pkg);
            x.put("visible", t.visible);
            if (!t.topComponent.isEmpty()) x.put("topActivity", t.topComponent);
            ta.put(x);
            if (top == null) top = t;
            else if (t.visible && !top.visible) top = t;
        }
        JSONObject o = ok();
        o.put("displayId", displayId);
        o.put("tasks", ta);
        o.put("rootTaskId", top == null ? -1 : top.rootTaskId);
        o.put("topPackage", top == null ? "" : top.pkg);
        o.put("topComponent", top == null ? "" : top.topComponent);
        o.put("secure", secure);
        JSONArray sp = new JSONArray();
        for (String s : securePkgs) sp.put(s);
        o.put("securePackages", sp);
        return o;
    }

    /**
     * 把虚拟屏上的根任务迁回主屏（display 0）：`am stack move-stack <rootTaskId> 0`，
     * 再查一次 `am stack list` 验证真的走了。不重开 App、不丢页面状态。
     */
    private static JSONObject move(JSONObject req) throws Exception {
        int displayId = req.optInt("displayId", -1);
        String wantPkg = req.optString("package", "").trim();
        if (displayId <= 0) return err("displayId 不合法（只能是虚拟屏）");
        List<TaskInfo> before = parseStacks(exec(java.util.Arrays.asList("/system/bin/am", "stack", "list"), 8000));
        TaskInfo target = null;
        for (TaskInfo t : before) {
            if (t.displayId != displayId) continue;
            if (!wantPkg.isEmpty() && !wantPkg.equals(t.pkg)) continue;
            if (target == null || (t.visible && !target.visible)) target = t;
        }
        if (target == null) return err("这块虚拟屏上没有可迁移的任务");
        String out = exec(java.util.Arrays.asList("/system/bin/am", "display", "move-stack",
                String.valueOf(target.rootTaskId), "0"), 8000);
        if (out.contains("unknown command") || out.contains("Error:")) {
            // 个别 ROM 用旧语法 am stack move-stack（Android 12 之前）——失败再试一次
            String alt = exec(java.util.Arrays.asList("/system/bin/am", "stack", "move-stack",
                    String.valueOf(target.rootTaskId), "0"), 8000);
            if (!alt.contains("unknown command")) out = out + " | " + alt;
        }
        List<TaskInfo> after = parseStacks(exec(java.util.Arrays.asList("/system/bin/am", "stack", "list"), 8000));
        boolean still = false;
        int remaining = 0;
        for (TaskInfo t : after) {
            if (t.displayId != displayId) continue;
            remaining++;
            if (t.rootTaskId == target.rootTaskId) still = true;
        }
        JSONObject o = ok();
        o.put("moved", !still);
        o.put("rootTaskId", target.rootTaskId);
        o.put("taskId", target.taskId);
        o.put("package", target.pkg);
        o.put("out", out);
        o.put("remaining", remaining);
        return o;
    }

    // ---------------------------------------------------------------- 小工具

    /** exec 超时会在输出末尾拼 "[超时]"（不抛异常）—— 调用方必须认得，别把残缺输出当成功。 */
    private static boolean timedOut(String out) {
        return out != null && out.endsWith("[超时]");
    }

    private static String exec(List<String> cmd, long timeoutMs) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        final Process p = pb.start();
        final StringBuilder sb = new StringBuilder();
        Thread rd = new Thread(new Runnable() {
            public void run() {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                    String line;
                    // 上限放宽到 600K 字符：inspect 要读整份 dumpsys window windows（几十 KB）和 am stack list
                    while ((line = r.readLine()) != null && sb.length() < 600000) sb.append(line).append('\n');
                } catch (Throwable ignored) {}
            }
        }, "vs-exec-io");
        rd.setDaemon(true);
        rd.start();
        boolean finished = false;
        try { finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) {}
        if (!finished) { try { p.destroy(); } catch (Throwable ignored) {} }
        try { rd.join(500); } catch (InterruptedException ignored) {}
        String out = sb.toString().trim();
        return finished ? out : (out + "\n[超时]").trim();
    }
}
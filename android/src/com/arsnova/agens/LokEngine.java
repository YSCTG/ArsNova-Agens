package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 内置 LibreOffice 引擎（LOK）。
 *
 * 目标：手机上也能像电脑版那样**读懂并转换**真实文档——不是自己拼 XML，
 * 也不是把预览图切页，而是真引擎排版后导出矢量 PDF。
 *
 * 引擎来源：F-Droid 官方仓库里的 LibreOffice Viewer（MPL 2.0），
 * 取它的 `liblo-native-code.so`（LOK 核心）、`classes2.dex`（org.libreoffice.* 的
 * JNI 胶水层）以及 `unpack/share/program` 资源。
 *
 * 为什么用反射调它：那层胶水是打包进 dex 的，不参与我们编译，所以只能按名字调。
 * 类名与方法签名是从他们的 dex 里逐条读出来的（Document.saveAs(String,String,String)
 * 等 42 个 JNI 入口）。
 *
 * 线程模型：LOK 不是线程安全的。所有调用串行化在一把锁里，一次只转一个文档。
 */
public final class LokEngine {

    private static final Object LOCK = new Object();
    private static final Object INIT_LOCK = new Object();
    /**
     * 初始化状态：0=未初始化 1=成功 2=永久失败（缺库 / 返回 false 等）。
     * 2026-12-26（代码 Medium）：以前 INITED 在初始化之前就 getAndSet(true)，另一线程直接返回、
     * 读到尚未写入的 initError==null 就并发调 office()；且无 Activity 的定时任务冷启动会把引擎
     * 永久毒化成「没有 Activity」。现在加锁 + 三态：「没有 Activity」不算失败（下次有界面再试），
     * 真正的初始化失败才记 initState=2，不再反复重跑 Bootstrap。
     */
    private static volatile int initState = 0;
    private static volatile String initError;
    private static volatile Object OFFICE;

    private LokEngine() {}

    /** 引擎是否可用（初始化失败就返回 false，调用方退回自己的排版器）。 */
    public static boolean ready(Context ctx) {
        ensureInit(ctx);
        return initState == 1;
    }

    public static String lastError() { return initError; }

    /**
     * 用真引擎把文档转成 PDF。
     *
     * @return null 表示成功；否则是错误说明
     */
    public static String toPdf(Context ctx, File src, File out) {
        ensureInit(ctx);
        if (initError != null) return "引擎不可用：" + initError;

        synchronized (LOCK) {
            Object doc = null;
            try {
                Object office = office();
                Class<?> kitt = Class.forName("org.libreoffice.kit.LibreOfficeKit");
                Object handle = kitt.getMethod("getLibreOfficeKitHandle").invoke(null);
                if (handle == null) return "引擎句柄为空";


                Method load = office.getClass().getMethod("documentLoad", String.class);
                doc = load.invoke(office, src.getAbsolutePath());
                if (doc == null) {
                    Method err = office.getClass().getMethod("getError");
                    Object e = err.invoke(office);
                    return "打不开文档：" + (e == null ? "未知" : e.toString());
                }

                // 关键一步：让引擎自己导出
                Method saveAs = doc.getClass().getMethod("saveAs",
                        String.class, String.class, String.class);
                saveAs.invoke(doc, out.getAbsolutePath(), "pdf", "");

                if (!out.exists() || out.length() < 200) return "导出结果异常";
                return null;
            } catch (Throwable t) {
                Throwable c = t.getCause() == null ? t : t.getCause();
                return c.getClass().getSimpleName() + ": " + c.getMessage();
            } finally {
                try { if (doc != null) doc.getClass().getMethod("destroy").invoke(doc); }
                catch (Throwable ignored) {}

            }
        }
    }


    /** 整个进程复用一个 Office：它持有 LOK 全局状态，销毁后无法再次初始化。 */
    private static synchronized Object office() throws Exception {
        if (OFFICE != null) return OFFICE;
        Class<?> kitt = Class.forName("org.libreoffice.kit.LibreOfficeKit");
        Object handle = kitt.getMethod("getLibreOfficeKitHandle").invoke(null);
        if (handle == null) throw new IllegalStateException("引擎句柄为空");
        Class<?> officeCls = Class.forName("org.libreoffice.kit.Office");
        Constructor<?> ctor = officeCls.getConstructor(ByteBuffer.class);
        OFFICE = ctor.newInstance(handle);
        return OFFICE;
    }


    /**
     * 用引擎把某一页渲染成 PNG（预览图用）。
     *
     * 和旧路径的区别：旧的是自己用 Canvas 画标题正文表格；这里是真的排版引擎按
     * 页面渲染，模型看到的就是最终 PDF 的样子。
     *
     * paintTile 的坐标系是 twip：先把页面按目标像素宽度设好 clientZoom，
     * 再整页画到一块 ByteBuffer 里，最后拷进 Bitmap。
     */
    public static String renderPage(Context ctx, File src, int page, File out, int targetWidth) {
        ensureInit(ctx);
        if (initError != null) return "引擎不可用：" + initError;
        synchronized (LOCK) {
            Object doc = null;
            try {
                Object office = office();
                doc = office.getClass().getMethod("documentLoad", String.class)
                        .invoke(office, src.getAbsolutePath());
                if (doc == null) return "打不开文档";

                doc.getClass().getMethod("initializeForRendering").invoke(doc);

                int parts = (Integer) doc.getClass().getMethod("getParts").invoke(doc);
                int part = Math.max(0, Math.min(page - 1, parts - 1));
                if (parts > 1) {
                    doc.getClass().getMethod("setPart", int.class).invoke(doc, part);
                }

                // 「一页」的边界来自 getPartPageRectangles：
                // 形如 "0 0 11906 16838\n11906 0 23812 16838"，每行一页，单位 twip。
                long px0 = 0, py0 = 0, pw = 0, ph = 0;
                try {
                    String rects = (String) doc.getClass().getMethod("getPartPageRectangles").invoke(doc);
                    if (rects != null && !rects.trim().isEmpty()) {
                        String[] lines = rects.trim().split("\\s*\\n\\s*");
                        String[] r = lines[Math.max(0, Math.min(page - 1, lines.length - 1))].trim().split("\\s+");
                        if (r.length >= 4) {
                            px0 = Long.parseLong(r[0]);
                            py0 = Long.parseLong(r[1]);
                            pw = Long.parseLong(r[2]) - px0;
                            ph = Long.parseLong(r[3]) - py0;
                        }
                    }
                } catch (Throwable ignored) {}

                long docW = pw;
                long docH = ph;
                if (docW <= 0 || docH <= 0) {
                    docW = (Long) doc.getClass().getMethod("getDocumentWidth").invoke(doc);
                    docH = (Long) doc.getClass().getMethod("getDocumentHeight").invoke(doc);
                }
                if (docW <= 0 || docH <= 0) return "页面尺寸异常";

                int w = Math.max(200, Math.min(2000, targetWidth));
                int h = (int) Math.max(200, Math.min(4000, Math.round((double) w * docH / docW)));

                // 缩放必须两套单位配套：像素 / twip。
                // 「整页」= 一个瓦片覆盖 (docW, docH) 个 twip，输出 (w, h) 像素。
                int tw = (int) docW;
                int th = (int) docH;
                doc.getClass().getMethod("setClientZoom", int.class, int.class, int.class, int.class)
                        .invoke(doc, w, h, tw, th);

                java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocateDirect(w * h * 4);
                doc.getClass().getMethod("paintTile",
                                java.nio.ByteBuffer.class, int.class, int.class,
                                int.class, int.class, int.class, int.class)
                        .invoke(doc, buf, w, h, (int) px0, (int) py0, tw, th);

                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                        w, h, android.graphics.Bitmap.Config.ARGB_8888);
                buf.rewind();
                bmp.copyPixelsFromBuffer(buf);
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
                    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, fo);
                }
                bmp.recycle();
                return null;
            } catch (Throwable t) {
                Throwable c = t.getCause() == null ? t : t.getCause();
                return c.getClass().getSimpleName() + ": " + c.getMessage();
            } finally {
                try { if (doc != null) doc.getClass().getMethod("destroy").invoke(doc); }
                catch (Throwable ignored) {}
            }
        }
    }


    private static void step(java.io.File f, String what) {
        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true)) {
            fo.write((what + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    /**
     * UNO 写作实验：在引擎里用 .uno: 命令逐条写内容，看排版属性是否真的落地。
     *
     * 这条路如果成立，就不需要模板——和电脑版用 python-docx 写样式是等价的。
     * 命令参数格式没有公开文档，只能试；这里把每一步的结果都返回给调用方。
     */
    public static String unoProbe(Context ctx, File blankDocx, File outDocx, File outPdf, StringBuilder log) {
        File dbg = new File("/sdcard/Download/uno.log");
        try { dbg.delete(); } catch (Throwable ignored) {}

        ensureInit(ctx);
        if (initError != null) return "引擎不可用：" + initError;
        synchronized (LOCK) {
            Object doc = null;
            try {
                Object office = office();
                doc = office.getClass().getMethod("documentLoad", String.class)
                        .invoke(office, blankDocx.getAbsolutePath());
                if (doc == null) return "打不开空白文档";
                Object d = doc;
                step(dbg, "loaded");

                // postUnoCommand 需要"有视图"才有效：先初始化渲染（等价于建立 LokView）
                d.getClass().getMethod("initializeForRendering").invoke(d);
                step(dbg, "view-ready");

                java.lang.reflect.Method post = d.getClass().getMethod(
                        "postUnoCommand", String.class, String.class, boolean.class);

                // 清空现有内容
                post.invoke(d, ".uno:SelectAll", "", false);
                post.invoke(d, ".uno:Delete", "", false);
                log.append("clear ok\n");

                // 一级标题：48pt = 1693 (1/100 mm)
                post.invoke(d, ".uno:CharFontName",
                        "{\"FontName\":{\"type\":\"string\",\"value\":\"Noto Sans CJK SC\"}}", false);
                post.invoke(d, ".uno:FontHeight",
                        "{\"FontHeight\":{\"type\":\"long\",\"value\":\"1693\"}}", false);
                post.invoke(d, ".uno:Bold", "", false);
                post.invoke(d, ".uno:InsertText",
                        "{\"Text\":{\"type\":\"string\",\"value\":\"季度复盘\"}}", false);
                log.append("h1 ok\n");

                // 换段 + 正文：12pt = 423
                post.invoke(d, ".uno:InsertBreak",
                        "{\"BreakType\":{\"type\":\"long\",\"value\":\"0\"}}", false);
                post.invoke(d, ".uno:Bold", "", false);
                post.invoke(d, ".uno:FontHeight",
                        "{\"FontHeight\":{\"type\":\"long\",\"value\":\"423\"}}", false);
                post.invoke(d, ".uno:InsertText",
                        "{\"Text\":{\"type\":\"string\",\"value\":\"这是用 UNO 命令写出来的正文，"
                        + "没有模板，也没有手写 OOXML。\"}}", false);
                log.append("p ok\n");

                d.getClass().getMethod("saveAs", String.class, String.class, String.class)
                        .invoke(d, outDocx.getAbsolutePath(), "docx", "");
                log.append("save docx ok size=").append(outDocx.length()).append("\n");
                return null;
            } catch (Throwable t) {
                Throwable c = t.getCause() == null ? t : t.getCause();
                return c.getClass().getSimpleName() + ": " + c.getMessage();
            } finally {
                try { if (doc != null) doc.getClass().getMethod("destroy").invoke(doc); }
                catch (Throwable ignored) {}
            }
        }
    }

    // ===================== 初始化 =====================

    /** 引擎引导需要 Activity（它要 AssetManager 和应用路径）。 */
    public static volatile android.app.Activity HOST;

    private static android.app.Activity host(Context c) {
        if (c instanceof android.app.Activity) return (android.app.Activity) c;
        return HOST;
    }

    private static void ensureInit(Context ctx) {
        if (initState != 0) return;
        synchronized (INIT_LOCK) {
            if (initState != 0) return;
            try {
                android.app.Activity act = host(ctx);
                if (act == null || act.isFinishing() || act.isDestroyed()) {
                    // 定时任务 / 后台冷启动没有 Activity：不写死失败，下次在界面上下文里再初始化
                    initError = "没有 Activity（后台/定时任务上下文），稍后在界面里再初始化";
                    return;
                }

                File dataDir = new File(act.getApplicationInfo().dataDir);
                unpackAssets(act, dataDir);

                Class<?> kit = Class.forName("org.libreoffice.kit.LibreOfficeKit");

                boolean ok = org.libreoffice.android.Bootstrap.setup(
                        dataDir.getAbsolutePath(),
                        act.getCacheDir().getAbsolutePath(),
                        act.getPackageResourcePath());
                android.util.Log.i("ARNLOK", "Bootstrap.setup=" + ok);

                java.lang.reflect.Method initNative = null;
                for (java.lang.reflect.Method m : kit.getDeclaredMethods()) {
                    if ("initializeNative".equals(m.getName()) && m.getParameterTypes().length == 4) {
                        initNative = m;
                        break;
                    }
                }
                if (initNative == null) { initError = "找不到 initializeNative(4 参)"; initState = 2; return; }
                initNative.setAccessible(true);   // 这个方法是 private 的
                Object r = initNative.invoke(null, dataDir.getAbsolutePath(),
                        act.getCacheDir().getAbsolutePath(),
                        act.getPackageResourcePath(),
                        act.getAssets());
                android.util.Log.i("ARNLOK", "initializeNative=" + r);
                if (Boolean.FALSE.equals(r)) { initError = "initializeNative 返回 false"; initState = 2; return; }
                initError = null;
                initState = 1;
            } catch (Throwable t) {
                Throwable c = t.getCause() == null ? t : t.getCause();
                initError = c.getClass().getSimpleName() + ": " + c.getMessage();
                initState = 2;
                android.util.Log.e("ARNLOK", "init failed", c);
            }
        }
    }


    /**
     * 把引擎需要的资源从 APK 解到 dataDir。
     *
     * 三棵树分别对应 LibreOffice 的三种数据：
     *   unpack/**   → dataDir（program 的 rdb、字体配置、用户字体）
     *   share/**    → dataDir/share（滤镜、注册表、UI 配置）
     *   program/**  → dataDir/program（bootstraprc、services.rdb）
     *
     * 用 assets 目录里三棵树的总字节数当版本戳：APK 升级后自动重解。
     */
    private static void unpackAssets(Context ctx, File dataDir) throws Exception {
        long want = assetSize(ctx, "unpack") + assetSize(ctx, "share") + assetSize(ctx, "program");
        File stamp = new File(dataDir, ".lokassets");
        if (stamp.isFile()) {
            String have = new String(java.nio.file.Files.readAllBytes(stamp.toPath()), "UTF-8").trim();
            if (have.equals(String.valueOf(want))) return;
        }
        long[] copied = new long[1];
        copyTree(ctx, "unpack", dataDir, copied);
        copyTree(ctx, "share", new File(dataDir, "share"), copied);
        copyTree(ctx, "program", new File(dataDir, "program"), copied);
        patchFontConfig(dataDir);
        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(stamp)) {
            fo.write(String.valueOf(want).getBytes("UTF-8"));
        }
        android.util.Log.i("ARNLOK", "assets unpacked, bytes=" + copied[0]);
    }

    private static void copyTree(Context ctx, String assetPath, File destDir, long[] counter)
            throws Exception {
        String[] children = ctx.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            destDir.getParentFile().mkdirs();
            try (java.io.InputStream in = ctx.getAssets().open(assetPath);
                 java.io.FileOutputStream fo = new java.io.FileOutputStream(destDir)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) { fo.write(buf, 0, n); counter[0] += n; }
            }
            return;
        }
        destDir.mkdirs();
        for (String child : children) {
            copyTree(ctx, assetPath + "/" + child, new File(destDir, child), counter);
        }
    }


    /**
     * 修 fontconfig 配置：
     *   1) 缓存目录原本写死成 Viewer 的包名，改到我们自己的 dataDir；
     *   2) 字体回退里补上设备自带的中文字体（Noto CJK / HarmonyOS Sans），
     *      否则中文文档会退到 Droid Sans Fallback，字重和行高都和电脑版差一截。
     */
    private static void patchFontConfig(File dataDir) {
        File conf = new File(dataDir, "unpack/etc/fonts/fonts.conf");
        if (!conf.isFile()) return;
        try {
            String s = new String(java.nio.file.Files.readAllBytes(conf.toPath()), "UTF-8");
            s = s.replace("/data/data/org.documentfoundation.libreoffice/fontconfig",
                    dataDir.getAbsolutePath() + "/fontconfig");
            if (!s.contains("Noto Sans CJK SC")) {
                s = s.replace("<family>Droid Sans Fallback</family>",
                        "<family>Droid Sans Fallback</family>"
                        + "<family>Noto Sans CJK SC</family>"
                        + "<family>HarmonyOS Sans SC</family>");
                s = s.replace("<family>Droid Serif</family>",
                        "<family>Droid Serif</family>"
                        + "<family>Noto Serif CJK SC</family>");
            }
            java.nio.file.Files.write(conf.toPath(), s.getBytes("UTF-8"));
            android.util.Log.i("ARNLOK", "fonts.conf patched");
        } catch (Throwable t) {
            android.util.Log.w("ARNLOK", "patchFontConfig failed", t);
        }
    }

    /**
     * 用引擎把文档读成纯文本（docx→txt，xlsx→csv）。
     * 比我们自己解析 document.xml 更准：引擎会把域、编号、合并单元格都摊平。
     */
    /**
     * 用引擎把文档读成文本：全选 → 取选中文本（LOK 的 getTextSelection）。
     *
     * 比 saveAs("txt") 稳：导出滤镜会走一遍 save，遇到域/宏会卡；取选区是一次内存操作。
     */
    public static String extractText(Context ctx, File src) {
        ensureInit(ctx);
        if (initError != null) return null;
        synchronized (LOCK) {
            Object doc = null;
            try {
                Object office = office();
                doc = office.getClass().getMethod("documentLoad", String.class)
                        .invoke(office, src.getAbsolutePath());
                if (doc == null) return null;
                Object docObj = doc;

                docObj.getClass().getMethod("postUnoCommand", String.class, String.class, boolean.class)
                        .invoke(docObj, ".uno:SelectAll", "", false);
                Object text = docObj.getClass().getMethod("getTextSelection", String.class)
                        .invoke(docObj, new Object[]{null});
                if (text == null) return null;
                String t = text.toString();
                return t.isEmpty() ? null : t;
            } catch (Throwable t) {
                android.util.Log.w("ARNLOK", "extractText failed: " + t);
                return null;
            } finally {
                try { if (doc != null) doc.getClass().getMethod("destroy").invoke(doc); }
                catch (Throwable ignored) {}
            }
        }
    }

    private static long assetSize(Context ctx, String assetPath) {
        long[] counter = new long[1];
        try {
            sumTree(ctx, assetPath, counter);
        } catch (Throwable ignored) {}
        return counter[0];
    }

    private static void sumTree(Context ctx, String assetPath, long[] counter) throws Exception {
        String[] children = ctx.getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            try (java.io.InputStream in = ctx.getAssets().open(assetPath)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) counter[0] += n;
            }
            return;
        }
        for (String child : children) sumTree(ctx, assetPath + "/" + child, counter);
    }
}

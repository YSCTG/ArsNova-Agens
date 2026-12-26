package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;

import dalvik.system.DexClassLoader;

/**
 * 可选能力包：运行时装载。
 *
 * 内置包原本全部编译进主 dex，只能开关、不能卸载——和桌面端"丢个目录就生效"不是一回事。
 * 现在最小的那个包（goal）被打成独立 dex 放进 assets/pkgdex/，启动时按需加载：
 *
 *   - 开着：解出 dex → DexClassLoader → 反射调 install() → 三个工具出现
 *   - 关掉：不加载，类根本不在进程里，工具自然不存在
 *
 * 局限（如实）：类一旦装进 ART 就不会卸载，所以"关掉"是"不加载/不注册"，
 * 不是从内存里抹掉。真正做到可卸载需要在独立进程里跑，那是下一步。
 */
public final class PkgDex {

    private PkgDex() {}

    /** 已装载的包类：宿主要回调 dex 包里的静态方法时用（不能直接 new/引用）。 */
    private static final java.util.Map<String, Class<?>> LOADED = new java.util.concurrent.ConcurrentHashMap<>();

    /** 调一个已装载 dex 包的静态方法；包没装载或签名对不上就返回 null。 */
    public static Object call(String cls, String method, Object... args) {
        Class<?> k = LOADED.get(cls);
        if (k == null) return null;
        try {
            for (Method m : k.getDeclaredMethods()) {
                if (!m.getName().equals(method)) continue;
                if (m.getParameterTypes().length != args.length) continue;
                m.setAccessible(true);
                return m.invoke(null, args);
            }
        } catch (Throwable e) {
            trace("回调失败 " + cls + "." + method + "：" + e);
        }
        return null;
    }

    /** 落盘打点：上次装载静默失败就是没日志可看。2026-12-27：写到应用私有目录（不再固定写共享存储）。 */
    public static void trace(String line) {
        try {
            android.content.Context c = Kernel.app();
            File f;
            if (c != null) {
                File dir = new File(c.getFilesDir(), "logs");
                if (!dir.isDirectory()) dir.mkdirs();
                f = new File(dir, "dex-trace.log");
            } else {
                f = new File("/sdcard/Download/pdftest.log");
            }
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true)) {
                fo.write(("dex trace: " + line + "\n").getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 按需装载一个固化在 assets 里的能力包。
     *
     * @param asset    assets 下的相对路径（如 pkgdex/goal.dex）
     * @param pkgId    内核包 id（用来判断开关；关着就不加载）
     * @param cls      包类名（如 com.arsnova.agens.PkgGoal）
     * @return 是否装载成功
     */
    public static synchronized boolean loadOptional(Context c, String asset, String pkgId, String cls) {
        Kernel.Pkg pkg = Kernel.pkg(pkgId);
        if (pkg != null && !Kernel.isOn(c, pkg)) return false;
        try {
            File dir = new File(c.getFilesDir(), "pkgdex");
            if (!dir.isDirectory() && !dir.mkdirs()) { trace("建目录失败"); return false; }
            // 解压文件名带 versionCode：只按"文件不存在"解压会让升级后继续跑旧 dex ——
            // 包里的改动永远不生效，表现为"代码写了但没执行到"（踩过）。
            int vc = 0;
            try {
                vc = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
            } catch (Throwable ignored) {}
            String base = new File(asset).getName();                       // agent.dex
            // 缓存名里带 dex 内容的哈希：光靠 versionCode 不够 ——
            // 忘了 bump 版本号就会一直跑旧的包（踩过：AbstractMethodError，改了接口但包里还是老的）。
            byte[] dexBytes = readAsset(c, asset);
            String hash = sha1(dexBytes);
            String stamped = base.replace(".dex", "") + "-" + vc + "-" + hash + ".dex";
            File dex = new File(dir, stamped);
            if (!dex.isFile() || dex.length() != dexBytes.length) {
                // 2026-12-27（Low）：先写临时文件再原子改名 —— 以前直接写目标文件，写到一半被杀会留下半截 dex，
                // 而「存在且非空」的检查会把它当缓存永久复用。长度不符的旧缓存也一并重写。
                File tmp = new File(dir, stamped + ".tmp-" + java.util.UUID.randomUUID());
                try (FileOutputStream fo = new FileOutputStream(tmp)) {
                    fo.write(dexBytes);
                    try { fo.getFD().sync(); } catch (Throwable ignored) {}
                }
                if (!tmp.renameTo(dex)) {
                    //noinspection ResultOfMethodCallIgnored
                    dex.delete();
                    //noinspection ResultOfMethodCallIgnored
                    tmp.renameTo(dex);
                }
                if (tmp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }

            DexClassLoader loader = new DexClassLoader(dex.getAbsolutePath(),
                    new File(c.getCacheDir(), "pkgdex-opt").getAbsolutePath(),
                    null, PkgDex.class.getClassLoader());
            Class<?> k = Class.forName(cls, true, loader);
            Method m = k.getMethod("install");
            m.invoke(null);
            LOADED.put(cls, k);
            trace("装载成功 " + pkgId + "（" + cls + "）");
            return true;
        } catch (Throwable e) {
            trace("装载失败 " + pkgId + "：" + e);
            return false;
        }
    }

    /** 把 asset 整个读进内存（包 dex 都在 1MB 以内）。 */
    private static byte[] readAsset(Context c, String asset) throws Exception {
        InputStream in = c.getAssets().open(asset);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toByteArray();
    }

    /** 前 8 字节的 SHA-1，够区分版本了。 */
    private static String sha1(byte[] b) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(b);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i] & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(b.length);
        }
    }

    private static void extract(Context c, String asset, File out) throws Exception {
        InputStream in = c.getAssets().open(asset);
        FileOutputStream fo = new FileOutputStream(out);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
        fo.close();
        in.close();
    }
}

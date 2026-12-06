package com.arsnova.agens;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 纯 Python 轮子（.whl）的安装器 —— 弥补"安卓版装不了第三方包"这条差距。
 *
 * 为什么自己解 zip 而不跑 pip：pip 本身要打包进 APK（+2 MB），而且它下载、
 * 解析元数据、处理依赖那一整套在手机上都是负担。这里只做最实用的一段：
 * **装纯 Python 轮子**——把 zip 里的 .py 解到 site 目录，Python 直接 import 得到。
 *
 * 不支持（会在报错里说清楚）：
 *  - 带 C 扩展的轮子（numpy 这类）：需要编译，安卓上没有编译链
 *  - 依赖解析：只装你给的那一个轮子，缺依赖请自己也装上
 */
public final class PyLib {

    private PyLib() {}

    /** 第三方包目录。它会被加进 PYTHONPATH。 */
    public static File siteDir(Context c) {
        File d = new File(Python.home(c), "site");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    public static final class Result {
        public final boolean ok;
        public final String message;
        public final List<String> files;

        Result(boolean ok, String message, List<String> files) {
            this.ok = ok;
            this.message = message;
            this.files = files;
        }
    }

    /** 装一个 .whl。 */
    public static Result install(Context c, File wheel) {
        if (wheel == null || !wheel.isFile()) {
            return new Result(false, "找不到轮子文件", Collections.<String>emptyList());
        }
        String name = wheel.getName().toLowerCase();
        if (!name.endsWith(".whl")) {
            return new Result(false, "不是 .whl 文件：" + wheel.getName(),
                    Collections.<String>emptyList());
        }

        ZipFile zf = null;
        try {
            zf = new ZipFile(wheel);
            // 1) 是不是纯 Python 轮子：看文件名里的 ABI 段
            boolean pure = name.contains("-py3-none-any")
                    || name.contains("-py2.py3-none-any")
                    || name.contains("-none-any");
            if (!pure) {
                return new Result(false,
                        "这不是纯 Python 轮子（名字里要带 none-any）。\n"
                                + "带 C 扩展的包在手机上装不了，需要编译环境。",
                        Collections.<String>emptyList());
            }

            // 2) 解出来
            File site = siteDir(c);
            List<String> written = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            byte[] buf = new byte[8192];
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String rel = e.getName();
                if (rel.startsWith("/") || rel.contains("..")) continue;   // 拒绝越界
                File out = new File(site, rel);
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                InputStream in = zf.getInputStream(e);
                FileOutputStream os = new FileOutputStream(out);
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                os.close();
                in.close();
                if (rel.endsWith(".py")) written.add(rel);
                if (written.size() >= 4000) break;         // 防止超大包把磁盘吃满
            }
            String head = readMeta(zf);
            List<String> missing = missingDeps(c, zf);
            StringBuilder msg = new StringBuilder();
            msg.append("已安装 ").append(head.isEmpty() ? wheel.getName() : head)
               .append("（").append(written.size()).append(" 个 .py）");
            if (!missing.isEmpty()) {
                msg.append("\n⚠️ 还缺这些依赖（装不了会自动报错，请也装上）：");
                for (String d : missing) msg.append("\n  - ").append(d);
            }
            return new Result(true, msg.toString(), written);
        } catch (Exception ex) {
            return new Result(false, "安装失败：" + ex.getMessage(), Collections.<String>emptyList());
        } finally {
            if (zf != null) try { zf.close(); } catch (Exception ignored) {}
        }
    }

    /** 从 dist-info/METADATA 里读 Name 与 Version。 */
    private static String readMeta(ZipFile zf) {
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (!e.getName().endsWith(".dist-info/METADATA")) continue;
            try {
                InputStream in = zf.getInputStream(e);
                byte[] all = new byte[Math.min((int) Math.max(e.getSize(), 512), 8192)];
                int n = in.read(all);
                in.close();
                if (n <= 0) return "";
                String text = new String(all, 0, n, "UTF-8");
                String pkg = "", ver = "";
                for (String line : text.split("\n")) {
                    if (line.startsWith("Name:")) pkg = line.substring(5).trim();
                    else if (line.startsWith("Version:")) ver = line.substring(8).trim();
                    if (!pkg.isEmpty() && !ver.isEmpty()) break;
                }
                return pkg.isEmpty() ? "" : (pkg + " " + ver);
            } catch (Exception ignored) {
                return "";
            }
        }
        return "";
    }

    /** 列出已装的包（读 site 下的 *.dist-info/METADATA）。 */
    public static List<String> list(Context c) {
        List<String> out = new ArrayList<>();
        File site = siteDir(c);
        File[] dirs = site.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory() || !d.getName().endsWith(".dist-info")) continue;
            File meta = new File(d, "METADATA");
            String pkg = d.getName().substring(0, d.getName().length() - 10);
            try {
                String text = read(meta);
                String name = pkg, ver = "";
                for (String line : text.split("\n")) {
                    if (line.startsWith("Name:")) name = line.substring(5).trim();
                    else if (line.startsWith("Version:")) ver = line.substring(8).trim();
                    if (!ver.isEmpty()) break;
                }
                out.add(ver.isEmpty() ? name : (name + " " + ver));
            } catch (Exception ignored) {
                out.add(pkg);
            }
        }
        Collections.sort(out);
        return out;
    }

    private static String read(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }


    /** 读一个轮子的 Requires-Dist（去重、已剔除可选依赖）。 */
    public static List<String> requiresDist(ZipFile zf) {
        List<String> out = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (!e.getName().endsWith(".dist-info/METADATA")) continue;
            try {
                InputStream in = zf.getInputStream(e);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 200000) bo.write(buf, 0, n);
                in.close();
                for (String line : bo.toString("UTF-8").split("\n")) {
                    if (!line.startsWith("Requires-Dist:")) continue;
                    String spec = line.substring(14).trim();
                    if (spec.contains("extra ==")) continue;
                    if (!spec.isEmpty() && !out.contains(spec)) out.add(spec);
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 从 METADATA 里读 Requires-Dist，返回还没装的（只比名字，不管版本约束）。 */
    private static List<String> missingDeps(Context c, ZipFile zf) {
        List<String> need = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (!e.getName().endsWith(".dist-info/METADATA")) continue;
            try {
                InputStream in = zf.getInputStream(e);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && bo.size() < 200000) bo.write(buf, 0, n);
                in.close();
                for (String line : bo.toString("UTF-8").split("\n")) {
                    if (!line.startsWith("Requires-Dist:")) continue;
                    String spec = line.substring(14).trim();
                    if (spec.contains("extra ==")) continue;      // 可选依赖不管
                    int cut = spec.length();
                    for (int i = 0; i < spec.length(); i++) {
                        char ch = spec.charAt(i);
                        if (ch == ' ' || ch == ';' || ch == '(' || ch == '[' || ch == '<'
                                || ch == '>' || ch == '=' || ch == '!') { cut = i; break; }
                    }
                    String pkg = spec.substring(0, cut).trim();
                    if (!pkg.isEmpty()) need.add(pkg);
                }
            } catch (Exception ignored) {}
        }

        java.util.HashSet<String> have = new java.util.HashSet<>();
        for (String s2 : list(c)) have.add(s2.split(" ")[0].toLowerCase().replace('-', '_'));
        List<String> missing = new ArrayList<>();
        for (String pkg : need) {
            String key = pkg.toLowerCase().replace('-', '_');
            if (key.startsWith("python") || key.equals("setuptools") || key.equals("pip")) continue;
            if (!have.contains(key) && !missing.contains(pkg)) missing.add(pkg);
        }
        return missing;
    }

}

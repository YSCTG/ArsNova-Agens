package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 包：DSH 插件（Cordis 容器）。
 *
 * DSH 的插件体系是 Cordis：一个 ES module，导出 apply(ctx, config)，
 * 通过 ctx 拿容器里的服务。手机上跑真容器（assets/cordis，MIT），
 * 插件注册的工具桥回 Kernel：调用时起一次 node 进程，把参数递进去、结果取回来。
 *
 * 三个工具：
 *   plugin_dsh_probe   探针：跑一遍插件，报它要什么（服务/事件/注册项）
 *   plugin_dsh_install 安装：复制插件、列出工具、登记成「DSH · 名字」包
 *   （安装出来的包自带每个工具的代理，调它就走 node）
 *
 * 安全：安装出来的包**默认是关的**。打开开关 = 同意执行外部 Node 代码，
 * 这一步和 hooks 的同意是同一个意思，只是形态不同（这里是包开关）。
 */
public final class PkgDsh {

    private PkgDsh() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("dsh", "DSH 插件");
        p.version = "1.1";
        p.label = "DSH 插件";
        p.hint = "Cordis 容器（探针 / 安装）";
        p.tools.add(new ProbeTool());
        p.tools.add(new InstallTool());
        Kernel.register(p);

        // 恢复已安装的插件（只读清单，不起 node）
        for (File d : installedDirs(Kernel.app())) restore(Kernel.app(), d);

        // 把安装能力交给宿主桥：「生态全兼容」包导入 Cordis 插件时用
        DshBridge.set(new DshBridge.Installer() {
            @Override public String install(Context c, File dir) {
                return PkgDsh.installPlugin(c, dir);
            }
        });
    }

    // ---------------- 存储 ----------------

    static File home(Context c) {
        File d = new File(c.getFilesDir(), "dsh");
        if (!d.isDirectory() && !d.mkdirs()) return d;
        return d;
    }

    static File[] installedDirs(Context c) {
        File[] fs = home(c).listFiles();
        if (fs == null) return new File[0];
        java.util.List<File> out = new java.util.ArrayList<>();
        for (File f : fs) if (f.isDirectory() && new File(f, "dsh.json").isFile()) out.add(f);
        return out.toArray(new File[0]);
    }

    static String slug(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : (s == null ? "" : s).toCharArray()) {
            if (Character.isLetterOrDigit(ch) || ch == '.' || ch == '_' || ch == '-') sb.append(Character.toLowerCase(ch));
        }
        String r = sb.toString();
        return r.isEmpty() ? "plugin" : (r.length() > 32 ? r.substring(0, 32) : r);
    }

    // ---------------- 启动时恢复 ----------------

    static void restore(Context c, File dir) {
        try {
            JSONObject m = new JSONObject(read(new File(dir, "dsh.json")));
            String id = m.optString("id", dir.getName());
            register(c, id, m.optString("name", id), new File(dir, "plugin"), m.optJSONArray("tools"));
        } catch (Throwable ignored) {}
    }

    static void register(Context c, String id, String name, File dir, JSONArray tools) {
        Kernel.Pkg p = new Kernel.Pkg("dsh:" + id, "DSH · " + name);
        p.version = "1.0";
        p.source = "dsh";
        p.label = "DSH · " + name;
        p.hint = "外部 Node 插件（Cordis）· 默认关闭";
        if (tools != null) {
            for (int i = 0; i < tools.length(); i++) {
                JSONObject t = tools.optJSONObject(i);
                if (t == null) continue;
                p.tools.add(new DshTool(id, dir, t));
            }
        }
        Kernel.register(p);
    }

    /** 工具代理：每次调用起一次 node（冷启动几百毫秒，换来无状态与不会变味的进程）。 */
    static final class DshTool extends Kernel.PkgTool {
        private final String pluginId;
        private final File dir;
        private final JSONObject def;

        DshTool(String pluginId, File dir, JSONObject def) {
            this.pluginId = pluginId;
            this.dir = dir;
            this.def = def;
        }

        public String name() { return def.optString("name", "dsh_tool"); }
        public String capability() { return "shell"; }
        public String description() {
            String d = def.optString("description", "");
            return d.isEmpty() ? "来自 DSH 插件 " + pluginId : d;
        }
        public JSONObject schema() throws Exception {
            JSONObject s = def.optJSONObject("schema");
            if (s != null && "object".equals(s.optString("type", ""))) return s;
            return ToolCatalog.schema(new JSONObject(), new String[0]);
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String out = runNodeWithDir(ctx.app(), dir.getAbsolutePath(), "--call", name(), a.toString());
            JSONObject r = lastJson(out);
            if (r == null) return "插件没有返回可解析的结果。原始输出：\n" + cut(out);
            JSONArray err = r.optJSONArray("errors");
            if (err != null && err.length() > 0) return "插件报错：" + err.optString(0);
            Object res = r.opt("result");
            return res == null ? "(插件没有返回值)" : String.valueOf(res);
        }
    }

    // ---------------- 工具 ----------------

    static final class ProbeTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_probe"; }
        public String capability() { return "shell"; }
        public String description() {
            return "用真正的 Cordis 容器跑一个 DSH 插件，报出它访问了哪些服务、注册了什么。"
                    + "做兼容前的探路：先看它要什么，再决定填哪些 shim。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"},
                    new String[]{"插件目录（相对工作区或绝对路径）"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String path = a.optString("path", "").trim();
            if (path.isEmpty()) return "错误：需要 path";
            File src = resolve(ctx, path);
            if (!src.exists()) return "错误：找不到 " + src.getAbsolutePath();
            String out = runNodeWithDir(ctx.app(), src.getAbsolutePath(), null);
            JSONObject r = lastJson(out);
            if (r == null) return "探针没有输出 JSON。原始输出：\n" + cut(out);
            return render(r);
        }
    }

    static final class InstallTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_install"; }
        public String capability() { return "shell"; }
        public String description() {
            return "安装一个 DSH 插件：复制到应用目录、列出它注册的工具、登记成「DSH · 名字」包。"
                    + "装好的包默认关闭；在设置 → 插件里打开就等于同意执行外部 Node 代码。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path"}, new String[]{"string"},
                    new String[]{"插件目录（相对工作区或绝对路径）"}),
                    new String[]{"path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            Context c = ctx.app();
            String path = a.optString("path", "").trim();
            if (path.isEmpty()) return "错误：需要 path";
            File src = resolve(ctx, path);
            if (!src.isDirectory()) return "错误：不是目录：" + src.getAbsolutePath();

            return installPlugin(c, src);
        }
    }

    /** 装一个 Cordis 插件：复制、列工具、登记成包（默认关闭）。 */
    public static String installPlugin(Context c, File src) {
            String id = slug(src.getName());
            File dst = new File(home(c), id);
            try {
                wipe(dst);
                File plugin = new File(dst, "plugin");
                copyTree(src, plugin);

                String out = runNodeWithDir(c, plugin.getAbsolutePath(), "--list");
                JSONObject r = lastJson(out);
                if (r == null) return "列不出工具（插件可能装载失败）。原始输出：\n" + cut(out);
                JSONArray tools = r.optJSONArray("registered");
                JSONArray keep = new JSONArray();
                if (tools != null) {
                    for (int i = 0; i < tools.length(); i++) {
                        JSONObject t = tools.optJSONObject(i);
                        if (t == null || !"tool".equals(t.optString("kind"))) continue;
                        if (!t.optBoolean("hasHandler", false)) continue;   // 没有 handler 的只能列，不能调
                        keep.put(t);
                    }
                }
                JSONObject m = new JSONObject()
                        .put("id", id).put("name", src.getName()).put("tools", keep);
                write(new File(dst, "dsh.json"), m.toString());

                register(c, id, src.getName(), plugin, keep);
                Kernel.setOn(c, "dsh:" + id, false);   // 默认关：打开 = 同意

                StringBuilder sb = new StringBuilder();
                sb.append("已安装 DSH 插件：").append(src.getName()).append("（").append(id).append("）\n");
                sb.append("可调用的工具 ").append(keep.length()).append(" 个");
                for (int i = 0; i < keep.length(); i++) {
                    JSONObject t = keep.optJSONObject(i);
                    sb.append("\n  · ").append(t.optString("name"))
                      .append(t.optString("description", "").isEmpty() ? "" : " — " + t.optString("description"));
                }
                // 没声明 schema 的工具，模型只能用它的默认行为（不会替你编参数）
                int noSchema = 0;
                for (int i = 0; i < keep.length(); i++) {
                    JSONObject t = keep.optJSONObject(i);
                    JSONObject sc = t == null ? null : t.optJSONObject("schema");
                    if (sc == null || sc.length() == 0) noSchema++;
                }
                if (noSchema > 0) {
                    sb.append("\n其中 ").append(noSchema).append(" 个工具没有声明参数 —— ")
                      .append("模型只能用它们的默认行为，不会替你编参数。");
                }

                JSONArray failed = r.optJSONArray("errors");
                if (failed != null && failed.length() > 0) {
                    sb.append("\n装载期间的问题：").append(failed.optString(0));
                }
                sb.append("\n\n**默认关闭**。到 设置 → 插件 →「DSH · ").append(src.getName())
                  .append("」打开开关，就表示你同意让它执行外部 Node 代码；关掉即停用。");
                return sb.toString();
            } catch (Throwable e) {
                return "安装失败：" + e;
            }
    }

    // ---------------- node ----------------

    static String runNodeWithDir(Context c, String pluginDir, String mode, String... extra) {
        File rt = runtime(c);
        File node = new File(Tools.dir(c), "bin/node");
        if (!node.isFile()) return "{\"ok\":false,\"errors\":[\"命令行工具链还没下载好\"]}";
        try {
            StringBuilder cmd = new StringBuilder(quoted(node.getAbsolutePath()))
                    .append(" ").append(quoted(new File(rt, "host.mjs").getAbsolutePath()));
            if (mode != null) cmd.append(" ").append(mode);
            cmd.append(" ").append(quoted(pluginDir));
            for (String e : extra) cmd.append(" ").append(quoted(e));
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd.toString());
            pb.directory(rt);
            pb.environment().put("LD_LIBRARY_PATH", new File(Tools.dir(c), "lib").getAbsolutePath());
            pb.environment().put("PATH", new File(Tools.dir(c), "bin").getAbsolutePath() + ":" + System.getenv("PATH"));
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            os.close();
            String out = read(proc, 60000);
            proc.waitFor();
            return out;
        } catch (Throwable e) {
            return "{\"ok\":false,\"errors\":[\"" + e.toString().replace("\"", "'") + "\"]}";
        }
    }

    static String render(JSONObject r) {
        StringBuilder sb = new StringBuilder();
        sb.append("装载：").append(r.optBoolean("ok", false) ? "成功" : "失败").append("\n");
        sb.append("入口：").append(r.optString("entry", "(没找到)")).append("\n");
        JSONArray reg = r.optJSONArray("registered");
        if (reg != null && reg.length() > 0) {
            sb.append("\n注册了 ").append(reg.length()).append(" 项：\n");
            for (int i = 0; i < reg.length() && i < 12; i++) {
                JSONObject o = reg.optJSONObject(i);
                if (o == null) continue;
                sb.append("  · ").append(o.optString("kind")).append(" ")
                  .append(o.optString("name", "?"))
                  .append(o.optString("description", "").isEmpty() ? "" : " — " + o.optString("description"))
                  .append("\n");
            }
        }
        JSONArray acc = r.optJSONArray("accesses");
        if (acc != null && acc.length() > 0) {
            java.util.List<String> top = new java.util.ArrayList<>();
            for (int i = 0; i < acc.length(); i++) {
                String v = acc.optString(i);
                if (v != null && !v.isEmpty() && !top.contains(v)) top.add(v);
            }
            sb.append("\n它用到的 ctx 服务（").append(top.size()).append(" 个）：\n  ");
            for (int i = 0; i < top.size() && i < 20; i++) {
                sb.append(top.get(i)).append(i + 1 < top.size() && i < 19 ? "、" : "");
            }
            sb.append("\n");
        }
        JSONArray ev = r.optJSONArray("events");
        if (ev != null && ev.length() > 0) {
            sb.append("\n监听的事件：\n  ");
            for (int i = 0; i < ev.length() && i < 12; i++) sb.append(ev.optString(i)).append(i + 1 < ev.length() ? "、" : "");
            sb.append("\n");
        }
        JSONArray err = r.optJSONArray("errors");
        if (err != null && err.length() > 0) {
            sb.append("\n错误：\n");
            for (int i = 0; i < err.length(); i++) sb.append("  · ").append(err.optString(i)).append("\n");
        }
        return sb.toString();
    }

    // ---------------- 杂项 ----------------

    static File resolve(Kernel.Ctx ctx, String path) {
        File f = new File(path);
        return f.isAbsolute() ? f : new File(ctx.workspace(), path);
    }

    static JSONObject lastJson(String out) {
        if (out == null) return null;
        String[] lines = out.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (l.startsWith("{") && l.endsWith("}")) {
                try { return new JSONObject(l); } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    static String read(Process p, int timeoutMs) throws Exception {
        final StringBuilder sb = new StringBuilder();
        final InputStream in = p.getInputStream();
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = in.read(b)) > 0) if (sb.length() < 65536) sb.append(new String(b, 0, n, "UTF-8"));
                } catch (Throwable ignored) {}
            }
        });
        t.setDaemon(true);
        t.start();
        t.join(timeoutMs);
        return sb.toString();
    }

    static String quoted(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    static String cut(String s) { return s == null ? "" : (s.length() > 600 ? s.substring(0, 600) + "…" : s); }

    static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    static void write(File f, String s) throws Exception {
        File d = f.getParentFile();
        if (d != null && !d.isDirectory() && !d.mkdirs()) throw new Exception("建目录失败");
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(s.getBytes("UTF-8"));
        fo.close();
    }

    static void copyTree(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs()) return;
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyTree(k, new File(dst, k.getName()));
            return;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
        InputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        out.close();
        in.close();
    }

    static void wipe(File f) {
        try {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) wipe(k);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
    }

    /** 把 assets/cordis 整棵树解到应用目录（带 versionCode 戳，升级即重解）。 */
    static File runtime(Context c) {
        int vc = 0;
        try {
            vc = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Throwable ignored) {}
        File dir = new File(c.getFilesDir(), "cordis-" + vc);
        File marker = new File(dir, "lib/index.js");
        File dep = new File(dir, "node_modules/@deepseek-ai/cosmokit/lib/index.js");
        if (marker.isFile() && dep.isFile() && new File(dir, "host.mjs").isFile()) return dir;
        try {
            copyAssets(c, "cordis", dir);
        } catch (Throwable e) {
            android.util.Log.w("ARN", "解 cordis 失败：" + e);
        }
        return dir;
    }

    static void copyAssets(Context c, String assetDir, File dst) throws Exception {
        String[] kids = c.getAssets().list(assetDir);
        if (kids == null || kids.length == 0) {
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
            InputStream in = c.getAssets().open(assetDir);
            FileOutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            return;
        }
        if (!dst.isDirectory() && !dst.mkdirs()) return;
        for (String k : kids) copyAssets(c, assetDir + "/" + k, new File(dst, k));
    }
}

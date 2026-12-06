package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 包：DSH 插件（Cordis 容器 · 探针）。
 *
 * DSH 的插件体系是 Cordis：插件是一个 ES module，导出 apply(ctx, config)，
 * 通过 ctx 拿容器里的服务（tools / commands / logger / events…）。
 *
 * 手机上没有 DSH 的宿主服务，所以先做**探针**：用真的 Cordis 容器加载插件，
 * 把 Proxy 记录到的"它访问了哪些服务、注册了什么"报出来。
 * 有了这份清单，才知道 shim 该填什么 —— 而不是凭猜写一层 API。
 *
 * 安全：执行外部 Node 代码，和 hooks 同一档，走"知情同意"那条线。
 */
public final class PkgDsh {

    private PkgDsh() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("dsh", "DSH 插件");
        p.version = "1.0";
        p.label = "DSH 插件";
        p.hint = "Cordis 容器 · 探针（先看它要什么）";
        p.tools.add(new ProbeTool());
        Kernel.register(p);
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
            copyTree(c, "cordis", dir);
        } catch (Throwable e) {
            android.util.Log.w("ARN", "解 cordis 失败：" + e);
        }
        return dir;
    }

    /** 递归把 assets 下的一个目录解出来（node_modules 也在里面）。 */
    static void copyTree(Context c, String assetDir, File dst) throws Exception {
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
        for (String k : kids) copyTree(c, assetDir + "/" + k, new File(dst, k));
    }

    static final class ProbeTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_probe"; }
        public String capability() { return "shell"; }
        public String description() {
            return "用真正的 Cordis 容器跑一个 DSH 插件，报出它访问了哪些服务、注册了什么"
                    + "（工具/命令/事件）。这是做兼容前的探路：先看它要什么，再决定填哪些 shim。";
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
            File src = new File(path);
            if (!src.isAbsolute()) src = new File(ctx.workspace(), path);
            if (!src.exists()) return "错误：找不到 " + src.getAbsolutePath();

            File rt = runtime(c);
            File node = new File(Tools.dir(c), "bin/node");
            if (!node.isFile()) return "错误：命令行工具链还没下载好（设置 → 环境 里可手动触发）";

            try {
                File host = new File(rt, "host.mjs");
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c",
                        quoted(node.getAbsolutePath()) + " " + quoted(host.getAbsolutePath()) + " "
                                + quoted(src.getAbsolutePath()));
                pb.directory(rt);
                pb.environment().put("LD_LIBRARY_PATH", new File(Tools.dir(c), "lib").getAbsolutePath());
                pb.environment().put("PATH", new File(Tools.dir(c), "bin").getAbsolutePath()
                        + ":" + System.getenv("PATH"));
                pb.redirectErrorStream(true);
                Process proc = pb.start();
                OutputStream os = proc.getOutputStream();
                os.close();
                String out = read(proc, 60000);
                proc.waitFor();
                // 取最后一行 JSON（探针只发一行；前面可能有插件的 console.log）
                String line = lastJsonLine(out);
                if (line == null) return "探针没有输出 JSON。原始输出：\n" + cut(out);
                JSONObject r = new JSONObject(line);
                return render(src, r);
            } catch (Throwable e) {
                return "探针失败：" + e;
            }
        }
    }

    static String render(File src, JSONObject r) {
        StringBuilder sb = new StringBuilder();
        sb.append("插件：").append(src.getName()).append("\n");
        sb.append("入口：").append(r.optString("entry", "(没找到)")).append("\n");
        sb.append("装载：").append(r.optBoolean("ok", false) ? "成功" : "失败").append("\n");

        org.json.JSONArray reg = r.optJSONArray("registered");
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

        org.json.JSONArray acc = r.optJSONArray("accesses");
        if (acc != null && acc.length() > 0) {
            List<String> top = new ArrayList<>();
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

        org.json.JSONArray ev = r.optJSONArray("events");
        if (ev != null && ev.length() > 0) {
            sb.append("\n监听的事件：\n  ");
            for (int i = 0; i < ev.length() && i < 12; i++) sb.append(ev.optString(i)).append(i + 1 < ev.length() ? "、" : "");
            sb.append("\n");
        }

        org.json.JSONArray st = r.optJSONArray("stubbed");
        if (st != null && st.length() > 0) {
            sb.append("\n兜底成空实现的调用 ").append(st.length()).append(" 处（说明这些服务手机上没有）：\n");
            for (int i = 0; i < st.length() && i < 8; i++) sb.append("  · ").append(st.optString(i)).append("\n");
        }

        org.json.JSONArray err = r.optJSONArray("errors");
        if (err != null && err.length() > 0) {
            sb.append("\n错误：\n");
            for (int i = 0; i < err.length(); i++) sb.append("  · ").append(err.optString(i)).append("\n");
        }
        return sb.toString();
    }

    static String lastJsonLine(String out) {
        if (out == null) return null;
        String[] lines = out.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (l.startsWith("{") && l.endsWith("}")) return l;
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
                    while ((n = in.read(b)) > 0) {
                        if (sb.length() < 65536) sb.append(new String(b, 0, n, "UTF-8"));
                    }
                } catch (Throwable ignored) {}
            }
        });
        t.setDaemon(true);
        t.start();
        t.join(timeoutMs);
        return sb.toString();
    }

    static String quoted(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    static String cut(String s) {
        if (s == null) return "";
        return s.length() > 600 ? s.substring(0, 600) + "…" : s;
    }
}

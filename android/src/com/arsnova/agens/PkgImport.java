package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 包：生态全兼容。
 *
 * 把别家 agent 生态里**声明式**的那部分搬进来，归一成本机插件（.anp，落实验室）：
 *
 *   Claude Code   .claude-plugin/plugin.json / skills/<x>/SKILL.md /
 *                 commands/*.md / agents/*.md / .mcp.json
 *   Codex         没有插件体系，只有 MCP + AGENTS.md
 *   DSH           插件是绑 DSH 自己 API 的 Node 模块，搬不动；
 *                 但它里面的技能 / MCP 配置 / 规则文本可以，和其它生态同一条路
 *
 * 一条硬规则：**只导声明式内容，不导可执行脚本**。
 * hooks / 运行时 JS / Python 脚本可以识别出来，但只登记、不执行——
 * 让陌生人的代码进 agent 循环，等于把整台手机交出去。
 */
public final class PkgImport {

    private PkgImport() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("import", "生态全兼容");
        p.version = "1.0";
        p.label = "生态全兼容";
        p.hint = "Claude Code / Codex / Deepseek Harness 插件生态全兼容";
        p.tools.add(new ImportTool());
        p.tools.add(new DshProbeTool());     // 探针：看看这个 Cordis 插件要什么
        p.tools.add(new DshInstallTool());   // 装：复制 + 列工具 + 登记成包
        p.tools.add(new DshRemoveTool());    // 卸：删目录 + 注销包
        p.tools.add(new DshPostinstallTool()); // 跑 postinstall（同意后）
        Kernel.register(p);

        // 恢复已装的 Cordis 插件（只读清单，不起 node）
        for (File d : dshInstalledDirs(Kernel.app())) dshRestore(Kernel.app(), d);
        DshBridge.set(new DshBridge.Installer() {
            @Override public String install(Context c, File dir) { return dshInstallPlugin(c, dir); }
            @Override public String remove(Context c, String id) { return dshRemove(c, id); }
            @Override public boolean hasPostinstall(Context c, String id) { return !dshPostinstallOf(c, id).isEmpty(); }
            @Override public String postinstall(Context c, String id) { return dshRunPostinstall(c, id); }
        });
    }

    static final class ImportTool extends Kernel.PkgTool {
        public String name() { return "plugin_import"; }
        public String capability() { return "code.install"; }
        public String description() {
            return "把别家生态的插件导进来（目录或 zip）：Claude Code 的 plugin.json / SKILL.md / "
                    + "commands / agents / .mcp.json，Codex 与通用的 AGENTS.md。"
                    + "只导入声明式内容（技能、MCP 配置、规则），可执行脚本只登记不执行；"
                    + "产物落在实验室（scope=lab），验收后再由人提升。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "dry_run"},
                    new String[]{"string", "boolean"},
                    new String[]{"插件目录或 zip（相对工作区或绝对路径）", "只看看会导入什么，不落盘"}),
                    new String[]{"path"});
        }

        public String call(JSONObject a, Kernel.Ctx ctx) {
            String path = a.optString("path", "").trim();
            boolean dry = a.optBoolean("dry_run", false);
            if (path.isEmpty()) return "错误：需要 path";

            File src = new File(path);
            if (!src.isAbsolute()) src = new File(ctx.workspace(), path);
            if (!src.exists()) return "错误：找不到 " + src.getAbsolutePath();

            File tmp = null;
            try {
                if (src.isFile() && src.getName().toLowerCase().endsWith(".zip")) {
                    tmp = new File(ctx.app().getCacheDir(), "import-" + System.currentTimeMillis());
                    unzip(src, tmp);
                    src = tmp;
                }
                Found f = scan(src);
                if (f.cordis) {
                    // 带代码的 DSH 插件：声明式那套对它没用，转给 DSH 包去装
                    String r = DshBridge.install(ctx.app(), src);
                    if (r == null) {
                        return "识别为：DSH 插件（Cordis），但「DSH 插件」包没装载，装不了。\n"
                                + "到 设置 → 插件 里把「DSH 插件」打开，再导入一次。\n";
                    }
                    return "识别为：DSH 插件（Cordis）—— 已转给「DSH 插件」包安装。\n\n" + r;
                }
                if (f.skills.size() == 0 && f.mcp.size() == 0) {
                    return "没找到可导入的东西（技能 / MCP 配置 / 规则一个都没有）。\n"
                            + "支持：SKILL.md、commands/*.md、agents/*.md、.mcp.json、AGENTS.md、"
                            + ".claude-plugin/plugin.json";
                }
                StringBuilder sb = new StringBuilder();
                sb.append("识别为：").append(f.kind).append("\n");
                sb.append("名字：").append(f.name).append("\n");
                if (f.skills.size() > 0) {
                    sb.append("\n技能 ").append(f.skills.size()).append(" 个：\n");
                    for (JSONObject s : f.skills) {
                        sb.append("  · ").append(s.optString("id")).append(" — ")
                          .append(s.optString("desc")).append("\n");
                    }
                }
                if (f.mcp.size() > 0) {
                    sb.append("\nMCP 服务器 ").append(f.mcp.size()).append(" 个：\n");
                    for (String[] m : f.mcp) sb.append("  · ").append(m[0]).append("（").append(m[1]).append("）\n");
                }
                if (f.hooks.size() > 0) {
                    sb.append("\n钩子 ").append(f.hooks.size()).append(" 条（同意后才会执行）：\n");
                    for (JSONObject h : f.hooks) {
                        sb.append("  · ").append(h.optString("event")).append(" · match=")
                          .append(h.optString("match")).append(" → ")
                          .append(h.optString("command")).append("\n");
                    }
                }
                if (f.scripts.size() > 0) {
                    sb.append("\n发现可执行脚本 ").append(f.scripts.size()).append(" 个（**只登记，不执行**）：\n");
                    for (String s : f.scripts) sb.append("  · ").append(s).append("\n");
                }
                if (dry) {
                    sb.append("\n（dry_run：什么都没写。去掉 dry_run 再调一次就会落盘。）");
                    return sb.toString();
                }

                String id = "imp." + slug(f.name);
                JSONObject m = new JSONObject()
                        .put("format", 1).put("id", id).put("name", f.name)
                        .put("version", f.version)
                        .put("scope", "lab")
                        .put("source", "imported: " + path)
                        .put("capabilities", new JSONArray())
                        .put("tools", new JSONArray());
                JSONArray sk = new JSONArray();
                for (JSONObject s : f.skills) sk.put(s);
                if (f.scriptHashes.size() > 0) {
                    JSONArray sc = new JSONArray();
                    for (String[] sh : f.scriptHashes) {
                        sc.put(new JSONObject().put("path", sh[0]).put("sha256", sh[1]).put("exec", false));
                    }
                    m.put("scripts", sc);
                }
                if (f.hooks.size() > 0) {
                    JSONArray hk = new JSONArray();
                    for (JSONObject h : f.hooks) hk.put(h);
                    m.put("hooks", hk);
                }
                m.put("skills", sk);
                File target = new File(Plugin.root(ctx.app()), id + "/manifest.json");
                boolean overwrite = target.isFile();   // 同名再导一次就是覆盖，得说出来
                write(target, m.toString());

                int mcpAdded = 0;
                for (String[] srv : f.mcp) {
                    if ("command".equals(srv[1])) Mcp.addCommand(ctx.app(), srv[0], srv[2]);
                    else Mcp.add(ctx.app(), srv[0], srv[2]);
                    Mcp.setEnabled(ctx.app(), srv[0], false);   // 导进来先关着，人看过再开
                    mcpAdded++;
                }

                sb.append("\n已导入：实验室插件 ").append(id).append("（").append(f.skills.size())
                  .append(" 个技能）").append(overwrite ? "，**覆盖了同名插件**" : "");
                if (mcpAdded > 0) sb.append("；MCP 服务器 ").append(mcpAdded).append(" 个（默认关着，去设置里开）");
                sb.append("\n开新会话后生效；在 设置 → 实验性插件 里可以提升到 Agens Mode。");
                return sb.toString();
            } catch (Throwable t) {
                return "导入失败：" + t;
            } finally {
                if (tmp != null) wipe(tmp);
            }
        }
    }

    // ---------------- 识别与归一 ----------------

    static final class Found {
        String kind = "未知";
        /** 这是 Cordis（DSH）插件：带代码，要走 plugin_dsh_install 单独装。 */
        boolean cordis = false;
        String name = "imported";
        String version = "0.1.0";
        final List<JSONObject> skills = new ArrayList<>();
        final List<String[]> mcp = new ArrayList<>();     // {名字, url|command, 值}
        final List<String> scripts = new ArrayList<>();
        /** 钩子定义：{event, match, command, timeoutMs} */
        final List<JSONObject> hooks = new ArrayList<>();
        /** 脚本指纹：{相对路径, sha256} */
        final List<String[]> scriptHashes = new ArrayList<>();
    }

    /** Claude Code 的事件名 → 本机的统一事件。认不出的返回 null（不导入）。 */
    public static String mapEvent(String name) {
        if (name == null) return null;
        String n = name.toLowerCase();
        if (n.startsWith("pretooluse")) return "pre_tool";
        if (n.startsWith("posttooluse")) return "post_tool";
        if (n.startsWith("userpromptsubmit")) return "prompt";
        if (n.startsWith("sessionstart")) return "session_start";
        if (n.startsWith("stop")) return "stop";
        return null;
    }

    public static void addHook(Found f, String event, String matcher, String command, int timeoutMs) {
        if (command == null || command.trim().isEmpty()) return;
        try {
            f.hooks.add(new JSONObject().put("event", event)
                    .put("match", matcher == null || matcher.isEmpty() ? "*" : matcher)
                    .put("command", command.trim())
                    .put("timeoutMs", timeoutMs > 0 ? timeoutMs : 5000));
        } catch (Throwable ignored) {}
    }

    /** 收集脚本文件（相对路径），用来算指纹。 */
    public static List<String> collectScriptFiles(File root) {
        List<String> out = new ArrayList<>();
        collectInto(root, root, out);
        return out;
    }

    public static void collectInto(File root, File dir, List<String> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (f.isDirectory()) {
                if ("node_modules".equals(n) || ".git".equals(n)) continue;
                collectInto(root, f, out);
                continue;
            }
            String l = n.toLowerCase();
            if (!(l.endsWith(".js") || l.endsWith(".mjs") || l.endsWith(".cjs")
                    || l.endsWith(".ts") || l.endsWith(".py") || l.endsWith(".sh"))) continue;
            String rel = f.getAbsolutePath().substring(root.getAbsolutePath().length() + 1);
            out.add(rel.replace('\\', '/'));
        }
    }

    public static String sha256(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) md.update(b, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** 认一下是不是 Cordis 插件：package.json 里有 cordis 依赖，或入口导出 apply(ctx)。 */
    static boolean looksCordis(File dir) {
        try {
            File pkg = new File(dir, "package.json");
            if (pkg.isFile()) {
                String t = read(pkg);
                if (t.contains("cordis") || t.contains("@deepseek-ai/")) return true;
            }
            for (String n : new String[]{"index.mjs", "index.js", "main.mjs", "main.js"}) {
                File e = new File(dir, n);
                if (!e.isFile()) continue;
                String t = read(e);
                if (t.contains("apply(") && (t.contains("export") || t.contains("module.exports"))) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static Found scan(File dir) {
        Found f = new Found();

        // 0) Cordis（DSH）插件：这类带代码，走单元装，不在这里假装能"导入"
        if (looksCordis(dir)) {
            f.kind = "DSH 插件（Cordis）";
            f.cordis = true;
        }

        // 1) Claude Code 插件清单
        File cj = new File(dir, ".claude-plugin/plugin.json");
        if (!cj.isFile()) cj = new File(dir, "plugin.json");
        if (cj.isFile()) {
            try {
                JSONObject o = new JSONObject(read(cj));
                f.name = o.optString("name", f.name);
                f.version = o.optString("version", f.version);
                f.kind = "Claude Code 插件";
            } catch (Throwable ignored) {}
        }

        // 2) 技能：SKILL.md（可能在 skills/ 下，也可能在任意子目录）
        for (File s : find(dir, "SKILL.md", 6)) {
            try {
                JSONObject sk = skillFrom(s, "skill");
                if (sk != null) f.skills.add(sk);
            } catch (Throwable ignored) {}
        }

        // 3) 命令与子代理：都是带 frontmatter 的 markdown
        f.skills.addAll(mdDir(dir, "commands", "cmd"));
        f.skills.addAll(mdDir(dir, "agents", "agent"));

        // 4) 通用规则文件
        for (String n : new String[]{"AGENTS.md", "CLAUDE.md"}) {
            File r = new File(dir, n);
            if (!r.isFile()) continue;
            try {
                String body = read(r);
                if (body.trim().length() < 10) continue;
                f.skills.add(skill("rule." + slug(n.replace(".md", "")), n.replace(".md", "") + " 规则",
                        n + "：这个仓库/插件约定的工作规则", body));
                if (!"Claude Code 插件".equals(f.kind)) f.kind = "通用（AGENTS.md）";
            } catch (Throwable ignored) {}
        }

        // 5) MCP 配置
        for (String n : new String[]{".mcp.json", "mcp.json"}) {
            File mj = new File(dir, n);
            if (!mj.isFile()) continue;
            try {
                JSONObject o = new JSONObject(read(mj));
                JSONObject srv = o.optJSONObject("mcpServers");
                if (srv == null) srv = o;
                java.util.Iterator<String> it = srv.keys();
                while (it.hasNext()) {
                    String name = it.next();
                    JSONObject s = srv.optJSONObject(name);
                    if (s == null) continue;
                    String url = s.optString("url", "");
                    String cmd = s.optString("command", "");
                    if (!url.isEmpty()) f.mcp.add(new String[]{name, "url", url});
                    else if (!cmd.isEmpty()) f.mcp.add(new String[]{name, "command", cmd});
                }
                if (!"Claude Code 插件".equals(f.kind)) f.kind = "通用（MCP 配置）";
            } catch (Throwable ignored) {}
        }

        // 6) 钩子定义：Claude Code 的 hooks.json → 统一事件
        File hj = new File(dir, "hooks/hooks.json");
        if (!hj.isFile()) hj = new File(dir, ".claude-plugin/hooks/hooks.json");
        if (!hj.isFile()) hj = new File(dir, "hooks.json");
        if (hj.isFile()) {
            try {
                JSONObject o = new JSONObject(read(hj));
                JSONObject hs = o.optJSONObject("hooks");
                if (hs == null) hs = o;
                java.util.Iterator<String> it = hs.keys();
                while (it.hasNext()) {
                    String raw = it.next();
                    String event = mapEvent(raw);
                    JSONArray items = hs.optJSONArray(raw);
                    if (event == null || items == null) continue;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject h = items.optJSONObject(i);
                        if (h == null) continue;
                        String matcher = h.optString("matcher", "*");
                        JSONArray inner = h.optJSONArray("hooks");
                        if (inner != null) {
                            for (int k = 0; k < inner.length(); k++) {
                                JSONObject c = inner.optJSONObject(k);
                                if (c == null) continue;
                                addHook(f, event, matcher, c.optString("command", ""), c.optInt("timeout", 5000));
                            }
                        } else {
                            addHook(f, event, matcher, h.optString("command", ""), h.optInt("timeout", 5000));
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 7) 只登记、不执行：收集脚本并算指纹
        f.scripts.addAll(collectScripts(dir));
        for (String rel : collectScriptFiles(dir)) {
            try {
                File sf = new File(dir, rel);
                f.scriptHashes.add(new String[]{rel, sha256(sf)});
            } catch (Throwable ignored) {}
        }

        return f;
    }

    /** 读一个 SKILL.md：frontmatter 的 name/description + 正文。 */
    public static JSONObject skillFrom(File md, String prefix) throws Exception {
        String text = read(md);
        String name = md.getParentFile() == null ? md.getName() : md.getParentFile().getName();
        String desc = "";
        String body = text;
        if (text.startsWith("---")) {
            int end = text.indexOf("\n---", 3);
            if (end > 0) {
                String head = text.substring(3, end);
                body = text.substring(text.indexOf("\n", end + 1) + 1);
                for (String line : head.split("\n")) {
                    String l = line.trim();
                    if (l.startsWith("name:")) name = unquote(l.substring(5).trim());
                    else if (l.startsWith("description:")) desc = unquote(l.substring(12).trim());
                }
            }
        }
        if (body.trim().length() < 20) return null;
        return skill(prefix + "." + slug(name), name, desc.isEmpty() ? firstLine(body) : desc, body);
    }

    public static List<JSONObject> mdDir(File dir, String sub, String prefix) {
        List<JSONObject> out = new ArrayList<>();
        File d = new File(dir, sub);
        if (!d.isDirectory()) return out;
        File[] fs = d.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            if (!f.isFile() || !f.getName().endsWith(".md")) continue;
            try {
                JSONObject o = skillFrom(f, prefix);
                if (o != null) out.add(o);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static JSONObject skill(String id, String name, String desc, String body) {
        try {
            return new JSONObject().put("id", id).put("name", name)
                    .put("desc", desc == null ? "" : desc).put("body", body);
        } catch (Throwable t) {
            return null;
        }
    }

    public static List<String> collectScripts(File dir) {
        List<String> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs == null) return out;
        for (File f : fs) {
            if (f.isDirectory()) {
                if ("node_modules".equals(f.getName()) || ".git".equals(f.getName())) continue;
                out.addAll(collectScripts(f));
                continue;
            }
            String n = f.getName().toLowerCase();
            if (n.equals("hooks.json") || n.endsWith(".sh") || n.endsWith(".js")
                    || n.endsWith(".mjs") || n.endsWith(".ts") || n.endsWith(".py")) {
                out.add(f.getName());
            }
        }
        return out;
    }

    public static List<File> find(File dir, String filename, int depth) {
        List<File> out = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs == null || depth <= 0) return out;
        for (File f : fs) {
            if (f.isFile() && f.getName().equals(filename)) out.add(f);
            else if (f.isDirectory()) {
                String n = f.getName();
                if ("node_modules".equals(n) || ".git".equals(n)) continue;
                out.addAll(find(f, filename, depth - 1));
            }
        }
        return out;
    }

    // ---------------- 小工具 ----------------

    public static String slug(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) sb.append(Character.toLowerCase(c));
            else if (c == '-' || c == '_' || c == '.') sb.append(c);
            else if (c > 127) sb.append(c);
        }
        String r = sb.toString();
        return r.isEmpty() ? "plugin" : (r.length() > 40 ? r.substring(0, 40) : r);
    }

    public static String unquote(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    public static String firstLine(String body) {
        for (String l : body.split("\n")) {
            String t = l.replace("#", "").trim();
            if (t.length() > 4) return t.length() > 80 ? t.substring(0, 80) + "…" : t;
        }
        return "";
    }

    public static String read(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    public static void write(File f, String s) throws Exception {
        File d = f.getParentFile();
        if (d != null && !d.isDirectory() && !d.mkdirs()) throw new Exception("建目录失败");
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(s.getBytes("UTF-8"));
        fo.close();
    }

    public static void unzip(File zip, File out) throws Exception {
        ZipFile zf = new ZipFile(zip);
        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
        long total = 0;
        final long cap = 512L * 1024 * 1024;   // 解压上限：防压缩炸弹把手机撑爆
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            // 导入的 zip 不可信：条目名带 ../ 或绝对路径（Zip Slip）一律丢弃
            if (!Zipx.safe(out, e.getName())) continue;
            File dst = new File(out, e.getName());
            if (e.isDirectory()) { //noinspection ResultOfMethodCallIgnored
                dst.mkdirs();
                continue;
            }
            //noinspection ResultOfMethodCallIgnored
            dst.getParentFile().mkdirs();
            InputStream in = zf.getInputStream(e);
            FileOutputStream fo = new FileOutputStream(dst);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) {
                total += n;
                if (total > cap) {
                    fo.close(); in.close(); zf.close();
                    throw new java.io.IOException("压缩包解压后超过 512MB，已中止");
                }
                fo.write(b, 0, n);
            }
            fo.close();
            in.close();
        }
        zf.close();
    }

    public static void wipe(File f) {
        try {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) wipe(k);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
    }



    // ---------------- 存储 ----------------

    static File dshHome(Context c) {
        File d = new File(c.getFilesDir(), "dsh");
        if (!d.isDirectory() && !d.mkdirs()) return d;
        return d;
    }

    /** 插件 id 能不能安全地当目录名用：拒绝 . / ..、路径分隔符、盘符、控制字符。 */
    public static boolean safeId(String id) {
        if (id == null) return false;
        String s = id.trim();
        if (s.isEmpty() || s.length() > 64) return false;
        if (s.equals(".") || s.equals("..")) return false;
        if (s.charAt(0) == '.' || s.charAt(s.length() - 1) == '.') return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 32 || ch == '/' || ch == '\\' || ch == ':') return false;
        }
        return true;
    }

    /** child 是否真的落在 parent 目录之内（规范化后比较）。 */
    static boolean inside(File parent, File child) {
        try {
            String p = parent.getCanonicalPath();
            String k = child.getCanonicalPath();
            return k.startsWith(p + File.separator);
        } catch (Throwable t) {
            return false;
        }
    }

    static File[] dshInstalledDirs(Context c) {
        File[] fs = dshHome(c).listFiles();
        if (fs == null) return new File[0];
        java.util.List<File> out = new java.util.ArrayList<>();
        for (File f : fs) if (f.isDirectory() && new File(f, "dsh.json").isFile()) out.add(f);
        return out.toArray(new File[0]);
    }


    // ---------------- 启动时恢复 ----------------

    static void dshRestore(Context c, File dir) {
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

        /** 实际交给 node 的入口（可能是 bundle 出来的单文件）。 */
        private File entry() {
            String r = def.optString("_entry", "");
            return r.isEmpty() ? dir : new File(dir, r);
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
            String out = runNodeWithDir(ctx.app(), entry().getAbsolutePath(), "--call", name(), a.toString());
            JSONObject r = lastJson(out);
            if (r == null) return "插件没有返回可解析的结果。原始输出：\n" + cut(out);
            JSONArray err = r.optJSONArray("errors");
            if (err != null && err.length() > 0) return "插件报错：" + err.optString(0);
            Object res = r.opt("result");
            return res == null ? "(插件没有返回值)" : String.valueOf(res);
        }
    }

    // ---------------- 工具 ----------------

    static final class DshProbeTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_probe"; }
        /**
         * probe 模式会把工作区里的任意目录交给 `node host.mjs`：host.mjs 直接 import 入口并
         * runPlugin —— 等于运行外部来源的脚本。必须按 code.exec 过闸（三档 CONFIRM + 后台硬拒），
         * 不能再挂 AUTO 的 shell（2026-12-26 审计 H-3）。
         */
        public String capability() { return "code.exec"; }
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
            // 复制到临时目录再跑：真实插件要往它旁边补 node_modules，
            // 不能往用户自己的目录里塞东西
            String ps = slug(src.getName());
            if (!safeId(ps)) return "错误：插件目录名不能当 id 用：" + src.getName();
            File probeRoot = new File(ctx.app().getFilesDir(), "probe");
            File tmp = new File(probeRoot, ps);
            if (!inside(probeRoot, tmp)) return "错误：非法插件目录名：" + src.getName();
            try {
                wipe(tmp);
                copyTree(src, tmp);
                dshProvideRuntime(ctx.app(), tmp);
            } catch (Throwable e) {
                return "准备临时目录失败：" + e;
            }
            String out = runNodeWithDir(ctx.app(), tmp.getAbsolutePath(), null);
            JSONObject r = lastJson(out);
            if (r == null) return "探针没有输出 JSON。原始输出：\n" + cut(out);
            return render(r);
        }
    }

    /** 读 manifest 里登记的 postinstall 命令（没有就空串）。 */
    static String dshPostinstallOf(Context c, String id) {
        if (!safeId(id)) return "";
        try {
            JSONObject m = new JSONObject(read(new File(dshHome(c), id + "/dsh.json")));
            return m.optString("postinstall", "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * 跑 postinstall。只在用户同意之后调用（开关 = 同意）。
     *
     * 没有 npm，所以直接把那条命令交给 sh：PATH 里带上我们的 node 和
     * 插件的 node_modules/.bin，cwd 设成插件目录。输出写回 manifest。
     */
    static String dshRunPostinstall(Context c, String id) {
        if (!safeId(id)) return "错误：非法插件 id：" + id;
        File home = dshHome(c);
        File manifest = new File(home, id + "/dsh.json");
        File plugin = new File(home, id + "/plugin");
        try {
            JSONObject m = new JSONObject(read(manifest));
            String cmd = m.optString("postinstall", "");
            if (cmd.isEmpty()) return "这个插件没有 postinstall 脚本";
            if (m.optBoolean("postinstallDone", false)) return "postinstall 之前已经跑过了（不重复执行）";

            File node = new File(Tools.dir(c), "bin/node");
            String path = new File(Tools.dir(c), "bin").getAbsolutePath()
                    + ":" + new File(plugin, "node_modules/.bin").getAbsolutePath()
                    + ":" + System.getenv("PATH");
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd);
            pb.directory(plugin);
            pb.environment().put("PATH", path);
            pb.environment().put("LD_LIBRARY_PATH", new File(Tools.dir(c), "lib").getAbsolutePath());
            pb.environment().put("HOME", c.getFilesDir().getAbsolutePath());
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            os.close();
            String out = read(proc, 120000);
            int code = proc.waitFor();

            m.put("postinstallDone", true).put("postinstallExit", code)
             .put("postinstallOut", cut(out));
            write(manifest, m.toString());
            return "postinstall 执行完毕（退出码 " + code + "）\n" + cut(out);
        } catch (Throwable e) {
            return "postinstall 执行失败：" + e;
        }
    }

    /** 卸一个已装的 Cordis 插件（工具与设置页共用）。 */
    public static String dshRemove(Context c, String id) {
        // id 直接拼进目录、随后递归删除：必须是合法的单个目录名，
        // 否则 id=".." 会把整个 files/ 清空（路径穿越 + 递归删除）。
        if (!safeId(id)) return "错误：非法插件 id：" + id;
        File home = dshHome(c);
        File dir = new File(home, id);
        if (!inside(home, dir)) return "错误：非法插件 id：" + id;
        if (!dir.isDirectory()) return "错误：没有这个插件：" + id;
        wipe(dir);
        Kernel.unregister("dsh:" + id);
        Agent.rebuildActiveTools();
        return "已卸载 DSH 插件：" + id + "（它的工具已从清单里移除）";
    }

    /** 卸载一个已装的 DSH 插件：删目录 + 注销它注册的工具。 */
    /** 手动跑一次已登记但没跑的 postinstall（同意之后用）。 */
    static final class DshPostinstallTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_postinstall"; }
        public String capability() { return "shell"; }
        public String description() {
            return "跑某个 DSH 插件的 postinstall 脚本（安装时只登记不执行）。"
                    + "这等于执行插件自带的安装脚本，确认过再用。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"},
                    new String[]{"插件 id"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            if (id.isEmpty()) return "错误：需要 id";
            // 不许绕过同意：包没开就说明用户还没允许它跑外部 Node 代码
            Kernel.Pkg pk = Kernel.pkg("dsh:" + id);
            if (pk == null) return "错误：没有装这个插件：" + id;
            if (!Kernel.isOn(ctx.app(), pk)) {
                return "还没同意。先到 设置 → 插件 →「DSH · " + id
                        + "」打开开关（那一步就是同意执行外部 Node 代码），再跑 postinstall。";
            }
            return dshRunPostinstall(ctx.app(), id);
        }
    }

    static final class DshRemoveTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_remove"; }
        public String capability() { return "fs.write"; }
        public String description() { return "卸载一个已安装的 DSH 插件：删掉目录，注销它注册的工具。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"},
                    new String[]{"插件 id（安装时报告里给的那个，比如 dsh-test）"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            if (id.isEmpty()) return "错误：需要 id";
            return dshRemove(ctx.app(), id);
        }
    }

    static final class DshInstallTool extends Kernel.PkgTool {
        public String name() { return "plugin_dsh_install"; }
        public String capability() { return "code.install"; }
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

            return dshInstallPlugin(c, src);
        }
    }

    /**
     * 真实插件都 import "@deepseek-ai/cordis"（裸模块名），而插件目录里没有
     * node_modules。这里把我们自带的容器复制进去，让它能解析到。
     *
     * 注意：插件看到的是"它自己那份 cordis"。Cordis 的 Service 只是往 ctx 上挂东西，
     * 不依赖 instanceof，所以两副本共存是能跑的（下面真插件验证过）。
     */
    static void dshProvideRuntime(Context c, File plugin) {
        File rt = runtime(c);
        File nm = new File(plugin, "node_modules/@deepseek-ai");
        if (!nm.isDirectory() && !nm.mkdirs()) return;
        // cordis 本体
        File target = new File(nm, "cordis");
        if (!new File(target, "lib/index.js").isFile()) {
            try {
                copyTree(new File(rt, "lib"), new File(target, "lib"));
                copyFile(new File(rt, "package.json"), new File(target, "package.json"));
            } catch (Throwable e) {
                android.util.Log.w("ARN", "补 cordis 失败：" + e);
            }
        }
        // cordis 自己的依赖
        File dep = new File(nm, "cosmokit/lib/index.js");
        if (!dep.isFile()) {
            try {
                copyTree(new File(rt, "node_modules/@deepseek-ai/cosmokit"),
                        new File(nm, "cosmokit"));
            } catch (Throwable e) {
                android.util.Log.w("ARN", "补 cosmokit 失败：" + e);
            }
        }
    }

    static void copyFile(File src, File dst) throws Exception {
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

    // ---------------- TS / 依赖：esbuild 合成一个可运行文件 ----------------

    /** 插件目录里最像入口的那个文件（用于判断要不要 bundle）。 */
    /** 上一次打包的经过，写进安装报告里（用户看得见，比日志可靠）。 */
    static String LAST_BUNDLE = "";

    static File dshEntryOf(File plugin) {
        for (String n : new String[]{"index.mjs", "index.js", "index.ts", "index.mts", "index.cjs",
                "main.mjs", "main.js", "main.ts", "lib/index.mjs", "lib/index.js", "lib/index.ts"}) {
            File f = new File(plugin, n);
            if (f.isFile()) return f;
        }
        try {
            JSONObject pkg = new JSONObject(read(new File(plugin, "package.json")));
            String m = pkg.optString("module", pkg.optString("main", ""));
            if (!m.isEmpty()) {
                File f = new File(plugin, m);
                if (f.isFile()) return f;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 要不要合成：TS 入口、带了 node_modules、或 package.json 里有依赖。 */
    static boolean dshNeedsBundle(File plugin) {
        File e = dshEntryOf(plugin);
        String n = e == null ? "" : e.getName().toLowerCase();
        if (n.endsWith(".ts") || n.endsWith(".mts") || n.endsWith(".cts")) return true;
        // 注意：我们自己补进去的 @deepseek-ai/cordis、cosmokit 不算"用户依赖"，
        // 否则每个插件都会被无谓地打包一遍。
        File nm = new File(plugin, "node_modules");
        if (nm.isDirectory()) {
            File[] kids = nm.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    String nmName = k.getName();
                    if (nmName.startsWith(".")) continue;
                    if (nmName.startsWith("@")) {
                        File[] scoped = k.listFiles();
                        if (scoped != null) {
                            for (File sk : scoped) {
                                String sn = sk.getName();
                                if (!"cordis".equals(sn) && !"cosmokit".equals(sn)) return true;
                            }
                        }
                        continue;
                    }
                    return true;
                }
            }
        }
        try {
            String pj = read(new File(plugin, "package.json"));
            if (pj.contains("\"dependencies\"") || pj.contains("\"peerDependencies\"")) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    /** esbuild 二进制（assets/esbuild，首次用时解出来并给执行权限）。 */
    static File esbuildRuntime(Context c) {
        int vc = 0;
        try { vc = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; }
        catch (Throwable ignored) {}
        File dir = new File(c.getFilesDir(), "esbuild-" + vc);
        File bin = new File(dir, "esbuild");
        if (bin.isFile() && bin.length() > 0) { bin.setExecutable(true); return bin; }
        try {
            copyAssets(c, "esbuild", dir);
            if (bin.isFile()) {
                bin.setExecutable(true);
                LAST_BUNDLE = "esbuild 已解出 " + bin.length() + " 字节";
                return bin;
            }
            LAST_BUNDLE = "esbuild 解出来不是文件：" + bin.getAbsolutePath();
        } catch (Throwable e) {
            LAST_BUNDLE = "解 esbuild 失败：" + e;
        }
        return null;
    }

    /** 把插件合成成单文件；不需要或做不到就返回 null（保持原样跑）。 */
    static File dshBundle(Context c, File plugin) {
        File cached = new File(plugin, ".arnes-bundle.mjs");
        File entry = dshEntryOf(plugin);
        if (cached.isFile() && entry != null && cached.lastModified() >= entry.lastModified()) return cached;
        if (entry == null) { LAST_BUNDLE = "找不到入口文件"; return null; }
        if (!dshNeedsBundle(plugin)) { LAST_BUNDLE = "不需要合成（纯 JS 无依赖）"; return null; }
        File esb = esbuildRuntime(c);
        if (esb == null) return null;   // 具体原因已在 LAST_BUNDLE 里
        try {
            StringBuilder cmd = new StringBuilder(quoted(esb.getAbsolutePath()))
                    .append(" ").append(quoted(entry.getAbsolutePath()))
                    .append(" --bundle --platform=node --format=esm --log-level=error")
                    // 真实 npm 依赖多是 CJS，里面的 require 在 ESM 作用域里没有定义，
                    // 不注入这一行就会报 "Dynamic require of \"util\" is not supported"
                    .append(" ").append(quoted("--banner:js=import{createRequire as __cr}from'module';"
                            + "const require=__cr(import.meta.url);"))
                    .append(" --outfile=").append(quoted(cached.getAbsolutePath()));
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", "-c", cmd.toString());
            pb.directory(plugin);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            OutputStream os = proc.getOutputStream();
            os.close();
            String out = read(proc, 120000);
            proc.waitFor();
            if (cached.isFile() && cached.length() > 0) {
                LAST_BUNDLE = "合成成功 " + cached.length() + " 字节";
                return cached;
            }
            LAST_BUNDLE = "esbuild 失败：" + cut(out);
        } catch (Throwable e) {
            LAST_BUNDLE = "esbuild 异常：" + e;
        }
        return null;
    }

    /** 装一个 Cordis 插件：复制、列工具、登记成包（默认关闭）。 */
    public static String dshInstallPlugin(Context c, File src) {
            String id = slug(src.getName());
            // slug 允许 '.'，所以路径 ".." 会得到 id=".."，dst 就变成 files/ 并先被 wipe —— 必须拒绝
            if (!safeId(id)) return "错误：插件目录名不能当 id 用：" + src.getName();
            File dst = new File(dshHome(c), id);
            if (!inside(dshHome(c), dst)) return "错误：非法插件 id：" + id;
            try {
                wipe(dst);
                File plugin = new File(dst, "plugin");
                copyTree(src, plugin);

                // 真实插件的 import 是裸模块名：先把容器补给它们
                dshProvideRuntime(c, plugin);

                // TS / 带依赖的插件先合成一个可运行的文件（能跑就不合）
                File bundled = dshBundle(c, plugin);
                String entryRel = bundled == null ? "" : bundled.getName();

                String out = runNodeWithDir(c,
                        (bundled != null ? bundled : plugin).getAbsolutePath(), "--list");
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
                for (int i = 0; i < keep.length(); i++) keep.optJSONObject(i).put("_entry", entryRel);
                String post = "";
                try {
                    JSONObject pkgj = new JSONObject(read(new File(plugin, "package.json")));
                    JSONObject sc = pkgj.optJSONObject("scripts");
                    if (sc != null) post = sc.optString("postinstall", "");
                } catch (Throwable ignored) {}

                JSONObject m = new JSONObject()
                        .put("id", id).put("name", src.getName())
                        .put("entry", entryRel).put("tools", keep)
                        .put("postinstall", post).put("postinstallDone", false);
                write(new File(dst, "dsh.json"), m.toString());

                register(c, id, src.getName(), plugin, keep);
                Kernel.setOn(c, "dsh:" + id, false);   // 默认关：打开 = 同意

                StringBuilder sb = new StringBuilder();
                sb.append("已安装 DSH 插件：").append(src.getName()).append("（").append(id).append("）\n");
                File entryNow = dshEntryOf(plugin);
                String how = bundled != null ? "已用 esbuild 合成单文件"
                        : (entryNow != null && entryNow.getName().toLowerCase().endsWith(".ts")
                            ? "TypeScript，由 node 剥离类型直接跑" : "原样运行（JS）");
                sb.append("运行方式：").append(how).append("\n");
                if (!LAST_BUNDLE.isEmpty()) sb.append("打包诊断：").append(LAST_BUNDLE).append("\n");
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
                if (!post.isEmpty()) {
                    sb.append("\n这个插件带 postinstall 脚本：\n  ").append(post)
                      .append("\n**现在没跑**。它会在你打开开关（同意执行外部 Node 代码）之后才执行，")
                      .append("跑完把输出记在这里。");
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
                    // 让 node 直接吃 .ts（只剥离类型，不做 enum 之类的转换）
                    .append(" --experimental-strip-types")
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

    /**
     * 读进程输出，最多等 timeoutMs。
     * 2026-12-26（代码 Medium）：以前超时只返回当前字符串、不销毁进程，调用方紧接着无超时 waitFor()
     * 会永久卡死工具线程（executeGuarded 660s 只是放弃等待，线程与子进程都泄漏）。
     * 现在超时就 destroyForcibly + 抛异常，调用方的 catch / 看门狗都能收尾。
     */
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
        if (t.isAlive() && !p.isAlive()) t.join(1500);   // 进程已退出：给读线程一点收尾时间
        if (t.isAlive()) {
            try { p.destroyForcibly(); } catch (Throwable ignored) {}
            try { t.join(500); } catch (InterruptedException ignored) {}
            throw new Exception("子进程超时（" + timeoutMs + "ms），已终止");
        }
        return sb.toString();
    }

    static String quoted(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    static String cut(String s) { return s == null ? "" : (s.length() > 600 ? s.substring(0, 600) + "…" : s); }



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

package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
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
        p.hint = "Claude Code / Codex / DSH → 一个入口全接（声明式导入 · 代码插件转装）";
        p.tools.add(new ImportTool());
        Kernel.register(p);
    }

    static final class ImportTool extends Kernel.PkgTool {
        public String name() { return "plugin_import"; }
        public String capability() { return "fs.write"; }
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
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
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
            while ((n = in.read(b)) > 0) fo.write(b, 0, n);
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
}

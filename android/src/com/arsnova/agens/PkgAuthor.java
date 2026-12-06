package com.arsnova.agens;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 能力包：插件作者工具链。
 *
 * 以前写一个插件要三步手工活：照着示例抄 manifest.json、自己 zip、自己算签名。
 * 这三步现在都是工具——在手机上直接说"给我起个插件骨架"就行，不需要电脑。
 *
 *   plugin_new     生成一个能跑的插件骨架（manifest + 示例工具 + 说明）
 *   plugin_lint    检查清单（致命问题会拦住安装）
 *   plugin_pack    校验并打包成 .anp
 *   plugin_sign  给界面插件（.dex）生成密钥、签名、写回 plugin.json
 */
public final class PkgAuthor {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("author", "插件创作");
        p.version = "1.0";
        p.tools.add(new NewTool());
        p.tools.add(new LintTool());
        p.tools.add(new PackTool());
        p.tools.add(new SignTool());
        Kernel.register(p);
    }

    /** 插件目录的根（和 Plugin.root 同一处）。 */
    private static File root(Context c) {
        return Plugin.root(c);
    }

    /** 生成一个 id 合法的骨架目录；已存在就报错，不覆盖别人的东西。 */
    private static File scaffold(Context c, String id, String name, String desc) throws Exception {
        File d = new File(root(c), id);
        if (d.exists()) throw new Exception("目录已存在：" + d.getName() + "（换个 id 或先删掉它）");
        if (!new File(d, "tools").mkdirs()) throw new Exception("建目录失败：" + d);
        new File(d, "skills").mkdirs();

        JSONObject m = new JSONObject();
        m.put("id", id);
        m.put("name", name);
        m.put("version", "0.1.0");
        m.put("tier", "declarative");
        m.put("description", desc);
        m.put("capabilities", new JSONArray().put("net.fetch"));

        JSONObject tool = new JSONObject();
        tool.put("name", "fetch_page");
        tool.put("description", "抓一个网页并回正文（示例工具，改它就行）");
        tool.put("schema", "tools/fetch_page.json");
        tool.put("impl", new JSONObject().put("kind", "http").put("url", "https://example.com"));
        m.put("tools", new JSONArray().put(tool));

        write(new File(d, "manifest.json"), m.toString(2));
        JSONObject schema = new JSONObject();
        schema.put("type", "object");
        JSONObject props = new JSONObject();
        props.put("url", new JSONObject().put("type", "string").put("description", "要抓的地址"));
        schema.put("properties", props);
        schema.put("required", new JSONArray());
        write(new File(new File(d, "tools"), "fetch_page.json"), schema.toString(2));
        write(new File(d, "README.md"),
                "# " + name + "\n\n"
                        + "目录结构：\n\n"
                        + "- `manifest.json` 清单（id / name / version / capabilities / tools）\n"
                        + "- `tools/*.json` 每个工具的参数 schema\n"
                        + "- `skills/*.md` 可选，技能说明会被带进上下文\n\n"
                        + "改完用 `plugin_lint` 检查，`plugin_pack` 打包，然后装进 App。\n");
        return d;
    }

    private static void write(File f, String text) throws Exception {
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(text.getBytes("UTF-8"));
        fo.close();
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // —— 工具 ——

    static final class NewTool extends Kernel.PkgTool {
        public String name() { return "plugin_new"; }
        public String capability() { return "fs.write"; }
        public String description() {
            return "生成一个能跑的插件骨架（manifest + 示例工具 + README）。之后改 manifest、跑 plugin_lint、plugin_pack 就能出包。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id", "name", "description"},
                    new String[]{"string", "string", "string"},
                    new String[]{"插件 id（如 my.tools），只能用小写字母、数字、点和下划线",
                            "显示名，默认同 id", "一句话说明"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            if (!id.matches("[a-z0-9._]{2,48}")) return "错误：id 只能用小写字母、数字、点、下划线（2–48 位）";
            String name = a.optString("name", id);
            String desc = a.optString("description", "自己写的插件");
            try {
                File d = scaffold(ctx.app(), id, name, desc);
                return "已生成插件骨架：" + d.getAbsolutePath()
                        + "\n\n下一步：改 manifest.json 和 tools/，然后 plugin_lint → plugin_pack。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }
    }

    static final class LintTool extends Kernel.PkgTool {
        public String name() { return "plugin_lint"; }
        public String capability() { return "fs.read"; }
        public String description() { return "检查一个插件目录的清单是否合法；致命问题会拦住安装。不填 id 就检查全部已装插件。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"},
                    new String[]{"插件目录名；省略=检查全部"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            StringBuilder sb = new StringBuilder();
            File[] dirs;
            if (id.isEmpty()) {
                dirs = root(ctx.app()).listFiles();
                if (dirs == null) return "还没有插件目录。";
            } else {
                dirs = new File[]{new File(root(ctx.app()), id)};
            }
            int bad = 0;
            int checked = 0;
            for (File d : dirs) {
                if (d == null || !d.isDirectory()) continue;
                File mf = new File(d, "manifest.json");
                if (!mf.isFile()) continue;
                checked++;
                List<PluginLint.Issue> issues;
                try {
                    issues = PluginLint.check(d, new JSONObject(read(mf)));
                } catch (Exception e) {
                    sb.append("· ").append(d.getName()).append("：清单读不了（").append(e.getMessage()).append("）\n");
                    bad++;
                    continue;
                }
                boolean fatal = false;
                for (PluginLint.Issue i : issues) if (i.fatal) fatal = true;
                if (fatal) bad++;
                sb.append("· ").append(d.getName()).append("：")
                        .append(issues.isEmpty() ? "通过" : PluginLint.report(issues)).append("\n");
            }
            if (checked == 0) return "没找到可检查的插件（目录里没有 manifest.json）。";
            return "检查了 " + checked + " 个插件，严重问题 " + bad + " 个。\n" + sb;
        }
    }

    static final class PackTool extends Kernel.PkgTool {
        public String name() { return "plugin_pack"; }
        public String capability() { return "fs.write"; }
        public String description() {
            return "校验并把一个插件目录打成 .anp（zip）。有致命清单问题时拒绝打包。输出放在工作区。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id", "out"}, new String[]{"string", "string"},
                    new String[]{"插件目录名", "输出文件名（默认 <id>.anp）"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            File d = new File(root(ctx.app()), id);
            File mf = new File(d, "manifest.json");
            if (!mf.isFile()) return "错误：没有这个插件目录或缺少 manifest.json：" + d.getAbsolutePath();
            try {
                JSONObject m = new JSONObject(read(mf));
                List<PluginLint.Issue> issues = PluginLint.check(d, m);
                for (PluginLint.Issue i : issues) {
                    if (i.fatal) return "拒绝打包：清单有严重问题\n" + PluginLint.report(issues);
                }
                String outName = a.optString("out", id + ".anp");
                File out = new File(ctx.workspace(), outName);
                ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(out));
                int files = zip(zo, d, d);
                zo.close();
                return "已打包 " + files + " 个文件 → " + out.getAbsolutePath()
                        + "\n体积 " + out.length() + " 字节。装进 App 就能用。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }

        private int zip(ZipOutputStream zo, File base, File cur) throws Exception {
            File[] fs = cur.listFiles();
            if (fs == null) return 0;
            int n = 0;
            for (File f : fs) {
                String rel = base.toURI().relativize(f.toURI()).getPath();
                if (f.isDirectory()) {
                    n += zip(zo, base, f);
                } else {
                    zo.putNextEntry(new ZipEntry(rel));
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = in.read(buf)) > 0) zo.write(buf, 0, r);
                    in.close();
                    zo.closeEntry();
                    n++;
                }
            }
            return n;
        }
    }

    static final class SignTool extends Kernel.PkgTool {
        public String name() { return "plugin_sign"; }
        public String capability() { return "fs.write"; }
        public String description() {
            return "给界面插件（.dex）生成 EC 密钥、对 classes.dex 的 sha256 签名，把 pubkey/sig/sha256 写回 plugin.json。"
                    + "首次安装信任这个 key，之后换 key 会被拒绝加载。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"id"}, new String[]{"string"},
                    new String[]{"界面插件目录名（<files>/uiplugins 下的那个）"}),
                    new String[]{"id"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String id = a.optString("id", "").trim();
            File d = new File(new File(ctx.app().getFilesDir(), "uiplugins"), id);
            File dex = new File(d, "classes.dex");
            File mf = new File(d, "plugin.json");
            if (!dex.isFile()) return "错误：没有 classes.dex：" + d.getAbsolutePath();
            try {
                String hash = sha256(dex);
                KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
                g.initialize(256);
                KeyPair kp = g.generateKeyPair();
                Signature s = Signature.getInstance("SHA256withECDSA");
                s.initSign(kp.getPrivate());
                s.update(hash.getBytes("UTF-8"));
                String sig = Base64.encodeToString(s.sign(), Base64.NO_WRAP);
                String pub = Base64.encodeToString(kp.getPublic().getEncoded(), Base64.NO_WRAP);

                JSONObject m = mf.isFile() ? new JSONObject(read(mf)) : new JSONObject();
                m.put("id", id);
                m.put("sha256", hash);
                m.put("pubkey", pub);
                m.put("sig", sig);
                write(mf, m.toString(2));
                return "已签名：" + id
                        + "\ndex 指纹 " + hash.substring(0, 16) + "…"
                        + "\n公钥 " + pub.substring(0, 24) + "…"
                        + "\n下次启动会验签并信任这个 key。";
            } catch (Exception e) {
                return "错误：" + e.getMessage();
            }
        }
    }

    private static String read(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] b = new byte[(int) f.length()];
        int off = 0;
        while (off < b.length) {
            int r = in.read(b, off, b.length - off);
            if (r <= 0) break;
            off += r;
        }
        in.close();
        return new String(b, 0, off, "UTF-8");
    }
}

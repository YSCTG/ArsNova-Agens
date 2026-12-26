package com.arsnova.agens;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * 零依赖的 .anp 装载器（只做 T0 声明式）。
 *
 * 一个插件 = 一个目录：manifest.json + tools/*.json（可选）+ skills/*.md（可选）。
 * 插件**不跑任意代码**，工具实现只有三种声明式动作：
 *   http  —— GET 一个地址（支持 {arg} 占位）
 *   app   —— 用 Intent 拉起一个包
 *   file  —— 读工作区里的一个文件
 *
 * 装载时做两件事：校验 capabilities 必须是 Policy 认识的档位；工具名不许撞内置工具。
 * 这两条决定了插件不能给自己加权限 —— 它只能申请既有能力，而既有能力都要过同一个闸门。
 */
public final class Plugin {

    /** html 类插件的返回值前缀：Agent 看到它就把后面的内容渲染成卡片。 */
    public static final String RENDER_PREFIX = "\u0001HTML_CARD\u0001";

    public interface Gate {
        /** 走 Agent 的策略闸门：能力不可用/被拒都会返回 false。 */
        boolean allow(String cap, String target);
    }

    public final String id;
    public final String name;
    public final String version;
    public final List<String> capabilities = new ArrayList<>();
    public final JSONArray tools = new JSONArray();
    /** 插件自带的技能（skills 数组）。.anp 目录里的 skills/*.md 也会被装进来。 */
    public final JSONArray skills = new JSONArray();
    /** 插件自带的界面面板（manifest 的 ui.panels）。 */
    public final JSONArray panels = new JSONArray();
    public final File dir;

    /** 原始 manifest（注册贡献时要用）。 */
    public final JSONObject manifest;

    private Plugin(File dir, JSONObject manifest) {
        this.manifest = manifest;
        this.dir = dir;
        this.id = manifest.optString("id", dir.getName());
        this.name = manifest.optString("name", id);
        this.version = manifest.optString("version", "0");
        JSONArray caps = manifest.optJSONArray("capabilities");
        if (caps != null) {
            for (int i = 0; i < caps.length(); i++) capabilities.add(caps.optString(i));
        }
        JSONObject ui = manifest.optJSONObject("ui");
        JSONArray pn = ui == null ? null : ui.optJSONArray("panels");
        if (pn != null) {
            for (int i = 0; i < pn.length(); i++) {
                JSONObject o = pn.optJSONObject(i);
                if (o != null) panels.put(o);
            }
        }
        JSONArray sk = manifest.optJSONArray("skills");
        if (sk != null) {
            for (int i = 0; i < sk.length(); i++) {
                JSONObject o = sk.optJSONObject(i);
                if (o != null) skills.put(o);
            }
        }
        JSONArray ts = manifest.optJSONArray("tools");
        if (ts != null) {
            for (int i = 0; i < ts.length(); i++) {
                JSONObject t = ts.optJSONObject(i);
                if (t != null) tools.put(t);
            }
        }
    }


    /** 所有已装插件带来的技能（会被 Skill.all 合并进目录）。 */


    public static List<JSONObject> allSkills(Context c) { return allSkills(c, true); }

    /** includeLab=false 时不合并实验室插件（scope=lab）的技能：隔离要一致，
     *  否则 Agens Mode 里看不到 lab 的工具、却能看到它的技能。 */
    public static List<JSONObject> allSkills(Context c, boolean includeLab) {
        List<JSONObject> out = new ArrayList<>();
        for (Plugin p : installed(c)) {
            if (!isOn(c, p.id)) continue;      // 开关关掉就不进目录
            if (!includeLab && "lab".equals(p.scope())) continue;
            for (int i = 0; i < p.skills.length(); i++) {
                JSONObject o = p.skills.optJSONObject(i);
                if (o != null) out.add(o);
            }
        }
        return out;
    }

    /** 出处：移植的写仓库名，自己写的写 written；空表示没写。人提升时靠它判断该不该信。 */
    public String source() {
        return manifest.optString("source", "").trim();
    }

    /** 作用域：lab = ArsNova Mode 的实验室产物，只在那个模式里加载；其余一律 user。 */
    public String scope() {
        String s = manifest.optString("scope", "user").trim();
        return "lab".equals(s) ? "lab" : "user";
    }

    /** 把插件在 lab / user 之间搬（只改 manifest 里的 scope 一个字段）。 */
    public static boolean setScope(Context c, String id, String scope) {
        for (Plugin p : installed(c)) {
            if (!p.id.equals(id)) continue;
            try {
                p.manifest.put("scope", scope);
                write(new File(p.dir, "manifest.json"), p.manifest.toString());
                Skill.invalidate();
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
        return false;
    }

    /** 删掉一个插件目录（实验室里"丢掉"用）。 */
    public static boolean remove(Context c, String id) {
        for (Plugin p : installed(c)) {
            if (!p.id.equals(id)) continue;
            wipe(p.dir);
            Skill.invalidate();
            return true;
        }
        return false;
    }

    private static void wipe(File f) {
        try {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) wipe(k);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
    }

    public static File root(Context c) {
        File d = new File(c.getFilesDir(), "plugins");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** 扫已安装插件；解析失败或能力非法的直接跳过（失败即关闭）。 */
    public static List<Plugin> installed(Context c) {
        List<Plugin> out = new ArrayList<>();
        File[] dirs = root(c).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File mf = new File(d, "manifest.json");
            if (!mf.isFile()) continue;
            try {
                String text = read(mf);
                JSONObject m = new JSONObject(text);
                Plugin p = new Plugin(d, m);
                if (!p.valid()) continue;
                out.add(p);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 把这个插件的界面/工具贡献注册进注册表（启用时调用）。 */
    public void registerContributions(Context c) {
        Ext.unregisterPlugin(id);
        int n = Ext.registerFromManifest(c, id, manifest);
        // 插件声明的 tools 也进扩展点，宿主能统一列出来（模型侧仍走 Plugin.call）
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.optJSONObject(i);
            if (t == null) continue;
            String tn = t.optString("name", "");
            if (tn.isEmpty()) continue;
            Ext.register(new Ext.Contribution(id + ":tool:" + tn, id, Ext.TOOL,
                    tn, t.optString("description", ""), t, null));
            n++;
        }
        android.util.Log.i("Ext", "插件 " + id + " 注册了 " + n + " 个贡献");
    }

    private boolean valid() {
        // 用校验器判断：致命项为 0 才装载。宁可拒绝，也不要装上一个"看起来在、其实调不动"的工具。
        for (PluginLint.Issue is : PluginLint.check(dir, manifest)) {
            if (is.fatal) return false;
        }
        return true;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(tools.length()).append(" 个工具");
        if (skills.length() > 0) sb.append(" · ").append(skills.length()).append(" 个技能");
        if (panels.length() > 0) sb.append(" · ").append(panels.length()).append(" 个面板");
        if (!capabilities.isEmpty()) {
            sb.append(" · ").append(android.text.TextUtils.join(" ", capabilities));
        }
        return sb.toString();
    }

    // ---------------- 内置能力开关 ----------------

    /** 内置能力也按"插件"对待：可开可关，开关在插件面板里，改完开新会话生效。 */
    /**
     * 内置能力开关 → 内核包 id。
     *
     * 以前这里是独立的布尔（plug_on_builtin.xxx），内核里又有一份包开关——
     * 同一件事两套开关。现在统一到内核：这些老 id 只是别名。
     * 没列在这里的内置项仍然走老的布尔（它们暂时没有对应的包）。
     */
    private static final String[][] BUILTIN_PKG = {
            {"builtin.subagent",   "agent"},
            {"builtin.web_search", "web"},
            {"builtin.loop",       "loop"},
            {"builtin.terminal",   "shell"},
            {"builtin.agent_team", "team"},
            {"builtin.devtools",   "devtools"},
            {"builtin.render",     "media"},
            {"builtin.skills",     "skills"},
    };

    /** 老的内置 id 对应的内核包；没有就返回 null。 */
    private static String pkgOfBuiltin(String id) {
        for (String[] m : BUILTIN_PKG) if (m[0].equals(id)) return m[1];
        return null;
    }

    public static final String[][] BUILTINS = {
            {"builtin.subagent",   "子智能体",   "独立上下文跑一件事，只回结论"},
            {"builtin.web_search", "网页搜索",   "Bing RSS，返回标题 + 链接"},
            {"builtin.loop",       "agent 循环", "同一件事反复做，见「完成」即停"},
            {"builtin.terminal",   "终端",       "/system/bin/sh（app 身份）"},
            {"builtin.agent_team", "智能体团队", "并行派多个 teammate，共享工作区"},
            {"builtin.devtools",   "开发者工具", "诊断信息 / 导出会话"},
            {"builtin.render",     "预览渲染",   "把 HTML / 网页渲染成卡片"},
            {"builtin.skills",     "ArsNova Workflow", "工作流全面优化"},
    };

    public static boolean isOn(Context c, String id) {
        if (id == null) return false;
        // 运行时用 bare id（p.id）调，界面开关用 "anp:"+id 调 —— 统一按 bare id 读，
        // 这样迁移把插件默认停用（plug_on_<bare>=false）后在界面里重新启用才能真正生效（自审发现）。
        String bare = id.startsWith("anp:") ? id.substring(4) : id;
        String pkg = pkgOfBuiltin(bare);
        if (pkg != null) {
            Kernel.Pkg p = Kernel.pkg(pkg);
            if (p != null) return Kernel.isOn(c, p);
        }
        return Prefs.get(c).getBoolean("plug_on_" + bare, Prefs.get(c).getBoolean("plug_on_" + id, true));
    }

    public static void setOn(Context c, String id, boolean on) {
        if (id == null) return;
        String bare = id.startsWith("anp:") ? id.substring(4) : id;
        String pkg0 = pkgOfBuiltin(bare);
        if (pkg0 != null && Kernel.pkg(pkg0) != null) {
            Kernel.setOn(c, pkg0, on);   // 一处开关：内核是唯一真相
            return;
        }
        android.content.SharedPreferences.Editor ed = Prefs.get(c).edit().putBoolean("plug_on_" + bare, on);
        if (!bare.equals(id)) ed.putBoolean("plug_on_" + id, on);   // 两套键都写，读写永远一致
        ed.apply();
        // 贡献实时跟着开关走：关掉就注销，打开就重新注册（都按 bare id，和注册时一致）
        if (!on) {
            Ext.unregisterPlugin(bare);
        } else {
            for (Plugin p : installed(c)) {
                if (p.id.equals(bare)) p.registerContributions(c);
            }
        }

        // 内核里也有同名包：一处开关，两处一致
        String pkgId = id.startsWith("anp:") ? id : "anp:" + id;
        Kernel.setOn(c, pkgId, on);
    }

    public static int enabledCount(Context c) {
        int n = 0;
        for (String[] b : BUILTINS) if (isOn(c, b[0])) n++;
        return n;
    }
    // ---------------- 装载 / 卸载 ----------------

    public static void uninstall(Context c, String id) {
        File d = new File(root(c), id);
        deleteTree(d);
    
        // 卸载 = 从内核注册表里也移除（不只是删目录）
        Kernel.unregister(id.startsWith("anp:") ? id : "anp:" + id);
        SettingsActivity.rebuildToolsQuietly();
    }

    private static void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /**
     * 内置示例插件：不用 adb push，装完就能看到"插件是怎么写出来的"。
     * 同时它也是装载器的活体测试用例。
     */

    /**
     * 老版本的示例插件没有 ui.panels（面板是后加的）。
     * 检测到就重装一次，让老用户也能在抽屉里看到「插件面板」入口。
     * 只处理 id == sample.quick 这一个，不动用户自己装的插件。
     */
    public static void migrateSample(Context c) {
        try {
            File d = new File(root(c), "sample.quick");
            File mf = new File(d, "manifest.json");
            if (!mf.isFile()) return;                 // 没装过示例就不管
            String text = read(mf);
            JSONObject m = new JSONObject(text);
            // 用世代号判断，避免每加一个字段就得改条件
            if (m.optInt("gen", 0) >= 4) return;
            // 备份用户可能的改动？示例插件是自带的，直接重建
            deleteDir(d);
            installSample(c);
        } catch (Throwable ignored) {}
    }

    private static void deleteDir(File f) {
        File[] items = f.listFiles();
        if (items != null) {
            for (File i : items) {
                if (i.isDirectory()) deleteDir(i);
                else {
                    //noinspection ResultOfMethodCallIgnored
                    i.delete();
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }


    /**
     * 热重载：清掉所有插件贡献 → 重新扫目录 → 重新注册。
     * 返回重新注册的贡献总数（0 表示没有插件）。
     *
     * 注意：模型的工具表在**建会话时**生成，所以重载后已有的会话里看不到新工具；
     * 但界面上的侧栏/设置项会立即刷新（注册表有监听）。
     */
    public static int reload(Context c) {
        migrateSample(c);          // 先把旧版示例插件升级掉，再重扫
        int n = 0;
        java.util.List<Plugin> list = installed(c);
        for (Plugin p : list) {
            Ext.unregisterPlugin(p.id);
        }
        for (Plugin p : list) {
            if (isOn(c, p.id)) {
                p.registerContributions(c);
                n++;
            }
        }
        Skill.invalidate();       // 技能目录里也含插件带来的技能
        return n;
    }

    public static String installSample(Context c) {
        try {
            File d = new File(root(c), "sample.quick");
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            new File(d, "tools").mkdirs();
            new File(d, "skills").mkdirs();

            JSONObject m = new JSONObject();
            m.put("id", "sample.quick");
            m.put("name", "快捷入口（示例）");
            m.put("version", "0.1.0");
            m.put("gen", 4);   // 示例插件世代号：迁移靠它判断要不要重建
            m.put("tier", "declarative");
            m.put("capabilities", new JSONArray().put("net.fetch").put("app.launch"));

            JSONObject t1 = new JSONObject();
            t1.put("name", "fetch_example_page");
            t1.put("schema", "tools/fetch_example_page.json");
            t1.put("impl", new JSONObject().put("kind", "http").put("url", "https://example.com"));

            JSONObject t2 = new JSONObject();
            t2.put("name", "open_wifi_settings");
            t2.put("schema", "tools/open_wifi_settings.json");
            t2.put("impl", new JSONObject().put("kind", "app").put("package", "com.android.settings"));

            m.put("tools", new JSONArray().put(t1).put(t2));

            // 示例面板：证明插件能画自己的界面（抽屉里会多出一个入口）
            JSONObject panel = new JSONObject();
            panel.put("id", "hello");
            panel.put("title", "示例面板");
            panel.put("html", "<div style=\"font-family:sans-serif;padding:16px\">"
                    + "<h2 style=\"margin:0 0 6px\">插件画的界面</h2>"
                    + "<p style=\"color:#666;margin:0 0 14px\">这块 HTML 来自插件，不是 App 原生代码。</p>"
                    + "<div style=\"background:#eef4ff;border-radius:12px;padding:14px\">"
                    + "<div style=\"font-size:12px;color:#666\">工作区条目</div>"
                    + "<div id=\"n\" style=\"font-size:28px;font-weight:600\">…</div></div>"
                    + "<div style=\"margin-top:12px\"><button id=\"b\" style=\"padding:9px 15px;"
                    + "border:0;border-radius:9px;background:#2563eb;color:#fff\">写一个文件试试</button></div>"
                    + "<div id=\"t\" style=\"margin-top:12px;color:#2563eb\"></div>"
                    + "<script>try{document.getElementById('n').textContent="
                    + "JSON.parse(Agens.listFiles('')).length}catch(e){}"
                    + "document.getElementById('b').onclick=function(){"
                    + "Agens.writeFile('panel-demo.txt','来自插件面板');"
                    + "document.getElementById('t').textContent='已写入 workspace/panel-demo.txt';"
                    + "Agens.toast('写入成功');};</script></div>");
            // 扩展点声明：面板 + 一条侧栏条目（宿主统一渲染）
            JSONObject con = new JSONObject();
            con.put("panel", new JSONArray().put(panel));
            JSONObject side = new JSONObject();
            side.put("id", "openHello");
            side.put("label", "示例面板");
            side.put("subtitle", "插件贡献的侧栏条目");
            side.put("action", new JSONObject().put("type", "panel").put("panel", "hello"));
            con.put("sidebar", new JSONArray().put(side));
            // 设置页也贡献一行（走 settings 扩展点）
            JSONObject setRow = new JSONObject();
            setRow.put("id", "setHello");
            setRow.put("label", "示例插件设置");
            setRow.put("subtitle", "插件贡献的设置行");
            setRow.put("action", new JSONObject().put("type", "toast")
                    .put("text", "这是插件贡献的设置项"));
            con.put("settings", new JSONArray().put(setRow));
        JSONObject pr = new JSONObject();
        pr.put("id", "hint");
        pr.put("text", "需要演示插件能力时，可以让用户打开侧栏的「示例面板」看效果。");
        con.put("prompt", new JSONArray().put(pr));
        // 消息装饰：匹配到含"插件"的助手消息时加一枚标签
        JSONObject deco = new JSONObject();
        deco.put("id", "deco");
        deco.put("label", "插件相关");
        deco.put("match", new JSONObject().put("role", "assistant").put("contains", "插件"));
        con.put("message", new JSONArray().put(deco));
        // 工具卡样式：把 fs_write 这行改个说法 + 图标
        JSONObject ts = new JSONObject();
        ts.put("id", "writeStyle");
        ts.put("tool", "fs_write");
        ts.put("label", "写文件");
        ts.put("icon", "✎");
        ts.put("color", "#2563eb");
        con.put("toolstyle", new JSONArray().put(ts));
        // 面板桥允许调用的只读工具（白名单，缺省为空）
        JSONObject bridge = new JSONObject();
        bridge.put("tools", new JSONArray().put("fs_list").put("fs_read").put("dev_info"));
        m.put("bridge", bridge);
            m.put("contributes", con);

            JSONObject ui = new JSONObject();
            ui.put("panels", new JSONArray().put(panel));
            m.put("ui", ui);
            write(new File(d, "manifest.json"), m.toString(2));

            JSONObject s1 = new JSONObject();
            s1.put("type", "object");
            s1.put("properties", new JSONObject());
            write(new File(d, "tools/fetch_example_page.json"), s1.toString(2));

            JSONObject s2 = new JSONObject();
            s2.put("type", "object");
            s2.put("properties", new JSONObject());
            write(new File(d, "tools/open_wifi_settings.json"), s2.toString(2));

            write(new File(d, "skills/sample.md"),
                    "# 快捷入口（示例插件）\n\n"
                  + "- `fetch_example_page`：抓 example.com 的正文，用来验证网络能力。\n"
                  + "- `open_wifi_settings`：直接跳到系统设置，用来验证 Intent 能力。\n");
            return null;
        } catch (Exception e) {
            return "安装失败：" + e.getMessage();
        }
    }

    // ---------------- 执行 ----------------

    /** 找到工具并执行。找不到返回 null，交给上层报"没有这个工具"。 */
    public static String call(Context c, List<Plugin> plugins, String toolName, JSONObject args, Gate gate) {
        for (Plugin p : plugins) {
            for (int i = 0; i < p.tools.length(); i++) {
                JSONObject t = p.tools.optJSONObject(i);
                if (t == null) continue;
                if (!toolName.equals(t.optString("name"))) continue;
                JSONObject impl = t.optJSONObject("impl");
                if (impl == null) return "错误：插件工具没有 impl";
                String kind = impl.optString("kind", "");
                try {
                    if ("http".equals(kind)) {
                        String url = subst(impl.optString("url", ""), args);
                        if (url.isEmpty()) return "错误：插件没给 url";
                        if (!gate.allow("net.fetch", p.name)) return "用户拒绝了插件的网络请求";
                        return httpGet(url);
                    }
                    if ("app".equals(kind)) {
                        String pkg = impl.optString("package", "");
                        if (!gate.allow("app.launch", pkg)) return "用户拒绝了插件的启动请求";
                        Intent i2 = c.getPackageManager().getLaunchIntentForPackage(pkg);
                        if (i2 == null) return "错误：找不到可启动的应用 " + pkg;
                        i2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        c.startActivity(i2);
                        return "已请求启动 " + pkg;
                    }
                    if ("file".equals(kind)) {
                        // 和 http 一样要支持 {arg} 占位，否则模板路径永远读不到
                        String path = subst(impl.optString("path", ""), args);
                        if (!gate.allow("fs.read", path)) return "用户拒绝了插件的读取请求";
                        File f = new File(Ws.active(c), path);
                        if (!f.isFile()) return "错误：工作区里没有 " + path;
                        String text = read(f);
                        return text.length() > 8000 ? text.substring(0, 8000) + "\n…已截断" : text;
                    }
                    if ("html".equals(kind)) {
                        // 插件画界面：把 html 模板里的 {arg} 替换掉，交给上层渲染成卡片
                        String html = subst(impl.optString("html", ""), args);
                        if (html.isEmpty()) return "错误：html 插件没给 html";
                        if (html.length() > 200000) return "错误：HTML 太大（上限 200KB）";
                        return RENDER_PREFIX + html;
                    }
                    if ("python".equals(kind)) {
                        // 差距弥补：让插件能写自己的代码（内嵌 CPython 3.14）
                        // 能力名必须和 Policy 认识的一致：外部来源脚本走 code.exec（三档模式都要求确认）。
                        // 以前这里写的是 "python"，Policy.cap() 不认识 → 永远 deny；
                        // 后来改成 "shell" 又太松——shell 在常规/自动模式是 AUTO，等于不确认。
                        if (!gate.allow("code.exec", p.name)) return "用户拒绝了插件的代码执行请求";
                        if (!Python.available(c)) {
                            return "错误：这台设备上没有可用的 Python 运行时";
                        }
                        String code = impl.optString("code", "");
                        if (code.isEmpty()) {
                            String rel = impl.optString("script", "");
                            if (rel.isEmpty()) return "错误：python 插件需要 code 或 script";
                            File f = new File(p.dir == null ? Ws.active(c) : p.dir, rel);
                            if (!f.isFile()) return "错误：找不到脚本 " + rel;
                            code = read(f);
                        }
                        // 约定：脚本里用 ARGS 这个 dict 拿参数，print 的内容就是返回值
                        StringBuilder sb = new StringBuilder();
                        sb.append("import json as _json, os, sys\n");
                        sb.append("WS = ").append(quote(Ws.active(c).getAbsolutePath())).append("\n");
                        sb.append("PLUGIN_DIR = ").append(quote(
                                (p.dir == null ? Ws.active(c) : p.dir).getAbsolutePath())).append("\n");
                        sb.append("ARGS = _json.loads(").append(quote(args.toString())).append(")\n");
                        sb.append("def emit(*a):\n");
                        sb.append("    print(*a, flush=True)\n");
                        // 工作区内的读写与抓网页：约定只碰 WS 里面的路径
                        sb.append("def _wp(rel):\n");
                        sb.append("    p = rel if os.path.isabs(rel) else os.path.join(WS, rel)\n");
                        sb.append("    ap = os.path.abspath(p)\n");
                        sb.append("    if not ap.startswith(os.path.abspath(WS)):\n");
                        sb.append("        raise ValueError('只能读写工作区里的文件: ' + rel)\n");
                        sb.append("    return ap\n");
                        sb.append("def read_file(rel, encoding='utf-8'):\n");
                        sb.append("    with open(_wp(rel), 'r', encoding=encoding) as f:\n");
                        sb.append("        return f.read()\n");
                        sb.append("def write_file(rel, text):\n");
                        sb.append("    p = _wp(rel)\n");
                        sb.append("    d = os.path.dirname(p)\n");
                        sb.append("    if d and not os.path.isdir(d): os.makedirs(d)\n");
                        sb.append("    with open(p, 'w', encoding='utf-8') as f:\n");
                        sb.append("        f.write(str(text))\n");
                        sb.append("    return rel\n");
                        sb.append("def http_get(url, timeout=20):\n");
                        sb.append("    import urllib.request\n");
                        sb.append("    req = urllib.request.Request(url, headers={'User-Agent': 'ArsNovaAgens'})\n");
                        sb.append("    with urllib.request.urlopen(req, timeout=timeout) as r:\n");
                        sb.append("        return r.read().decode('utf-8', 'replace')\n");
                        sb.append(code).append("\n");
                        Python.Result r = Python.run(c, sb.toString(), 30000);
                        String out = r.out == null ? "" : r.out.trim();
                        if (out.isEmpty()) {
                            return r.code == 0 ? "（插件没有输出）"
                                               : ("错误：Python 退出码 " + r.code);
                        }
                        return out.length() > 8000 ? out.substring(0, 8000) + "\n…已截断" : out;
                    }
                    return "错误：不支持的 impl.kind = " + kind;
                } catch (Exception e) {
                    return "错误：" + e.getMessage();
                }
            }
        }
        return null;
    }

    /** 路径规范化后必须仍在活动工作区内。 */
    public static boolean insideWorkspace(android.content.Context c, File f) {
        try {
            String base = Ws.active(c).getCanonicalPath();
            String p = f.getCanonicalPath();
            return p.equals(base) || p.startsWith(base + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    private static String subst(String template, JSONObject args) {
        String out = template;
        if (args == null) return out;
        java.util.Iterator<String> keys = args.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            out = out.replace("{" + k + "}", args.optString(k, ""));
        }
        return out;
    }

    private static String httpGet(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "ArsNovaAgens-plugin/0.1");
            int code = c.getResponseCode();
            java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                    if (sb.length() > 20000) break;
                }
                r.close();
            }
            return "HTTP " + code + "\n" + sb;
        } finally {
            //noinspection ThrowFromFinallyBlock
            c.disconnect();
        }
    }

    // ---------------- 文件小工具 ----------------

    public static String readText(File f) throws Exception { return read(f); }

    private static String read(File f) throws Exception {
        java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.FileReader(f));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }

    private static void write(File f, String s) throws Exception {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        FileWriter w = new FileWriter(f);
        w.write(s);
        w.close();
    }

    /** 把字符串转成 Java 字符串字面量（用来把 JSON 塞进 Python 代码里）。 */
    public static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '\\': b.append("\\\\"); break;
                case '"': b.append("\\\""); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        return b.append("\"").toString();
    }

}

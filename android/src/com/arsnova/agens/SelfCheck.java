package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 端上自检：不需要电脑、不需要网络，直接在手机上验证关键路径。
 *
 * 为什么要有它：这个项目没有 AndroidX、没有 Gradle，也就没有现成的测试框架。
 * 但"没法写单元测试"是借口——真正需要验证的东西（OOXML 结构、媒体文件头、
 * 工作区读写、会话落盘）都能在这里断言。
 *
 * 用法：工具 dev_selfcheck，或者在设置里点一下。
 */
public final class SelfCheck {

    private SelfCheck() {}

    /** 一条检查的结果。 */
    public static final class Item {
        public final String name;
        public final boolean ok;
        public final String detail;

        Item(String name, boolean ok, String detail) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
        }
    }

    public static List<Item> run(Context c) {
        List<Item> out = new ArrayList<>();
        File dir = new File(c.getCacheDir(), "selfcheck");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        clean(dir);

        checkMimes(out);
        checkDocx(out, c, dir);
        checkXlsx(out, c, dir);
        checkPptx(out, c, dir);
        checkPdf(out, c, dir);
        checkTypography(out, c, dir);
        checkAttach(out, c, dir);
        checkProcessIo(out);
        checkTodo(out, c);
        checkPreviewMulti(out, c, dir);
        checkOfficePreview(out, c, dir);
        checkSkills(out, c);
        checkMcpStdio(out, c, dir);
        checkWav(out, c, dir);
        checkM4a(out, c, dir);
        checkMp4(out, c, dir);
        checkWorkspaces(out, c);
        checkSession(out, c);
        checkJsonPairing(out);
        checkCompact(out);
        checkKeyDetect(out);
        checkLabScope(out, c);
        checkPluginHooks(out, c);
        checkPluginMarket(out, c);
        checkUnitTests(out, c);

        clean(dir);
        return out;
    }

    public static String report(Context c) {
        List<Item> items = run(c);
        int pass = 0;
        StringBuilder sb = new StringBuilder("自检 · " + items.size() + " 项\n");
        for (Item it : items) {
            if (it.ok) pass++;
            sb.append(it.ok ? "  ✓ " : "  ✗ ").append(it.name);
            if (!it.detail.isEmpty()) sb.append("  ").append(it.detail);
            sb.append('\n');
        }
        // 平台能力对照：桌面端有的、手机端未必有，如实写出来而不是假装对齐
        sb.append("\n平台能力（对比桌面端）\n");
        sb.append("  root        无（普通 app 身份，/data、/system 只读）\n");
        sb.append("  node        ").append(hasCmd("node") ? "有" : "无（用 python / sh 替代）").append('\n');
        sb.append("  python C 扩展 仅纯 Python wheel（bionic 不兼容 manylinux）\n");
        sb.append("  MCP         ").append(Mcp.all(c).isEmpty() ? "可连，当前未配置" : "已配置").append('\n');

        sb.append(pass == items.size()
                ? "全部通过（" + pass + "/" + items.size() + "）"
                : "有失败：" + (items.size() - pass) + " 项");
        return sb.toString();
    }

    /** 某个命令在 PATH 里能不能找到（用来如实报告平台能力）。 */
    private static boolean hasCmd(String name) {
        String path = System.getenv("PATH");
        if (path == null) return false;
        for (String d : path.split(":")) {
            java.io.File f = new java.io.File(d, name);
            if (f.isFile() && f.canExecute()) return true;
        }
        return false;
    }

    // ---------------- 各项检查 ----------------


    /** 插件市场：清单安装/卸载/工具名/技能合并，全程本地，不联网。 */
    private static void checkPluginMarket(List<Item> out, Context c) {
        String pid = "selfcheck_plugin";
        boolean ok = true;
        String detail = "";
        try {
            org.json.JSONObject m = new org.json.JSONObject();
            m.put("id", pid);
            m.put("name", "自检插件");
            m.put("version", "1.0.0");
            org.json.JSONArray tools = new org.json.JSONArray();
            org.json.JSONObject t = new org.json.JSONObject();
            t.put("name", "ping");
            t.put("python", "print('pong')");
            tools.put(t);
            m.put("tools", tools);
            org.json.JSONArray skills = new org.json.JSONArray();
            org.json.JSONObject sk = new org.json.JSONObject();
            sk.put("id", "selfcheck_skill");
            sk.put("name", "自检技能");
            sk.put("desc", "自检用");
            sk.put("body", "自检正文");
            skills.put(sk);
            m.put("skills", skills);

            DesktopImport.install(c, m);
            boolean installed = Market.installed(c, pid);
            String full = Market.toolName(pid, "ping");
            boolean found = Market.findTool(c, full) != null;
            boolean skillMerged = false;
            for (org.json.JSONObject x : Market.installedSkills(c)) {
                if ("selfcheck_skill".equals(x.optString("id"))) { skillMerged = true; break; }
            }
            Market.uninstall(c, pid);
            boolean gone = !Market.installed(c, pid);

            ok = installed && found && skillMerged && gone;
            detail = ok ? "装/卸载 + 工具解析 + 技能合并" : "installed=" + installed
                    + " tool=" + found + " skill=" + skillMerged + " uninstall=" + gone;
        } catch (Throwable e) {
            ok = false;
            detail = "异常：" + e;
        }
        out.add(new Item("插件市场", ok, detail));
    }

    private static void checkMimes(List<Item> out) {
        String[][] cases = {
                {"a.xlsx", "spreadsheet"},
                {"a.docx", "wordprocessingml"},
                {"a.pptx", "presentationml"},
                {"a.pdf", "pdf"},
                {"a.mp4", "video/"},
                {"a.wav", "audio/"},
        };
        StringBuilder bad = new StringBuilder();
        for (String[] cs : cases) {
            if (!Mimes.of(cs[0]).contains(cs[1])) bad.append(cs[0]).append(' ');
        }
        out.add(new Item("MIME 推断", bad.length() == 0,
                bad.length() == 0 ? "6 种扩展名" : "错： " + bad));
    }

    private static void checkDocx(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.docx");
        String r = Office.write(c, "docx", f.getAbsolutePath(),
                "{\"title\":\"自检\",\"blocks\":[{\"type\":\"p\",\"text\":\"正文\"},"
                        + "{\"type\":\"table\",\"rows\":[[\"a\",\"b\"],[\"1\",\"2\"]]}]}");
        boolean ok = f.isFile() && zipHas(f, "word/document.xml");
        String detail = ok ? "含表格" : (r.startsWith("错误") ? r : "结构缺失");
        out.add(new Item("docx 生成", ok, detail));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkXlsx(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.xlsx");
        Office.write(c, "xlsx", f.getAbsolutePath(),
                "{\"sheets\":[{\"name\":\"S\",\"rows\":[[\"月份\",\"收入\"],[\"1月\",42],[\"合计\",\"=SUM(B2:B2)\"]]}]}");
        boolean ok = f.isFile() && zipHas(f, "xl/workbook.xml") && zipHas(f, "xl/worksheets/sheet1.xml");
        boolean formula = ok && zipContains(f, "xl/worksheets/sheet1.xml", "<f>SUM");
        out.add(new Item("xlsx 生成", ok, ok ? (formula ? "含公式" : "无公式") : "结构缺失"));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkPptx(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.pptx");
        Office.write(c, "pptx", f.getAbsolutePath(),
                "{\"slides\":[{\"title\":\"标题\",\"bullets\":[\"要点一\",\"要点二\"]}]}");
        boolean ok = f.isFile() && zipHas(f, "ppt/presentation.xml") && zipHas(f, "ppt/slides/slide1.xml");
        out.add(new Item("pptx 生成", ok, ok ? "1 页" : "结构缺失"));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkPdf(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.pdf");
        // 把写入器返回的原文带出来：失败时要能直接看到原因，而不是"文件头不对"
        String msg = Office.write(c, "pdf", f.getAbsolutePath(),
                "{\"pages\":[{\"title\":\"标题\",\"lines\":[\"第一行\",\"第二行\"]}]}");
        byte[] head = head(f, 5);
        boolean ok = head != null && new String(head).startsWith("%PDF");
        String detail = ok ? (f.length() / 1024) + " KB"
                : (msg == null ? "" : msg.replace("\n", " "));
        out.add(new Item("pdf 生成", ok, detail));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkWav(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.wav");
        Office.write(c, "wav", f.getAbsolutePath(), "{\"tone\":440,\"seconds\":0.2}");
        byte[] h = head(f, 44);
        boolean ok = false;
        String why = "太短";
        if (h != null && h.length >= 44) {
            String riff = new String(h, 0, 4);
            String wave = new String(h, 8, 4);
            int rate = (h[24] & 0xff) | ((h[25] & 0xff) << 8) | ((h[26] & 0xff) << 16) | ((h[27] & 0xff) << 24);
            int ch = (h[22] & 0xff) | ((h[23] & 0xff) << 8);
            ok = "RIFF".equals(riff) && "WAVE".equals(wave) && rate == 44100 && ch == 1;
            why = "小端 " + rate + "Hz/" + ch + "声道";
        }
        out.add(new Item("wav 文件头", ok, why));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkM4a(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.m4a");
        String r = Office.write(c, "m4a", f.getAbsolutePath(),
                "{\"notes\":[{\"freq\":440,\"dur\":0.2}]}");
        boolean ok = ftyp(f);
        out.add(new Item("m4a（AAC）生成", ok,
                ok ? "ftyp 正常" : (r.startsWith("错误") ? r : "无 ftyp")));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkMp4(List<Item> out, Context c, File dir) {
        File f = new File(dir, "t.mp4");
        String r = Office.write(c, "mp4", f.getAbsolutePath(),
                "{\"size\":[320,180],\"fps\":10,\"slides\":[{\"title\":\"T\",\"seconds\":0.5}]}");
        boolean ok = ftyp(f);
        out.add(new Item("mp4（H.264）生成", ok,
                ok ? "ftyp 正常" : (r.startsWith("错误") ? r : "无 ftyp")));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkWorkspaces(List<Item> out, Context c) {
        String name = "__selfcheck__";
        File d = new File(c.getCacheDir(), "wscheck");
        Workspaces.W w = Workspaces.create(c, name, d.getAbsolutePath());
        boolean created = Workspaces.exists(c, w.id);
        Workspaces.remove(c, w.id);
        boolean removed = !Workspaces.exists(c, w.id);
        out.add(new Item("工作区增删", created && removed,
                created ? (removed ? "" : "删不掉") : "建不了"));
    }

    private static void checkSession(List<Item> out, Context c) {
        try {
            Session s = Session.create(c);
            // 新建时只有索引；正文要等第一条消息写下去。所以这里跑一遍完整往返：
            // 写一条 → 文件存在 → 读回来还是那一条。
            JSONArray one = new JSONArray();
            JSONObject m = new JSONObject();
            m.put("role", "user");
            m.put("content", "selfcheck");
            one.put(m);
            Session.saveAll(c, s.id, one);
            File body = Session.body(c, s.id);
            boolean written = body.isFile() && body.length() > 0;
            boolean listed = false;
            for (Session x : Session.list(c)) if (x.id.equals(s.id)) listed = true;
            JSONArray back = Session.load(c, s.id);
            boolean roundtrip = back.length() == 1
                    && "selfcheck".equals(back.optJSONObject(0).optString("content"));
            out.add(new Item("会话读写往返", written && listed && roundtrip,
                    !written ? "正文没写出来"
                            : !listed ? "索引里没有"
                            : !roundtrip ? "读回来对不上" : "1 条往返一致"));
        } catch (Throwable e) {
            out.add(new Item("会话读写往返", false, e.toString()));
        }
    }

    /** tool 消息必须跟在它对应的 tool_calls 后面，否则 API 直接 400。 */
    /** 上下文压缩：超长工具结果要截断，历史要能收缩。 */
    private static String idOf(LlmCfg.Provider p) { return p == null ? "" : p.id; }

    /** 实验室作用域：写进去是 lab，提升成 user，删掉就没了 —— 这条链路不能靠点界面验。 */
    private static void checkLabScope(List<Item> out, Context c) {
        final String id = "selfcheck.lab";
        try {
            java.io.File d = new java.io.File(Plugin.root(c), id);
            //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
            JSONObject m = new JSONObject()
                    .put("format", 1).put("id", id).put("name", "自检实验室插件")
                    .put("version", "0.1.0").put("scope", "lab")
                    .put("capabilities", new JSONArray().put("fs.read"))
                    .put("tools", new JSONArray().put(new JSONObject()
                            .put("name", "selfcheck_lab_probe")
                            .put("description", "探针")
                            .put("impl", new JSONObject().put("kind", "file").put("path", "x.txt"))));
            java.io.FileOutputStream fo = new java.io.FileOutputStream(new java.io.File(d, "manifest.json"));
            fo.write(m.toString().getBytes("UTF-8"));
            fo.close();

            String s1 = scopeOf(c, id);
            boolean up = Plugin.setScope(c, id, "user");
            String s2 = scopeOf(c, id);
            boolean rm = Plugin.remove(c, id);
            boolean gone = scopeOf(c, id) == null;
            boolean ok = "lab".equals(s1) && up && "user".equals(s2) && rm && gone;
            out.add(new Item("实验室作用域", ok,
                    "写入=" + s1 + "，提升后=" + s2 + "，删除后=" + (gone ? "无" : "还在")));
        } catch (Throwable e) {
            out.add(new Item("实验室作用域", false, e.toString()));
        } finally {
            try { Plugin.remove(c, id); } catch (Throwable ignored) {}
        }
    }

    /**
     * 外部代码同意：未同意不跑、同意后能拦、脚本一改同意就失效。
     * 这条链路以前只能靠手点界面验，现在自动验。
     */
    private static void checkPluginHooks(List<Item> out, Context c) {
        final String id = "selfcheck.hook";
        final File dir = new File(Plugin.root(c), id);
        try {
            //noinspection ResultOfMethodCallIgnored
            new File(dir, "hooks").mkdirs();
            // 先把脚本写出来，再算指纹（顺序反过来会得到一个空 hash）
            writeText(new File(dir, "hooks/check.sh"),
                    "#!/system/bin/sh\nread line\necho '{\"allow\":false,\"reason\":\"自检：拦住\"}'\n");
            JSONObject script = new JSONObject().put("path", "hooks/check.sh")
                    .put("sha256", PluginHooks.sha256Of(new File(dir, "hooks/check.sh")))
                    .put("exec", false);
            JSONObject m = new JSONObject()
                    .put("format", 1).put("id", id).put("name", "自检钩子")
                    .put("version", "1").put("scope", "lab")
                    .put("capabilities", new JSONArray())
                    .put("tools", new JSONArray())
                    .put("skills", new JSONArray().put(new JSONObject()
                            .put("id", "selfcheck.hook.skill").put("name", "自检钩子技能")
                            .put("desc", "占位技能，让插件通过完整性校验")
                            .put("body", "这是一个占位技能，仅用于自检。它的插件还带了一条 pre_tool 钩子。")));
            m.put("scripts", new JSONArray().put(script));
            m.put("hooks", new JSONArray().put(new JSONObject()
                    .put("event", "pre_tool").put("match", "fs_write")
                    .put("command", "sh hooks/check.sh").put("timeoutMs", 4000)));
            writeText(new File(dir, "manifest.json"), m.toString());

            // 钩子只在 ArsNova Mode 生效（隔离）：测试期间临时切过去，结束还原
            String modeBefore = Prefs.get(c).getString("mode", "cordis");
            Prefs.get(c).edit().putString("mode", "lab").apply();

            JSONObject ev = new JSONObject().put("event", "tool.before")
                    .put("tool", "fs_write").put("args", new JSONObject().put("path", "x.txt"));

            // 1) 没同意：不该被拦
            String before = PluginHooks.before(c, "tool.before", ev);

            // 2) 同意后：应该被拦
            Plugin target = null;
            for (Plugin pl : Plugin.installed(c)) if (pl.id.equals(id)) target = pl;
            String granted = null;
            if (target != null) {
                PluginHooks.grant(c, target);
                granted = PluginHooks.before(c, "tool.before", ev);
            }

            // 3) 模拟插件升级：脚本变了 + 重新导入（manifest 里的指纹重算）→ 同意失效
            writeText(new File(dir, "hooks/check.sh"),
                    "#!/system/bin/sh\nread line\necho '{\"allow\":false,\"reason\":\"升级过\"}'\n");
            m.put("scripts", new JSONArray().put(new JSONObject().put("path", "hooks/check.sh")
                    .put("sha256", PluginHooks.sha256Of(new File(dir, "hooks/check.sh")))
                    .put("exec", false)));
            writeText(new File(dir, "manifest.json"), m.toString());
            String afterEdit = PluginHooks.before(c, "tool.before", ev);

            Prefs.get(c).edit().putString("mode", modeBefore).apply();
            boolean ok = before == null && granted != null && afterEdit == null;
            out.add(new Item("外部代码同意", ok,
                    "未同意=" + desc(before) + "，同意后=" + desc(granted) + "，改脚本后=" + desc(afterEdit)
                    + "｜找到插件=" + (target != null)
                    + "，候选钩子=" + PluginHooks.lastHookCount
                    + "，执行次数=" + PluginHooks.lastRan
                    + (PluginHooks.lastError.isEmpty() ? "" : "，错误=" + PluginHooks.lastError)));
        } catch (Throwable e) {
            out.add(new Item("外部代码同意", false, e.toString()));
        } finally {
            try { Plugin.remove(c, id); } catch (Throwable ignored) {}
            try { Prefs.get(c).edit().remove(PluginHooks.CONSENT_PREFIX + id).apply(); } catch (Throwable ignored) {}
        }
    }

    private static String desc(String r) { return r == null ? "放行" : "拦下"; }

    private static void writeText(File f, String s) throws Exception {
        File d = f.getParentFile();
        if (d != null && !d.isDirectory()) d.mkdirs();
        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
        fo.write(s.getBytes("UTF-8"));
        fo.close();
    }

    private static String scopeOf(Context c, String id) {
        for (Plugin p : Plugin.installed(c)) if (p.id.equals(id)) return p.scope();
        return null;
    }

    /** key 形状识别：能认的要认出来，认不出的不许瞎猜（认错比不认更糟）。 */
    private static void checkKeyDetect(List<Item> out) {
        try {
            boolean glm = "glm".equals(idOf(LlmCfg.detectByFormat(
                    "0123456789abcdef0123456789abcdef.ABCDEFGHIJKLMNOPQRSTUVWXYZ012345")));
            boolean mm = "minimax".equals(idOf(LlmCfg.detectByFormat(
                    repeat('a', 120) + ".b.c")));
            boolean amb = LlmCfg.detectByFormat("sk-57e402a2b95c4d439fdd6c445435d637") == null;
            boolean junk = LlmCfg.detectByFormat("") == null && LlmCfg.detectByFormat(null) == null;
            out.add(new Item("key 形状识别", glm && mm && amb && junk,
                    (glm ? "GLM ✓" : "GLM ✗") + "，" + (mm ? "MiniMax ✓" : "MiniMax ✗")
                            + "，" + (amb ? "sk- 不瞎猜 ✓" : "sk- 乱猜 ✗")
                            + "，" + (junk ? "空值 ✓" : "空值 ✗")));
        } catch (Throwable e) {
            out.add(new Item("key 形状识别", false, e.toString()));
        }
    }

    private static void checkCompact(List<Item> out) {        try {
            JSONArray msgs = new JSONArray();
            JSONObject sys = new JSONObject();
            sys.put("role", "system");
            sys.put("content", "sys");
            msgs.put(sys);
            for (int i = 0; i < 40; i++) {
                JSONObject u = new JSONObject();
                u.put("role", "user");
                u.put("content", "第" + i + "轮提问");
                msgs.put(u);
                JSONObject a = new JSONObject();
                a.put("role", "assistant");
                a.put("content", "第" + i + "轮回答");
                msgs.put(a);
                JSONObject t = new JSONObject();
                t.put("role", "tool");
                t.put("content", repeat('x', 30000));   // 每轮 3 万字符的输出
                msgs.put(t);
            }
            int before = History.chars(msgs);
            boolean changed = History.compact(msgs, 14);
            int after = History.chars(msgs);
            boolean shorten = after < before / 2;
            boolean keptSys = "system".equals(msgs.optJSONObject(0).optString("role"));
            JSONObject fu1 = msgs.length() > 1 ? msgs.optJSONObject(1) : null;
            boolean keptFirstUser = fu1 != null && "user".equals(fu1.optString("role"))
                    && fu1.optString("content", "").contains("第0轮提问");
            out.add(new Item("上下文压缩", changed && shorten && keptSys && keptFirstUser,
                    before + " → " + after + " 字符"
                            + (keptFirstUser ? " · 首条用户消息在" : " · 首条用户消息丢了")));

            // 压缩后重建的状态：插在系统提示[1]之后（不覆盖第一条用户消息），再压一次状态与首条用户消息都还在
            JSONObject st = new JSONObject();
            st.put("role", "system");
            st.put("content", Agent.buildStateNote("把界面换成纸色",
                    java.util.Arrays.asList("/sdcard/a.txt", "/sdcard/b.txt")));
            JSONArray withState = new JSONArray();
            for (int i = 0; i < msgs.length(); i++) {
                withState.put(msgs.opt(i));
                if (i == 0) withState.put(st);
            }
            while (msgs.length() > 0) msgs.remove(msgs.length() - 1);
            for (int i = 0; i < withState.length(); i++) msgs.put(withState.opt(i));
            for (int i = 0; i < 20; i++) {
                JSONObject u = new JSONObject();
                u.put("role", "user");
                u.put("content", "再问" + i);
                msgs.put(u);
                JSONObject t = new JSONObject();
                t.put("role", "tool");
                t.put("content", repeat('y', 30000));
                msgs.put(t);
            }
            History.compact(msgs, 14);
            JSONObject keep = msgs.length() > 1 ? msgs.optJSONObject(1) : null;
            boolean keptState = keep != null
                    && keep.optString("content", "").startsWith("【会话状态·压缩后重建】");
            String stText = keptState ? keep.optString("content", "") : "";
            boolean hasGoal = stText.contains("把界面换成纸色");
            boolean hasFile = stText.contains("/sdcard/a.txt");
            JSONObject fu2 = msgs.length() > 2 ? msgs.optJSONObject(2) : null;
            boolean firstStill = fu2 != null && "user".equals(fu2.optString("role"))
                    && fu2.optString("content", "").contains("第0轮提问");
            out.add(new Item("压缩后状态保留", keptState && hasGoal && hasFile && firstStill,
                    keptState
                            ? ("目标" + (hasGoal ? "在" : "丢了") + "，改过文件" + (hasFile ? "在" : "丢了")
                               + "，首条用户消息" + (firstStill ? "在" : "丢了"))
                            : "状态消息被压掉了"));
        } catch (Throwable e) {
            out.add(new Item("上下文压缩", false, e.toString()));
        }
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }
    private static void checkJsonPairing(List<Item> out) {
        try {
            JSONArray msgs = new JSONArray();
            JSONObject a = new JSONObject();
            a.put("role", "assistant");
            JSONArray calls = new JSONArray();
            JSONObject call = new JSONObject();
            call.put("id", "call_1");
            JSONObject fn = new JSONObject();
            fn.put("name", "sh");
            fn.put("arguments", "{}");
            call.put("function", fn);
            calls.put(call);
            a.put("tool_calls", calls);
            msgs.put(a);

            JSONObject good = new JSONObject();
            good.put("role", "tool");
            good.put("tool_call_id", "call_1");
            msgs.put(good);

            JSONObject orphan = new JSONObject();
            orphan.put("role", "tool");
            orphan.put("tool_call_id", "call_999");
            msgs.put(orphan);

            int dropped = History.dropOrphans(msgs);
            out.add(new Item("孤儿 tool 消息清理", dropped == 1 && msgs.length() == 2,
                    "丢掉 " + dropped + " 条，剩 " + msgs.length()));
        } catch (Throwable e) {
            out.add(new Item("孤儿 tool 消息清理", false, e.toString()));
        }
    }

    // ---------------- 小工具 ----------------

    private static void clean(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /** 排版与附件规则：这些都是"悄悄坏掉"的类型，必须有断言盯着。 */
    private static void checkTypography(List<Item> out, Context c, File dir) {
        File d = new File(dir, "typo.docx");
        String r1 = Office.write(c, "docx", d.getAbsolutePath(),
                "{\"title\":\"标题\",\"blocks\":[{\"type\":\"h1\",\"text\":\"小标题\"},"
                        + "{\"type\":\"p\",\"text\":\"正文\"},{\"type\":\"table\",\"rows\":[[\"a\",\"b\"]]}]}");
        String xml = unzipEntry(d, "word/document.xml");
        boolean ok = xml != null && xml.contains("<w:color w:val=") && xml.contains("<w:spacing")
                && xml.contains("<w:pgMar");
        out.add(new Item("docx 排版", ok, ok ? "颜色/间距/页边距" : r1));

        File p = new File(dir, "typo.pptx");
        String r2 = Office.write(c, "pptx", p.getAbsolutePath(),
                "{\"slides\":[{\"title\":\"第一页\",\"bullets\":[\"要点\"]},{\"title\":\"第二页\"}]}");
        String s1 = unzipEntry(p, "ppt/slides/slide1.xml");
        File side = new File(dir, "typo.preview.html");
        boolean ok2 = s1 != null && s1.contains("srgbClr") && s1.contains(">1 / 2<")
                && side.isFile() && side.length() > 200;
        out.add(new Item("pptx 排版与预览", ok2, ok2 ? "色条/页码/配套 HTML" : r2));
    }

    /** 附件规则：脚本和中间产物不能挂卡片，成品必须能挂。 */
    private static void checkAttach(List<Item> out, Context c, File dir) {
        File script = new File(dir, "build_ppt.py");
        File probe = new File(dir, "probe_min.docx");
        File pdf = new File(dir, "报告.pdf");
        File dex = new File(dir, "sheet.xlsx");
        try {
            for (File f : new File[]{script, probe, pdf, dex}) {
                FileOutputStream os = new FileOutputStream(f);
                os.write("x".getBytes("UTF-8"));
                os.close();
            }
        } catch (Throwable ignored) {}
        boolean ok = !Attach.worth(script) && !Attach.worth(probe)
                && Attach.worth(pdf) && Attach.worth(dex);
        out.add(new Item("附件筛选", ok, ok ? "挡掉脚本/探针，放行成品" : "规则漏了"));
    }

    /**
     * 地基：app 沙箱里能不能起子进程并稳定收发文本。
     *
     * MCP 的 stdio 传输就建在这上面。上一轮直接做 MCP，失败了却分不清是
     * "进程读写出问题"还是"MCP 协议处理有问题"。这两项先单独证明。
     */
    private static void checkProcessIo(List<Item> out) {
        // 1) cat 回声：写一行、读一行
        try {
            Process p = new ProcessBuilder("/system/bin/cat").start();
            java.io.OutputStream in = p.getOutputStream();
            in.write("hello-io\n".getBytes("UTF-8"));
            in.flush();
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
            String line = r.readLine();
            p.destroy();
            boolean ok = "hello-io".equals(line);
            out.add(new Item("子进程读写", ok, ok ? "cat 回声正常" : ("收到 " + line)));
        } catch (Throwable e) {
            out.add(new Item("子进程读写", false, String.valueOf(e.getMessage())));
        }

        // 2) 一行一答：连续三轮，验证不会在第二次之后失联
        try {
            Process p = new ProcessBuilder("/system/bin/sh", "-c",
                    "while read l; do echo \"got:$l\"; done").start();
            java.io.OutputStream in = p.getOutputStream();
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
            StringBuilder seen = new StringBuilder();
            for (int i = 1; i <= 3; i++) {
                in.write(("m" + i + "\n").getBytes("UTF-8"));
                in.flush();
                String line = r.readLine();
                seen.append(line == null ? "(null)" : line).append(' ');
            }
            p.destroy();
            boolean ok = "got:m1 got:m2 got:m3 ".equals(seen.toString());
            out.add(new Item("连续请求应答", ok, ok ? "三轮都收到" : seen.toString().trim()));
        } catch (Throwable e) {
            out.add(new Item("连续请求应答", false, String.valueOf(e.getMessage())));
        }
    }

    /** MCP stdio 端到端：initialize → tools/list → tools/call 走一遍。 */
    private static void checkMcpStdio(List<Item> out, Context c, File dir) {
        File srv = new File(dir, "mock_mcp.sh");
        String script = "#!/system/bin/sh\n"
                + "while IFS= read -r line; do\n"
                + "  id=$(printf '%s' \"$line\" | sed -n 's/.*\"id\":\\([0-9][0-9]*\\).*/\\1/p')\n"
                + "  [ -z \"$id\" ] && continue\n"
                + "  printf '{\"jsonrpc\":\"2.0\",\"id\":%s,\"result\":{\"tools\":[{\"name\":\"ping\",\"description\":\"pong\",\"inputSchema\":{\"type\":\"object\"}}],\"content\":[{\"type\":\"text\",\"text\":\"pong from mock\"}]}}\\n' \"$id\"\n"
                + "done\n";
        try {
            FileOutputStream os = new FileOutputStream(srv);
            os.write(script.getBytes("UTF-8"));
            os.close();
            Runtime.getRuntime().exec(new String[]{"chmod", "755", srv.getAbsolutePath()}).waitFor();
        } catch (Throwable e) {
            out.add(new Item("MCP stdio 端到端", false, "写假 server 失败"));
            return;
        }
        try {
            Mcp.setAppContext(c.getApplicationContext());
            Mcp.Server s = new Mcp.Server("selftest" + System.currentTimeMillis(), "", true);
            s.command = "sh " + srv.getAbsolutePath();
            java.util.List<JSONObject> tools = Mcp.listTools(s);
            String listed = tools.isEmpty() ? "" : tools.get(0).optString("name");
            String called = Mcp.call(s, "ping", new JSONObject());
            boolean ok = "ping".equals(listed) && called.contains("pong");
            out.add(new Item("MCP stdio 端到端", ok,
                    ok ? "list=" + listed + " call=ok"
                       : ("list=" + listed + " call=" + called)));
        } catch (Throwable e) {
            out.add(new Item("MCP stdio 端到端", false, String.valueOf(e.getMessage())));
        }
    }

    /** 待办清单：写入、读回、状态汇总、清空。 */
    private static void checkTodo(List<Item> out, Context c) {
        String sid = "selfcheck-" + System.currentTimeMillis();
        try {
            java.util.List<Todo.Item> items = new java.util.ArrayList<>();
            items.add(new Todo.Item("第一步", "done"));
            items.add(new Todo.Item("第二步", "doing"));
            items.add(new Todo.Item("第三步", "pending"));
            Todo.save(c, sid, items);
            java.util.List<Todo.Item> back = Todo.load(c, sid);
            String sum = Todo.summary(c, sid);
            String render = Todo.render(c, sid);
            boolean ok = back.size() == 3 && sum.contains("1/3") && sum.contains("第二步")
                    && render.contains("[x]") && render.contains("[>]");
            Todo.clear(c, sid);
            boolean cleared = Todo.load(c, sid).isEmpty();
            out.add(new Item("待办清单", ok && cleared,
                    ok ? ("写入/读回/汇总正常，" + sum) : ("读回=" + back.size() + " 汇总=" + sum)));
        } catch (Throwable e) {
            out.add(new Item("待办清单", false, String.valueOf(e.getMessage())));
        }
    }

    /** 多页对照：三页 PDF 渲染成一张网格图。 */
    private static void checkPreviewMulti(List<Item> out, Context c, File dir) {
        try {
            File pdf = new File(dir, "multi.pdf");
            Office.write(c, "pdf", pdf.getAbsolutePath(),
                    "{\"pages\":[{\"title\":\"一\",\"lines\":[\"a\"]},"
                            + "{\"title\":\"二\",\"lines\":[\"b\"]},"
                            + "{\"title\":\"三\",\"lines\":[\"c\"]}]}");
            File png = new File(dir, "multi.png");
            String err = Preview.renderMulti(c, pdf, "1-3", png);
            boolean ok = err == null && png.isFile() && png.length() > 5000;
            String detail = ok ? (png.length() / 1024) + " KB 网格图"
                    : (err == null ? "图太小" : err);
            out.add(new Item("多页对照预览", ok, detail));
        } catch (Throwable e) {
            out.add(new Item("多页对照预览", false, String.valueOf(e.getMessage())));
        }
    }

    /** docx / xlsx 预览：解析 + 画图都要能出图。 */
    private static void checkOfficePreview(List<Item> out, Context c, File dir) {
        try {
            File d = new File(dir, "pv.docx");
            Office.write(c, "docx", d.getAbsolutePath(),
                    "{\"title\":\"标题\",\"blocks\":[{\"type\":\"p\",\"text\":\"正文\"},"
                            + "{\"type\":\"table\",\"rows\":[[\"a\",\"b\"],[\"1\",\"2\"]]}]}");
            File dp = new File(dir, "pv-docx.png");
            String e1 = Preview.render(c, d, 1, dp);
            boolean ok1 = e1 == null && dp.isFile() && dp.length() > 3000;
            out.add(new Item("docx 预览", ok1, ok1 ? (dp.length() / 1024) + " KB" : String.valueOf(e1)));

            File x = new File(dir, "pv.xlsx");
            Office.write(c, "xlsx", x.getAbsolutePath(),
                    "{\"sheets\":[{\"name\":\"S1\",\"header\":true,\"rows\":[[\"列一\",\"列二\"],[1,2]]}]}");
            File xp = new File(dir, "pv-xlsx.png");
            String e2 = Preview.render(c, x, 1, xp);
            boolean ok2 = e2 == null && xp.isFile() && xp.length() > 2000;
            out.add(new Item("xlsx 预览", ok2, ok2 ? (xp.length() / 1024) + " KB" : String.valueOf(e2)));
        } catch (Throwable e) {
            out.add(new Item("docx/xlsx 预览", false, String.valueOf(e.getMessage())));
        }
    }

    /**
     * 技能包完整性：29 → 32 是手改 assets/skills.json 加进去的，
     * 这种"配置文件被改坏"最不容易发现（技能静默消失、正文变空）。
     */
    private static void checkSkills(List<Item> out, Context c) {
        try {
            java.io.InputStream in = c.getAssets().open("skills.json");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONArray arr = new JSONArray(bo.toString("UTF-8"));

            java.util.Set<String> ids = new java.util.HashSet<>();
            int bad = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) { bad++; continue; }
                String id = o.optString("id", "");
                String body = o.optString("body", "");
                if (id.isEmpty() || o.optString("name", "").isEmpty() || body.length() < 50) bad++;
                if (!ids.add(id)) bad++;   // 重复 id
            }
            boolean hasOffice = ids.contains("office-weekly")
                    && ids.contains("office-retro") && ids.contains("office-proposal");
            boolean ok = arr.length() >= 32 && bad == 0 && hasOffice;
            out.add(new Item("技能包完整性", ok,
                    ok ? (arr.length() + " 个技能，含 3 套 Office 模板")
                       : ("共 " + arr.length() + " 个，问题项 " + bad + "，Office 模板齐=" + hasOffice)));
        } catch (Throwable e) {
            out.add(new Item("技能包完整性", false, String.valueOf(e.getMessage())));
        }
    }

    private static String unzipEntry(File zipF, String name) {
        try {
            ZipFile z = new ZipFile(zipF);
            ZipEntry e = z.getEntry(name);
            if (e == null) { z.close(); return null; }
            InputStream in = z.getInputStream(e);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            z.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }
    private static byte[] head(File f, int n) {
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[n];
            int read = 0;
            while (read < n) {
                int r = in.read(b, read, n - read);
                if (r <= 0) break;
                read += r;
            }
            in.close();
            return read == n ? b : java.util.Arrays.copyOf(b, read);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean ftyp(File f) {
        byte[] h = head(f, 12);
        return h != null && h.length >= 8 && "ftyp".equals(new String(h, 4, 4));
    }

    private static boolean zipHas(File f, String entry) {
        try {
            ZipFile z = new ZipFile(f);
            ZipEntry e = z.getEntry(entry);
            boolean ok = e != null && e.getSize() != 0;
            z.close();
            return ok;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean zipContains(File f, String entry, String needle) {
        try {
            ZipFile z = new ZipFile(f);
            ZipEntry e = z.getEntry(entry);
            if (e == null) { z.close(); return false; }
            java.io.InputStream in = z.getInputStream(e);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            z.close();
            return bo.toString("UTF-8").contains(needle);
        } catch (Throwable e) {
            return false;
        }
    }

    /** 纯逻辑单测（见 Tests）：一次算一项，把失败具体原因带出来。 */
    private static void checkUnitTests(List<Item> out, Context c) {
        try {
            Tests.Result r = Tests.run(c);
            out.add(new Item("单元测试", r.ok(),
                    r.ok() ? (r.passed + "/" + r.total) : r.summary()));
        } catch (Throwable t) {
            out.add(new Item("单元测试", false, String.valueOf(t)));
        }
    }
}

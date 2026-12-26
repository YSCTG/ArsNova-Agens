package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 单元测试（不依赖任何测试框架，纯手写断言）。
 *
 * 为什么要有：这个项目一直只有真机自检（SelfCheck 那 24 项偏集成，跑得慢、依赖设备状态），
 * 逻辑函数（版本比较、权限默认值、桌面索引转换、卡片判定）没有任何自动化保护。
 * 这些函数出错的方式很安静——比如"1.10 被当成比 1.9 旧"，界面上只是不提示更新。
 *
 * 这里只测纯函数：不碰网络、不碰 UI、不写用户目录。用 {@link #run(Context)} 拿结果，
 * 也可以从 dev_unit 工具调用。
 */
public final class Tests {

    public static final class Result {
        public final int total;
        public final int passed;
        public final List<String> failures;

        Result(int total, int passed, List<String> failures) {
            this.total = total;
            this.passed = passed;
            this.failures = failures;
        }

        public boolean ok() { return failures.isEmpty(); }

        public String summary() {
            return ok() ? ("全部通过（" + passed + "/" + total + "）")
                    : ("失败 " + failures.size() + " / " + total + "：" + join(failures));
        }
    }

    private Tests() {}

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append("；");
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    public static Result run(Context c) {
        List<String> fails = new ArrayList<>();
        int total = 0;

        // ---- 版本比较：点分数字，不能按字符串比 ----
        total++; if (!Market.isNewerThan("1.10.0", "1.9.9")) fails.add("1.10.0 应比 1.9.9 新");
        total++; if (Market.isNewerThan("2.0", "2.0")) fails.add("相同的版本不该算新");
        total++; if (!Market.isNewerThan("1.0.1", "1.0")) fails.add("1.0.1 应比 1.0 新");
        total++; if (Market.isNewerThan("1.9", "1.10")) fails.add("1.9 不该比 1.10 新");

        // ---- 权限默认值：没声明 permissions 时应放行，声明 -net 才拦 ----
        try {
            JSONObject plain = new JSONObject("{\"id\":\"a\"}");
            String[] p = Market.perms(plain);
            total++; if ("-net".equals(p[0])) fails.add("未声明权限的插件不该默认拦网");
            total++; if ("-shell".equals(p[1])) fails.add("未声明权限的插件不该默认拦命令");

            // permissions 是对象 {net:false, shell:false}，不是数组
            JSONObject noNet = new JSONObject("{\"id\":\"b\",\"permissions\":{\"net\":false}}");
            String[] p2 = Market.perms(noNet);
            total++; if (!"-net".equals(p2[0])) fails.add("net:false 应拦网");
            total++; if ("-shell".equals(p2[1])) fails.add("没声明 shell 就不该拦命令");

            JSONObject noShell = new JSONObject("{\"id\":\"c\",\"permissions\":{\"shell\":false}}");
            String[] p3 = Market.perms(noShell);
            total++; if (!"-shell".equals(p3[1])) fails.add("shell:false 应拦命令");
            total++; if ("-net".equals(p3[0])) fails.add("没声明 net 就不该拦网");

            JSONObject both = new JSONObject("{\"id\":\"d\",\"permissions\":{\"net\":false,\"shell\":false}}");
            String[] p4 = Market.perms(both);
            total++; if (!"-net".equals(p4[0]) || !"-shell".equals(p4[1])) fails.add("双禁止没生效");
        } catch (Throwable t) {
            total += 7; fails.add("权限用例异常 " + t);
        }



        // ---- 纯 Python 轮子安装（差距弥补：第三方包）----
        try {
            File tmp = new File(c.getCacheDir(), "wheel-test");
            //noinspection ResultOfMethodCallIgnored
            tmp.mkdirs();
            File whl = new File(tmp, "demo_pkg-1.0-py3-none-any.whl");
            java.util.zip.ZipOutputStream zo = new java.util.zip.ZipOutputStream(
                    new java.io.FileOutputStream(whl));
            zo.putNextEntry(new java.util.zip.ZipEntry("demo_pkg/__init__.py"));
            zo.write("VALUE = 42\n".getBytes("UTF-8"));
            zo.closeEntry();
            zo.putNextEntry(new java.util.zip.ZipEntry("demo_pkg-1.0.dist-info/METADATA"));
            zo.write(("Metadata-Version: 2.1\nName: demo-pkg\nVersion: 1.0\n"
                    + "Requires-Dist: totally_missing_dep (>=1.0)\n").getBytes("UTF-8"));
            zo.closeEntry();
            zo.close();

            PyLib.Result ins = PyLib.install(c, whl);
            total++; if (!ins.ok) fails.add("纯轮子安装失败：" + ins.message);

            total++; if (!ins.message.contains("还缺这些依赖")
                    || !ins.message.contains("totally_missing_dep")) {
                fails.add("依赖缺失没被提示：" + ins.message);
            }
            total++; if (!PyLib.list(c).toString().contains("demo-pkg")) {
                fails.add("已装包列表里没有 demo-pkg：" + PyLib.list(c));
            }

            Python.Result imp = Python.run(c, "import demo_pkg\nprint(demo_pkg.VALUE)", 30000);
            total++; if (!imp.out.contains("42")) {
                fails.add("装完 import 不到（site 没进 PYTHONPATH）：" + imp.out.trim());
            }

            // 带 C 扩展的轮子应该被拒绝并说明原因
            File bad = new File(tmp, "bad-1.0-py3-none-manylinux2014_x86_64.whl");
            java.util.zip.ZipOutputStream z2 = new java.util.zip.ZipOutputStream(
                    new java.io.FileOutputStream(bad));
            z2.putNextEntry(new java.util.zip.ZipEntry("bad.py"));
            z2.write("x=1".getBytes("UTF-8"));
            z2.closeEntry();
            z2.close();
            PyLib.Result rej = PyLib.install(c, bad);
            total++; if (rej.ok || !rej.message.contains("纯 Python")) {
                fails.add("非纯轮子没被拒绝：" + rej.message);
            }
        } catch (Throwable t) {
            total += 4; fails.add("轮子用例异常 " + t);
        }

        // ---- python 插件：能跑自己的代码（差距弥补的核心）----
        try {
            File plugRoot = Plugin.root(c);
            File pyDir = new File(plugRoot, "selfcheck-py");
            //noinspection ResultOfMethodCallIgnored
            pyDir.mkdirs();
            JSONObject manifest = new JSONObject()
                    .put("format", 1)
                    .put("id", "selfcheck-py")
                    .put("name", "自检 Python 插件")
                    // 清单检查器要求 capabilities 必须是数组（哪怕空）；python 动作要 shell
                    .put("capabilities", new org.json.JSONArray().put("shell"))
                    .put("skills", new org.json.JSONArray().put(new JSONObject()
                            .put("id", "selfcheck-skill")
                            .put("name", "自检技能")
                            .put("desc", "验证插件能带技能")
                            .put("body", "这是插件自带的技能正文。")))
                    .put("tools", new org.json.JSONArray().put(new JSONObject()
                            .put("name", "py_word_count")
                            .put("description", "统计字数（Python 实现）")
                            .put("params", new JSONObject())
                            .put("impl", new JSONObject()
                                    .put("kind", "python")
                                    .put("code", "emit('WS=' + WS)\n"
                                            + "write_file('plugin-out.txt', 'plugin-wrote-this')\n"
                                            + "emit('读回=' + read_file('plugin-out.txt'))\n"
                                            + "try:\n"
                                            + "    read_file('../escape.txt')\n"
                                            + "    emit('越界没被拒')\n"
                                            + "except Exception as e:\n"
                                            + "    emit('越界被拒')\n"
                                            + "emit('共 %d 字' % len(str(ARGS.get('text', ''))))"))));
            java.io.FileOutputStream fo = new java.io.FileOutputStream(
                    new File(pyDir, "manifest.json"));
            fo.write(manifest.toString().getBytes("UTF-8"));
            fo.close();

            List<Plugin> loaded = Plugin.installed(c);
            boolean found = false;
            for (Plugin pl : loaded) {
                if (pl.tools == null) continue;
                for (int i = 0; i < pl.tools.length(); i++) {
                    JSONObject t = pl.tools.optJSONObject(i);
                    if (t != null && "py_word_count".equals(t.optString("name"))) {
                        found = true;
                        break;
                    }
                }
                if (found) break;
            }
            total++; if (!found) fails.add("python 插件没被装载");

            // 插件带的 skills：模型应该能在 Skill.all / catalog 里看到
            Skill.invalidate();
            boolean skillVisible = false;
            for (Skill.S sk : Skill.all(c)) {
                if ("selfcheck-skill".equals(sk.id)) { skillVisible = true; break; }
            }
            total++; if (!skillVisible) fails.add("插件 skills 没进 Skill.all");
            String cat = Skill.catalog(c);
            total++; if (!cat.contains("自检技能") && !cat.contains("selfcheck-skill")) {
                fails.add("插件 skills 没出现在 catalog 里");
            }
            if (found) {
                Plugin.Gate allowAll = new Plugin.Gate() {
                    @Override public boolean allow(String cap, String who) { return true; }
                };
                String out = Plugin.call(c, loaded, "py_word_count",
                        new JSONObject().put("text", "你好世界"), allowAll);
                total++; if (out == null || !out.contains("4")) {
                    fails.add("python 插件执行结果不对：" + out);
                }
                total++; if (out == null || !out.contains("WS=")
                        || !out.contains(Ws.active(c).getAbsolutePath())) {
                    fails.add("插件拿不到 WS 工作区路径：" + out);
                }
                total++; if (out == null || !out.contains("读回=plugin-wrote-this")) {
                    fails.add("插件 write_file/read_file 不通：" + out);
                }
                total++; if (out == null || !out.contains("越界被拒")) {
                    fails.add("插件能读写工作区外（不该）：" + out);
                }
            } else {
                total++;
            }
            // 插件面板：manifest 的 contributes.panel 会被注册成扩展点贡献
            try {
                JSONObject pm = new JSONObject()
                        .put("format", 1).put("id", "selfcheck-panel").put("name", "自检面板插件")
                        .put("capabilities", new org.json.JSONArray())
                        .put("contributes", new JSONObject().put("panel",
                                new org.json.JSONArray().put(new JSONObject()
                                        .put("id", "demo").put("title", "自检面板唯一名")
                                        .put("html", "<h1>面板内容</h1>"))))
                        .put("tools", new org.json.JSONArray());
                File pd = new File(Plugin.root(c), "selfcheck-panel");
                //noinspection ResultOfMethodCallIgnored
                pd.mkdirs();
                java.io.FileOutputStream pf = new java.io.FileOutputStream(
                        new File(pd, "manifest.json"));
                pf.write(pm.toString().getBytes("UTF-8"));
                pf.close();

                int registered = Ext.registerFromManifest(c, "selfcheck-panel", pm);
                total++;
                if (registered != 1) fails.add("面板贡献注册数不对：" + registered);
                Ext.Contribution panelContribution = Ext.get("selfcheck-panel:demo");
                total++;
                if (panelContribution == null) {
                    fails.add("面板贡献没进注册表");
                } else if (!panelContribution.data.optString("html").contains("面板内容")) {
                    fails.add("面板 html 没解析出来");
                }
                Ext.unregisterPlugin("selfcheck-panel");

                new File(pd, "manifest.json").delete();
                //noinspection ResultOfMethodCallIgnored
                pd.delete();
            } catch (Throwable t3) {
                total += 2; fails.add("插件面板用例异常 " + t3);
            }

            // html 类插件：返回值要带渲染前缀（Agent 见到就画卡片）
            try {
                JSONObject hm = new JSONObject()
                        .put("format", 1).put("id", "selfcheck-html").put("name", "自检 HTML 插件")
                        .put("capabilities", new org.json.JSONArray().put("agent.render"))
                        .put("tools", new org.json.JSONArray().put(new JSONObject()
                                .put("name", "html_card")
                                .put("description", "画一张卡片")
                                .put("params", new JSONObject())
                                .put("impl", new JSONObject()
                                        .put("kind", "html")
                                        .put("html", "<b>标题：{title}</b>"))));
                File hd = new File(Plugin.root(c), "selfcheck-html");
                //noinspection ResultOfMethodCallIgnored
                hd.mkdirs();
                java.io.FileOutputStream hf = new java.io.FileOutputStream(
                        new File(hd, "manifest.json"));
                hf.write(hm.toString().getBytes("UTF-8"));
                hf.close();

                List<Plugin> withHtml = Plugin.installed(c);
                Plugin.Gate allowAll2 = new Plugin.Gate() {
                    @Override public boolean allow(String cap, String who) { return true; }
                };
                String hout = Plugin.call(c, withHtml, "html_card",
                        new JSONObject().put("title", "示例"), allowAll2);
                total++; if (hout == null || !hout.startsWith(Plugin.RENDER_PREFIX)) {
                    fails.add("html 插件没有返回渲染前缀：" + hout);
                }
                total++; if (hout == null || !hout.contains("标题：示例")) {
                    fails.add("html 插件没做占位替换：" + hout);
                }
                new File(hd, "manifest.json").delete();
                //noinspection ResultOfMethodCallIgnored
                hd.delete();
            } catch (Throwable t2) {
                total += 2; fails.add("html 插件用例异常 " + t2);
            }

            // 清理
            new File(pyDir, "manifest.json").delete();
            //noinspection ResultOfMethodCallIgnored
            pyDir.delete();
        } catch (Throwable t) {
            total += 2; fails.add("python 插件用例异常 " + t);
        }


        // ---- 扩展点：注册、列举、注销（界面插件化的地基）----
        try {
            // 先快照现有贡献（含 App 内置行），跑完还原，别污染运行中的界面
            java.util.List<Ext.Contribution> snap = new java.util.ArrayList<>(Ext.list(null));
            Ext.clearAll();
            int before = Ext.list(Ext.SIDEBAR).size();
            Ext.register(new Ext.Contribution("t:a", "builtin", Ext.SIDEBAR,
                    "A", "", null, null));
            Ext.register(new Ext.Contribution("t:b", "builtin", Ext.SIDEBAR,
                    "B", "", null, null));
            total++; if (Ext.list(Ext.SIDEBAR).size() != before + 2) {
                fails.add("扩展点注册后数量不对");
            }
            Ext.unregister("t:a");
            total++; if (Ext.list(Ext.SIDEBAR).size() != before + 1) {
                fails.add("注销后数量不对");
            }

            JSONObject mf = new JSONObject().put("contributes", new JSONObject()
                    .put("sidebar", new org.json.JSONArray().put(new JSONObject()
                            .put("id", "row").put("label", "插件行")
                            .put("action", new JSONObject().put("type", "toast"))))
                    .put("panel", new org.json.JSONArray().put(new JSONObject()
                            .put("id", "pg").put("title", "插件页").put("html", "<b>x</b>")))
                    .put("settings", new org.json.JSONArray().put(new JSONObject()
                            .put("id", "st").put("label", "插件设置")
                            .put("action", new JSONObject().put("type", "toast")))));
            int n = Ext.registerFromManifest(c, "unitplug", mf);
            total++; if (n != 3) fails.add("contributes 注册数不对：" + n);
            total++; if (Ext.get("unitplug:row") == null || Ext.get("unitplug:pg") == null
                    || Ext.get("unitplug:st") == null) {
                fails.add("按 id 取不到注册的贡献");
            }
            Ext.unregisterPlugin("unitplug");
            total++; if (Ext.get("unitplug:row") != null) {
                fails.add("按插件注销没清干净");
            }
            Ext.clearAll();
            for (Ext.Contribution snapItem : snap) Ext.register(snapItem);   // 还原
        } catch (Throwable tx) {
            total += 5; fails.add("扩展点用例异常 " + tx);
        }


        // ---- 插件化架构的契约（幂等 / 渲染规则 / 宿主动作）----
        try {
            java.util.List<Ext.Contribution> snap2 = new java.util.ArrayList<>(Ext.list(null));

            // 1) 重复注册同一个 id 不会长出多行
            Ext.clearAll();
            Builtins.registerOnce();
            int once = Ext.count();
            Builtins.registerOnce();
            int twice = Ext.count();
            total++; if (once != twice) {
                fails.add("Builtins 不幂等：注册两次从 " + once + " 变成 " + twice);
            }

            // 2) 渲染规则：插件贡献带 ◈，副标题缺省回退插件 id
            Ext.register(new Ext.Contribution("p:x", "someplug", Ext.SIDEBAR,
                    "插件行", "", null, null));
            Ext.Contribution pc = Ext.get("p:x");
            total++; if (!ExtRenderer.displayLabel(pc).startsWith("◈")) {
                fails.add("插件贡献没有 ◈ 标记");
            }
            total++; if (!"someplug".equals(ExtRenderer.displaySubtitle(pc))) {
                fails.add("插件贡献副标题没回退到插件 id");
            }
            Ext.unregister("p:x");

            // 3) 宿主动作分发：注册的宿主能收到，且名字对得上
            final java.util.List<String> got = new java.util.ArrayList<>();
            ExtRenderer.setHost(new ExtRenderer.HostActions() {
                @Override public void onHostAction(String name, JSONObject data) {
                    got.add(name);
                }
            });
            ExtRenderer.dispatch(c, Builtins.ACTION_SEARCH, new JSONObject());
            total++; if (got.size() != 1 || !Builtins.ACTION_SEARCH.equals(got.get(0))) {
                fails.add("宿主动作没收到：" + got);
            }
            ExtRenderer.clearHost(null);

            Ext.clearAll();
            for (Ext.Contribution s2 : snap2) Ext.register(s2);
        } catch (Throwable ta) {
            total += 4; fails.add("插件化契约用例异常 " + ta);
        }


        // ---- 扩展点 prompt / tool 的实际消费 ----
        try {
            java.util.List<Ext.Contribution> snap3 = new java.util.ArrayList<>(Ext.list(null));
            Ext.clearAll();

            // prompt：两条贡献应当拼成一段，插件那条带来源前缀
            JSONObject pm1 = new JSONObject();
            pm1.put("text", "内置提示");
            Ext.register(new Ext.Contribution("b:p", "builtin", Ext.PROMPT,
                    "p", "", pm1, null));
            JSONObject pm2 = new JSONObject();
            pm2.put("text", "插件提示");
            Ext.register(new Ext.Contribution("plug:p", "someplug", Ext.PROMPT,
                    "p", "", pm2, null));
            String pt = Ext.promptText();
            total++; if (!pt.contains("内置提示")) fails.add("内置 prompt 没进汇总");
            total++; if (!pt.contains("someplug") || !pt.contains("插件提示")) {
                fails.add("插件 prompt 汇总不对：" + pt);
            }

            // tool：名字能被列出来
            Ext.register(new Ext.Contribution("plug:tool:abc", "someplug", Ext.TOOL,
                    "abc", "说明", null, null));
            total++; if (!Ext.toolNames().contains("abc")) fails.add("tool 贡献名字没列出");

            Ext.clearAll();
            for (Ext.Contribution s3 : snap3) Ext.register(s3);
        } catch (Throwable tb) {
            total += 3; fails.add("prompt/tool 用例异常 " + tb);
        }

        // ---- 热重载：重复调用不应该让贡献翻倍 ----
        try {
            int n1 = Plugin.reload(c);
            int count1 = Ext.count();
            int n2 = Plugin.reload(c);
            int count2 = Ext.count();
            total++; if (n1 != n2) fails.add("重载插件数不一致：" + n1 + " vs " + n2);
            // 顺带确认示例插件的 toolstyle 真的注册上了（工具卡样式依赖它）
            // 前提要收紧：只有"某个已装插件确实声明了 toolstyle"才该检查。
            // 之前写成"装了任何插件就要求有 toolstyle"——实验里留一个实验室插件就误报。
            boolean hasStyleOwner = false;
            for (Plugin pl : Plugin.installed(c)) {
                JSONObject contrib = pl.manifest.optJSONObject("contributes");
                JSONArray ts2 = contrib == null ? null : contrib.optJSONArray("toolstyle");
                if (ts2 != null && ts2.length() > 0) { hasStyleOwner = true; break; }
            }
            JSONObject sampleStyle = Ext.toolStyle("fs_write");
            total++; if (hasStyleOwner && sampleStyle == null) {
                StringBuilder pts = new StringBuilder();
                for (String pt : new String[]{Ext.SIDEBAR, Ext.SETTINGS, Ext.PANEL,
                        Ext.PROMPT, Ext.MESSAGE, Ext.TOOLSTYLE, Ext.TOOL}) {
                    pts.append(pt).append('=').append(Ext.list(pt).size()).append(' ');
                }
                fails.add("示例插件 toolstyle 没注册（贡献分布：" + pts.toString().trim() + "）");
            }
            total++; if (count2 != count1) {
                fails.add("重载后贡献翻倍：" + count1 + " → " + count2);
            }
        } catch (Throwable tc) {
            total += 2; fails.add("热重载用例异常 " + tc);
        }


        // ---- 消息装饰 / 作用域注册（这两条对应"不做"清单里的两项）----
        try {
            java.util.List<Ext.Contribution> snap4 = new java.util.ArrayList<>(Ext.list(null));
            Ext.clearAll();

            // 1) 消息装饰：按角色 + 内容匹配
            JSONObject d1 = new JSONObject();
            d1.put("label", "阿插件");
            d1.put("match", new JSONObject().put("role", "assistant").put("contains", "插件"));
            Ext.register(new Ext.Contribution("p:m1", "someplug", Ext.MESSAGE,
                    "阿插件", "", d1, null));
            total++; if (Ext.decoratorsFor("assistant", "这段讲插件").size() != 1) {
                fails.add("消息装饰没匹配上（角色+内容）");
            }
            total++; if (!Ext.decoratorsFor("user", "这段讲插件").isEmpty()) {
                fails.add("消息装饰没按角色过滤");
            }
            total++; if (!Ext.decoratorsFor("assistant", "别的内容").isEmpty()) {
                fails.add("消息装饰没按内容过滤");
            }

            // 2) 作用域注册：release 后清干净，且不影响别人的贡献
            Ext.register(new Ext.Contribution("other:x", "builtin", Ext.SIDEBAR,
                    "别人", "", null, null));
            Ext.registerScoped("pageA", new Ext.Contribution("pageA:y", "pageA", Ext.SIDEBAR,
                    "页面A", "", null, null));
            total++; if (Ext.get("pageA:y") == null) fails.add("作用域注册没生效");
            Ext.releaseScope("pageA");
            total++; if (Ext.get("pageA:y") != null) fails.add("释放作用域没清干净");
            total++; if (Ext.get("other:x") == null) fails.add("释放作用域误伤了别的贡献");

            Ext.clearAll();
            for (Ext.Contribution s4 : snap4) Ext.register(s4);
        } catch (Throwable td) {
            total += 5; fails.add("消息装饰/作用域用例异常 " + td);
        }


        // ---- 依赖解析（纯函数，不联网）----
        try {
            total++; if (!"requests".equals(PyDeps.packageName("requests (>=2.0)"))) {
                fails.add("依赖名解析错：" + PyDeps.packageName("requests (>=2.0)"));
            }
            total++; if (!"my-pkg".equals(PyDeps.normalize("My.Pkg"))) {
                fails.add("包名归一化错：" + PyDeps.normalize("My.Pkg"));
            }
            total++; if (PyDeps.compareVersions("1.10.0", "1.9.9") <= 0) {
                fails.add("版本比较错：1.10.0 应该大于 1.9.9");
            }
            total++; if (!"2.31.0".equals(PyDeps.versionOf(
                    "https://x/y/requests-2.31.0-py3-none-any.whl"))) {
                fails.add("轮子版本解析错：" + PyDeps.versionOf(
                        "https://x/y/requests-2.31.0-py3-none-any.whl"));
            }
            // 索引里的链接挑选：只认 none-any，并取版本最高的
            String html = "<a href=\"../../packages/a/requests-2.9.0-py3-none-any.whl\">a</a>"
                    + "<a href=\"../../packages/b/requests-2.31.0-py3-none-any.whl\">b</a>"
                    + "<a href=\"../../packages/c/requests-2.31.0-cp311-cp311-linux_x86_64.whl\">c</a>";
            java.util.regex.Pattern href = java.util.regex.Pattern.compile("href=\"([^\"]+\\.whl[^\"]*)\"");
            java.util.regex.Matcher m = href.matcher(html);
            String best = null;
            while (m.find()) {
                String hrefVal = m.group(1);
                if (!hrefVal.toLowerCase().contains("-none-any")) continue;
                if (best == null || PyDeps.compareVersions(PyDeps.versionOf(hrefVal),
                        PyDeps.versionOf(best)) > 0) best = hrefVal;
            }
            total++; if (best == null || !best.contains("2.31.0-py3-none-any")) {
                fails.add("没挑出最高版本的纯轮子：" + best);
            }
        } catch (Throwable te) {
            total += 5; fails.add("依赖解析用例异常 " + te);
        }


        // ---- 工具卡样式扩展点 ----
        try {
            java.util.List<Ext.Contribution> snap5 = new java.util.ArrayList<>(Ext.list(null));
            Ext.clearAll();
            total++; if (Ext.toolStyle("fs_write") != null) {
                fails.add("没有样式时应该返回 null");
            }
            JSONObject st = new JSONObject();
            st.put("tool", "fs_write").put("label", "写文件").put("icon", "✎");
            Ext.register(new Ext.Contribution("p:ts", "someplug", Ext.TOOLSTYLE,
                    "写文件", "", st, null));
            JSONObject got = Ext.toolStyle("fs_write");
            total++; if (got == null || !"写文件".equals(got.optString("label"))) {
                fails.add("样式没被查到：" + got);
            }
            total++; if (Ext.toolStyle("fs_read") != null) {
                fails.add("不该匹配别的工具");
            }
            Ext.clearAll();
            for (Ext.Contribution s5 : snap5) Ext.register(s5);
        } catch (Throwable tf) {
            total += 3; fails.add("工具卡样式用例异常 " + tf);
        }


        // ---- 视频：取帧 / 扫描 / 音轨（系统 API，不用 ffmpeg）----
        try {
            File mp4 = new File(c.getCacheDir(), "test-video.mp4");
            JSONObject spec = new JSONObject();
            spec.put("width", 320);
            spec.put("height", 240);
            spec.put("fps", 15);
            org.json.JSONArray slides = new org.json.JSONArray();
            for (int i = 0; i < 3; i++) {
                JSONObject sl = new JSONObject();
                sl.put("title", "第 " + (i + 1) + " 页");
                sl.put("seconds", 1);
                JSONArray lines = new JSONArray();
                lines.put("画面 " + (i + 1));
                sl.put("lines", lines);
                slides.put(sl);
            }
            spec.put("slides", slides);
            String msg = Media.write(mp4, "mp4", spec);
            // Media.write 成功时返回的是"已生成 mp4: …"，不是 null——别当成错误
            boolean bad = msg != null && (msg.startsWith("错误") || msg.contains("失败"));
            total++;
            if (bad || !mp4.isFile() || mp4.length() < 1000) {
                fails.add("生成测试视频失败：" + msg);
            } else {
                Frames.Info info = Frames.info(mp4);
                total++; if (info.durationMs <= 0 || info.width <= 0) {
                    fails.add("读不到视频元信息：" + info.width + "x" + info.height
                            + " " + info.durationMs + "ms");
                }
                File frame = new File(c.getCacheDir(), "test-frame.png");
                Frames.frameAt(mp4, info.durationMs / 2, frame);
                total++; if (!frame.isFile() || frame.length() < 500) {
                    fails.add("取帧失败或文件太小：" + frame.length());
                }
                File fdir = new File(c.getCacheDir(), "test-frames");
                java.util.List<Long> times = new java.util.ArrayList<>();
                java.util.List<File> picked = Frames.scan(mp4, 4, fdir, "t", times);
                total++; if (picked.isEmpty()) fails.add("扫描没挑出帧");
                total++; if (picked.size() > 4) fails.add("扫描帧数超标：" + picked.size());

                // 无音轨的视频：info 应为 null，提取应返回 false
                total++; if (AudioTrackExtract.info(mp4) != null) {
                    fails.add("这个测试视频不该有音轨");
                }
                total++; if (AudioTrackExtract.extract(mp4, new File(c.getCacheDir(), "a.m4a"))) {
                    fails.add("无音轨的视频不该提取成功");
                }
            }
        } catch (Throwable tg) {
            total += 6; fails.add("视频用例异常 " + tg);
        }


        // ---- 文档转 PDF（不用 LibreOffice）----
        try {
            File docx = new File(c.getCacheDir(), "pdf-test.docx");
            JSONObject docSpec = new JSONObject();
            docSpec.put("title", "PDF 测试");
            docSpec.put("paragraphs", new org.json.JSONArray()
                    .put("第一段内容").put("第二段内容"));
            String wmsg = Office.write(c, "docx", docx.getAbsolutePath(), docSpec.toString());
            total++; if (!docx.isFile() || docx.length() < 400) {
                fails.add("docx 没生成好：" + wmsg);
            }

            File pdf = new File(c.getCacheDir(), "pdf-test.pdf");
            String err = LokEngine.toPdf(c, docx, pdf);
            total++; if (err != null) fails.add("docx→pdf 失败：" + err);

            if (pdf.isFile() && pdf.length() > 8) {
                byte[] head = new byte[4];
                java.io.FileInputStream in = new java.io.FileInputStream(pdf);
                int n = in.read(head);
                in.close();
                total++; if (n < 4 || head[0] != '%' || head[1] != 'P') {
                    fails.add("产物不是 PDF（头几字节不对）");
                }
                total++; if (pdf.length() < 2000) {
                    fails.add("PDF 太小，可能没画上内容：" + pdf.length());
                }
            } else {
                total += 2; fails.add("PDF 没生成");
            }
        } catch (Throwable th) {
            total += 4; fails.add("文档转 PDF 用例异常 " + th);
        }


        // ---- Node.js 运行时 + npm ----
        try {
            String toolsErr = Tools.ensure(c);
            total++; if (toolsErr != null) fails.add("工具链没准备好：" + toolsErr);
            total++; if (!Node.available(c)) {
                fails.add("node wrapper 不可执行：" + Node.wrapper(c));
            }
            String npmErr = Node.ensureNpm(c);
            total++; if (npmErr != null) fails.add("npm 解压失败：" + npmErr);
            total++; if (!Node.npmCli(c).isFile()) {
                fails.add("npm-cli.js 不存在：" + Node.npmCli(c));
            }
            total++; if (!Node.cacert(c).isFile()) fails.add("CA 证书没解出来");
        } catch (Throwable tn) {
            total += 5; fails.add("Node 用例异常 " + tn);
        }


        // ---- cron 解析（对齐桌面版的定时能力）----
        try {
            Cron c1 = Cron.parse("0 9 * * 1-5");
            java.util.Calendar t = java.util.Calendar.getInstance();
            t.set(2026, java.util.Calendar.NOVEMBER, 30, 9, 0, 0);   // 周一 09:00
            total++; if (!c1.matches(t)) fails.add("cron 没匹配工作日九点");

            t.set(2026, java.util.Calendar.NOVEMBER, 29, 9, 0, 0);   // 周日 09:00
            total++; if (c1.matches(t)) fails.add("cron 误匹配了周日");

            long next = c1.nextAfter(System.currentTimeMillis());
            total++; if (next <= System.currentTimeMillis()) fails.add("nextAfter 没给出未来时间");

            boolean threw = false;
            try { Cron.parse("99 99 * * *"); } catch (IllegalArgumentException e) { threw = true; }
            total++; if (!threw) fails.add("非法 cron 没有报错");

            Cron every15 = Cron.parse("*/15 * * * *");
            java.util.Calendar q = java.util.Calendar.getInstance();
            q.set(2026, java.util.Calendar.NOVEMBER, 30, 10, 45, 0);
            total++; if (!every15.matches(q)) fails.add("*/15 没匹配第 45 分");
        } catch (Throwable tc) {
            total += 5; fails.add("cron 用例异常 " + tc);
        }

        // ---- 桌面版索引转换：有 name+versions 且没有 tools/capabilities 才算 ----
        try {
            JSONObject cat = new JSONObject("{\"format\":1,\"plugins\":["
                    + "{\"name\":\"lodash\",\"metadata\":{\"title\":\"Lodash\"},"
                    + "\"versions\":[{\"version\":\"4.17.21\"}]},"
                    + "{\"id\":\"native1\",\"name\":\"原生\",\"tools\":[]}]}");
            List<JSONObject> conv = Market.desktopEntries(cat);
            total++; if (conv.size() != 1) fails.add("桌面索引应只转出 1 条，实际 " + conv.size());
            if (conv.size() == 1) {
                JSONObject e = conv.get(0);
                total++; if (!"lodash".equals(e.optString("npm"))) fails.add("npm 字段错");
                total++; if (!"4.17.21".equals(e.optString("version"))) fails.add("版本没取到");
                total++; if (!Market.isDesktopEntry(e)) fails.add("没打 _desktop 标记");
            } else {
                total += 3;
            }
        } catch (Throwable t) {
            total += 4; fails.add("桌面索引用例异常 " + t);
        }

        // ---- 选哪个 APK 去装：优先 *-signed.apk，而不是 unsigned ----
        try {
            File dir = new File(c.getCacheDir(), "apksel");
            if (!dir.isDirectory()) dir.mkdirs();
            new File(dir, "unsigned.apk").createNewFile();
            new File(dir, "x-signed.apk").createNewFile();
            new File(dir, "aligned.apk").createNewFile();
            File picked = Apks.pick(dir);
            total++; if (picked == null || !picked.getName().endsWith("-signed.apk")) {
                fails.add("应优先挑 *-signed.apk，实际 " + (picked == null ? "null" : picked.getName()));
            }
            File empty = new File(c.getCacheDir(), "apkempty");
            if (!empty.isDirectory()) empty.mkdirs();
            total++; if (Apks.pick(empty) != null) fails.add("空目录应返回 null");
        } catch (Throwable e) {
            total += 2; fails.add("APK 选择用例异常 " + e);
        }

        // ---- 截图临时文件：必须在私有缓存（不进相册）+ 用完即删 ----
        try {
            String shotDir = Shots.dir(c).getAbsolutePath();
            total++; if (!shotDir.startsWith(c.getCacheDir().getAbsolutePath())) {
                fails.add("截图目录不在 cacheDir 下：" + shotDir);
            }
            total++; if (shotDir.startsWith("/sdcard") || shotDir.contains("/DCIM")) {
                fails.add("截图目录落在共享存储/相册目录：" + shotDir);
            }
            java.io.File f = Shots.newFile(c);
            total++; if (!Shots.isShot(c, f.getAbsolutePath())) fails.add("isShot 认不出自己的截图");
            total++; if (Shots.isShot(c, "/sdcard/ArsNovaAgens/x.png")) fails.add("isShot 误判外部文件");
            // 落一个真文件再删
            try {
                f.getParentFile().mkdirs();
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(new byte[]{1, 2, 3});
                fo.close();
            } catch (Throwable ignored) {}
            Shots.delete(f.getAbsolutePath());
            total++; if (f.exists()) fails.add("delete 之后文件还在");
        } catch (Throwable t) {
            total += 5; fails.add("截图临时文件用例异常 " + t);
        }

        // ---- 会话搜索与导出 ----
        try {
            total++; String sn = SessionSearch.snippet("前文一段，关键命令 npm install 在后文", "NPM", 6);
            if (!sn.contains("npm install")) fails.add("片段应包含命中词，实际 " + sn);
            total++; if (!sn.startsWith("…") && !SessionSearch.snippet(
                    "npm install", "npm", 6).startsWith("npm")) fails.add("片段切分错");

            total++; org.json.JSONObject m1 = new org.json.JSONObject();
            m1.put("role", "user"); m1.put("content", "你好");
            if (!"你好".equals(SessionSearch.textOf(m1))) fails.add("textOf 字符串形式取错");

            total++; org.json.JSONObject m2 = new org.json.JSONObject();
            m2.put("role", "user");
            m2.put("content", new org.json.JSONArray().put(new org.json.JSONObject().put("text", "分片")));
            if (!"分片".equals(SessionSearch.textOf(m2))) fails.add("textOf 分片数组取错");

            total++; if (!"a-b-c".equals(SessionExport.safeName("a/b:c "))) {
                fails.add("safeName 应把危险字符变短横，实际 " + SessionExport.safeName("a/b:c "));
            }

            total++; org.json.JSONArray msgs = new org.json.JSONArray();
            msgs.put(new org.json.JSONObject().put("role", "system").put("content", "系统提示"));
            msgs.put(new org.json.JSONObject().put("role", "user").put("content", "问题"));
            msgs.put(new org.json.JSONObject().put("role", "assistant").put("content", "回答"));
            msgs.put(new org.json.JSONObject().put("role", "tool").put("content", "输出"));
            String md = SessionExport.toMarkdown("标题", msgs);
            total++; if (!md.contains("## 你") || !md.contains("## 助手")) fails.add("Markdown 缺角色小节");
            total++; if (md.contains("系统提示")) fails.add("系统提示不该出现在导出里");
            total++; if (!md.contains("> **工具返回**")) fails.add("工具输出应折成引用块");
        } catch (Throwable t) {
            total += 8; fails.add("会话工具用例异常 " + t);
        }

        // ---- 公式求值：给 xlsx 写缓存值用 ----
        try {
            org.json.JSONArray rows = new org.json.JSONArray(
                    "[ [\"甲\",\"乙\"], [12,30], [45,7], [\"合计\",\"\"] ]");
            total++; Double a = Formulas.eval("SUM(B2:B3)", rows);
            if (a == null || Math.abs(a - 37) > 0.001) fails.add("SUM(B2:B3) 应得 37，实际 " + a);

            total++; Double b = Formulas.eval("B2+B3", rows);
            if (b == null || Math.abs(b - 37) > 0.001) fails.add("B2+B3 应得 37，实际 " + b);

            total++; Double avg = Formulas.eval("AVERAGE(B2:B3)", rows);
            if (avg == null || Math.abs(avg - 18.5) > 0.001) fails.add("AVERAGE 应得 18.5，实际 " + avg);

            total++; if (Formulas.eval("NOSUCHFN(B2)", rows) != null) fails.add("不认识的函数应返回 null");
            total++; if (Formulas.eval("B2/0", rows) != null) fails.add("除零应返回 null");
            total++; if (Formulas.eval("B2+", rows) != null) fails.add("残缺表达式应返回 null");

            total++; int[] pos = Formulas.cellPos("B3");
            if (pos == null || pos[0] != 2 || pos[1] != 1) fails.add("B3 应解析为 [2][1]");
        } catch (Throwable t) {
            total += 7; fails.add("公式用例异常 " + t);
        }

        // ---- 预览类型判定：四种文档才走本地渲染 ----
        total++; if (!WebOffice.canRender("a.docx") || !WebOffice.canRender("b.XLSX")
                || !WebOffice.canRender("c.pdf") || !WebOffice.canRender("d.pptx")) {
            fails.add("四种文档都应判为可渲染");
        }
        total++; if (WebOffice.canRender("a.txt") || WebOffice.canRender("b.png")) {
            fails.add("文本/图片不该判为文档渲染");
        }
        total++; if (WebOffice.canRender("c.doc") || WebOffice.canRender("d.xls")) {
            fails.add("老格式（doc/xls）不该假装能渲染");
        }

        // ---- 列表显示：大小与项目名 ----
        total++; if (!"512 B".equals(Apks.humanSize(512))) fails.add("humanSize 字节档错");
        total++; if (!"2 KB".equals(Apks.humanSize(2048))) fails.add("humanSize KB 档错");
        total++; if (!"4.7 MB".equals(Apks.humanSize(4930000))) fails.add("humanSize MB 档错");
        total++; if (!"tarotduel".equals(Apks.projectName(new java.io.File("/x/apps/tarotduel/tarotduel-signed.apk")))) {
            fails.add("projectName 取错");
        }

        // ---- 停止原因文案：不能把看门狗说成"你按了停止" ----
        total++; if (!Agent.stopNote("user").contains("你按了停止")) fails.add("用户停止文案不对");
        total++; String wt = Agent.stopNote("watchdog-tool:sh");
        if (!wt.contains("sh") || wt.contains("你按了停止")) fails.add("工具超时文案不对");
        total++; String wi = Agent.stopNote("watchdog-idle");
        if (!wi.contains("150 秒") || wi.contains("你按了停止")) fails.add("空转文案不对");

        // ---- 崩溃日志挑拣：优先 FATAL，不刷屏 ----
        total++; String ch = ApkBuilder.crashHint(
                "I/x: 普通行\nE/AndroidRuntime: FATAL EXCEPTION: main\n  at demo.Crashme.onCreate");
        if (!ch.contains("FATAL")) fails.add("crashHint 应优先挑出 FATAL 行");
        total++; if (ApkBuilder.crashHint("I/x: 只有普通行").contains("FATAL")) {
            fails.add("没有 FATAL 时不该凭空出现");
        }
        total++; if (!ApkBuilder.crashHint("").isEmpty()) fails.add("空日志应返回空");

        // ---- 启动自查：前台判定与日志裁剪 ----
        total++; if (!ApkBuilder.resumedIs(
                "mResumedActivity: ActivityRecord{1 u0 com.arsnova.agent/.Main t1}", "com.arsnova.agent")) {
            fails.add("前台是这个包时应判为运行中");
        }
        total++; if (ApkBuilder.resumedIs(
                "mResumedActivity: ActivityRecord{1 u0 com.other/.Main t1}", "com.arsnova.agent")) {
            fails.add("前台是别的包时不该判为运行中");
        }
        total++; if (ApkBuilder.resumedIs("", "com.arsnova.agent")) fails.add("空输入应判为否");

        total++; String tail = ApkBuilder.tailMatching("a\nb\nc\nd\ne", 2);
        if (!tail.contains("d") || tail.contains("c")) fails.add("tailMatching 取错了行数");
        total++; if (!ApkBuilder.tailMatching("", 3).isEmpty()) fails.add("空文本应返回空");

        // ---- adb devices 解析：只认 device，不认 unauthorized/offline ----
        total++; if (!"127.0.0.1:5555".equals(AdbCli.parseSerial(
                "List of devices attached\n127.0.0.1:5555\tdevice\n"))) {
            fails.add("应认出 device 行");
        }
        total++; if (!AdbCli.parseSerial(
                "List of devices attached\n127.0.0.1:5555\tunauthorized\n").isEmpty()) {
            fails.add("unauthorized 不该当成可用设备");
        }
        total++; if (!AdbCli.parseSerial("List of devices attached\n\n").isEmpty()) {
            fails.add("空列表应返回空");
        }
        total++; if (!AdbCli.looksUnauthorized(
                "List of devices attached\n127.0.0.1:5555\tunauthorized\n")) {
            fails.add("应识别出 unauthorized");
        }
        total++; if (AdbCli.looksUnauthorized("List of devices attached\n")) {
            fails.add("没 unauthorized 时不该误报");
        }

        // ---- 附件卡片判定：只有被"点名"的才挂卡 ----
        File tmp = null;
        try {
            tmp = new File(c.getCacheDir(), "unit-card.html");
            FileOutputStream os = new FileOutputStream(tmp);
            os.write("<html>x</html>".getBytes("UTF-8"));
            os.close();
            total++; if (!Attach.shouldCard(tmp, "结果在 unit-card.html 里")) fails.add("点名了却没判要挂卡");
            total++; if (Attach.shouldCard(tmp, "我做好了，没有提到文件名")) fails.add("没点名却判要挂卡");
            total++; if (Attach.shouldCard(tmp, "")) fails.add("空回答不该挂卡");
        } catch (Throwable t) {
            total += 3; fails.add("卡片用例异常 " + t);
        } finally {
            if (tmp != null) tmp.delete();
        }

        // ---- 2026-12-26 安全 Medium：危险代码判定（python / node / npm）/ 迁移偏好白名单 ----
        total++; if (!Run.dangerousCode("import shutil; shutil.rmtree('/sdcard')")) fails.add("python rmtree 应算危险代码");
        total++; if (!Run.dangerousCode("import os; os.system('pm uninstall x')")) fails.add("python os.system 应算危险代码");
        total++; if (!Run.dangerousCode("const {execSync} = require('child_process'); execSync('id')")) fails.add("node child_process 应算危险代码");
        total++; if (!Run.dangerousCode("require('fs').rmSync('/sdcard/x', {recursive:true})")) fails.add("node rmSync 应算危险代码");
        total++; if (Run.dangerousCode("print(sum(range(10)))")) fails.add("普通 python 不该算危险代码");
        total++; if (Run.dangerousCode("console.log(1 + 1)")) fails.add("普通 node 不该算危险代码");
        total++; if (!Run.dangerousCode("from shutil import rmtree\nrmtree('/sdcard/Download')")) fails.add("from-import rmtree 应算危险代码");
        total++; if (!Run.dangerousCode("import os as o; o.system('id')")) fails.add("import as 别名应算危险代码");
        total++; if (Run.dangerousCode("shutil.rmtree('build')")) fails.add("相对路径 rmtree 不该算危险代码");
        total++; if (!Run.dangerousCommand("node -e \"require('fs').rmSync('/sdcard/Download',{recursive:true})\"")) fails.add("sh 内联 node 危险代码应算危险命令");
        total++; if (!Run.dangerousNpm("install")) fails.add("npm install 应算危险");
        total++; if (!Run.dangerousNpm("init")) fails.add("npm init 应算危险");
        total++; if (Run.dangerousNpm("ls")) fails.add("npm ls 不该算危险");
        total++; if (MigratePolicy.sanitizeValue("reasoning_effort", 1) != null) fails.add("reasoning_effort 非字符串应丢弃");
        total++; if (MigratePolicy.sanitizeValue("max_turns", 99999) != (Object) 400) fails.add("max_turns 应钳到 400");
        total++; if (!MigratePolicy.importableKey("reasoning_effort")) fails.add("reasoning_effort 应可迁移");
        total++; if (MigratePolicy.importableKey("exec_ok_p1")) fails.add("exec_ok_ 绝不能迁移");
        total++; if (MigratePolicy.importableKey("mode")) fails.add("mode 绝不能迁移");
        total++; if (MigratePolicy.importableKey("plug_on_p1")) fails.add("plug_on_ 绝不能迁移");
        total++; if (!MigratePolicy.consentKey("exec_ok_p1") || !MigratePolicy.consentKey("market_ok_p1")
                || !MigratePolicy.consentKey("uiplug_key_x")) fails.add("同意键识别漏了");
        total++; if (MigratePolicy.consentKey("reasoning_effort")) fails.add("普通键不该当同意键");

        return new Result(total, total - fails.size(), fails);
    }
}

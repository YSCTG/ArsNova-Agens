package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 外部插件（.anp）接入内核的适配层。
 *
 * 以前有两条注册通道：
 *   内置能力 → Kernel.register(Pkg)
 *   外部插件 → Plugin.java 自己维护一份 tools 列表
 * 结果是同一件事要写两遍：开关两套、权限两套、对账两套。
 *
 * 现在外部插件也注册成 `Kernel.Pkg`，source = "anp"，于是它自动获得：
 *   · 归属（ownerOf / allowed）
 *   · 开关（Kernel.setOn，和内置包同一套）
 *   · 权限闸门（走 ctx.gate）
 *   · 对账（audit_tools.py 能看见）
 *
 * 唯一的差别只剩"实现怎么写"：内置包是 Java 类，外部包是声明式的五种动作
 * （http / app / file / html / python），最终都落到 `PkgTool.call()`。
 */
public final class PkgExt {

    private PkgExt() {}

    /** 给一个插件建一个能力包，并登记它所有工具的归属。 */
    public static Kernel.Pkg register(Plugin p, Context c) {
        Kernel.Pkg pkg = new Kernel.Pkg("anp:" + p.id, p.name == null ? p.id : p.name);
        pkg.source = "anp";
        pkg.scope = p.scope();   // lab 的只在 ArsNova Mode 里加载
        pkg.version = p.version == null ? "1.0" : p.version;
        pkg.requires.add("core");
        // 在设置页的「插件」列表里露面：和内置能力同一张表，不再另开一节
        pkg.label = p.name == null ? p.id : p.name;
        pkg.hint = "外置插件 · v" + (p.version == null ? "1.0" : p.version)
                + " · " + p.tools.length() + " 个工具";

        List<String> names = new ArrayList<>();
        for (int i = 0; i < p.tools.length(); i++) {
            JSONObject def = p.tools.optJSONObject(i);
            if (def == null) continue;
            String name = def.optString("name", "");
            JSONObject impl = def.optJSONObject("impl");
            if (name.isEmpty() || impl == null) continue;

            String cap = capOf(impl.optString("kind", ""));
            if (cap.isEmpty()) continue;                 // 不认识的动作不注册
            if (!p.capabilities.contains(cap)) continue; // 插件没申请这个能力

            pkg.tools.add(new Declarative(p, def, cap));
            names.add(name);
        }

        Kernel.register(pkg);
        if (!names.isEmpty()) {
            Kernel.declare(pkg.id, names.toArray(new String[0]));
        }
        return pkg;
    }

    /** 声明式动作 → 能力档位。 */
    public static String capOf(String kind) {
        if ("http".equals(kind)) return "net.fetch";
        if ("app".equals(kind)) return "app.launch";
        if ("file".equals(kind)) return "fs.read";
        if ("html".equals(kind)) return "agent.render";
        if ("python".equals(kind)) return "shell";
        return "";
    }

    /** 一个插件工具：本质上就是把 Plugin.call 包成 PkgTool。 */
    static final class Declarative extends Kernel.PkgTool {
        private final Plugin plugin;
        private final JSONObject def;
        private final String cap;

        Declarative(Plugin plugin, JSONObject def, String cap) {
            this.plugin = plugin;
            this.def = def;
            this.cap = cap;
        }

        public String name() { return def.optString("name", ""); }
        public String capability() { return cap; }

        public String description() {
            String d = def.optString("description", "");
            String kind = def.optJSONObject("impl") == null ? "" : def.optJSONObject("impl").optString("kind", "");
            return (d.isEmpty() ? def.optString("name", "") : d) + "（插件 " + plugin.id + " · " + kind + "）";
        }

        public JSONObject schema() throws Exception {
            JSONObject schema = new JSONObject();
            schema.put("type", "object");
            schema.put("properties", new JSONObject());
            String sp = def.optString("schema", "");
            if (!sp.isEmpty()) {
                File f = new File(plugin.dir, sp);
                if (f.isFile()) {
                    try { schema = new JSONObject(Plugin.readText(f)); } catch (Exception ignored) {}
                }
            }
            return schema;
        }

        public String call(JSONObject args, final Kernel.Ctx ctx) {
            // 闸门统一走宿主：外部插件与自己人用同一套策略，不再各有一套 allow()
            return Plugin.call(ctx.app(), java.util.Collections.singletonList(plugin),
                    name(), args, new Plugin.Gate() {
                        @Override public boolean allow(String c, String target) {
                            return ctx.gate(c, target);
                        }
                    });
        }
    }
}

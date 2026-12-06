package com.arsnova.agens;

import android.content.Context;

import org.json.JSONObject;

/**
 * MCP 服务器 → 能力包。
 *
 * 一个 MCP 服务器就是一组外部工具，和插件、内置包同一种东西。
 * 以前它们是 Agent 里一个 `mcpIndex` 映射表，现在每个服务器是一个包：
 * 有名字、有开关、有归属，关掉就真的调不到。
 *
 * 和桌面版一致：`mcp-client` 在那里也是一个插件。
 */
public final class PkgMcp {

    private PkgMcp() {}

    /** 把所有启用的 MCP 服务器注册成包。连不上的服务器自动没有工具（失败即关闭）。 */
    /** 设置页「MCP」这一节：服务器列表 + 添加入口，全部由包描述。 */
    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("mcp", "MCP");
        p.version = "1.0";
        p.label = "MCP";
        p.hint = "外部工具服务器（HTTP / stdio）";
        p.sections.add(new McpSection());
        Kernel.register(p);
    }

    static final class McpSection implements Kernel.SettingsSection {
        public String id() { return "mcp"; }
        public String title() { return "MCP"; }
        public int order() { return 50; }

        public void fill(Context c, android.widget.LinearLayout card, Kernel.Rows r) {
            final SettingsActivity a = (SettingsActivity) c;
            java.util.List<Mcp.Server> ms = Mcp.servers(c);
            if (ms.isEmpty()) {
                r.row("还没有 server", "支持 HTTP 传输的 MCP server", null);
            } else {
                for (final Mcp.Server s : ms) {
                    r.toggle(s.name, s.isStdio() ? ("命令：" + s.command) : s.url, s.enabled,
                            new android.widget.CompoundButton.OnCheckedChangeListener() {
                                @Override public void onCheckedChanged(android.widget.CompoundButton btn, boolean on) {
                                    Mcp.setEnabled(c, s.name, on);
                                }
                            });
                }
            }
            r.row("添加 MCP server", "名字 + URL（HTTP）或本地命令（stdio）",
                    new android.view.View.OnClickListener() {
                        @Override public void onClick(android.view.View v) { a.askMcpPub(); }
                    });
        }
    }

    /** 宿主通过 PkgDex.call 调它（这个类在 dex 里，宿主不能直接引用）。 */
    public static void registerAll(Context c) {
        for (Mcp.Server s : Mcp.all(c)) {
            if (!s.enabled) continue;
            try {
                register(s);
            } catch (Throwable e) {
                android.util.Log.w("ARN", "MCP 装进内核失败：" + s.name + " " + e);
            }
        }
    }

    private static void register(Mcp.Server s) {
        java.util.List<JSONObject> tools = Mcp.listTools(s);
        if (tools == null || tools.isEmpty()) return;

        Kernel.Pkg p = new Kernel.Pkg("mcp:" + s.name, "MCP · " + s.name);
        p.version = "1.0";
        p.source = "mcp";

        java.util.List<String> names = new java.util.ArrayList<>();
        for (JSONObject t : tools) {
            String tname = t.optString("name", "");
            if (tname.isEmpty()) continue;
            String full = Mcp.toolName(s.name, tname);
            p.tools.add(new Remote(s, t, full));
            names.add(full);
        }
        if (names.isEmpty()) return;

        Kernel.register(p);
        Kernel.declare(p.id, names.toArray(new String[0]));
    }

    /** 一个 MCP 工具：转发到服务器。 */
    static final class Remote extends Kernel.PkgTool {
        private final Mcp.Server server;
        private final JSONObject def;
        private final String full;

        Remote(Mcp.Server s, JSONObject def, String full) {
            this.server = s;
            this.def = def;
            this.full = full;
        }

        public String name() { return full; }
        public String capability() { return "mcp.call"; }

        public String description() {
            return "MCP[" + server.name + "] " + def.optString("description", def.optString("name", ""));
        }

        public JSONObject schema() throws Exception {
            JSONObject sc = def.optJSONObject("inputSchema");
            if (sc == null) {
                sc = new JSONObject();
                sc.put("type", "object");
                sc.put("properties", new JSONObject());
            }
            return sc;
        }

        public String call(JSONObject args, Kernel.Ctx ctx) {
            if (!ctx.gate("mcp.call", server.name + "/" + def.optString("name", ""))) {
                return ctx.denied("mcp.call");
            }
            ctx.onTool("mcp", server.name + " · " + def.optString("name", ""));
            return Mcp.call(server, def.optString("name", ""), args);
        }
    }
}

package com.arsnova.agens;

import org.json.JSONObject;

import java.io.File;

/**
 * 能力包：开发与诊断。
 *
 * 已搬：dev_selfcheck（端上自检）、dev_webui（本地前端）。
 * 待搬：dev_diag / dev_info / dev_export —— 它们要读 Agent 内部状态，
 *      等"诊断信息该由谁提供"定下来再搬，不要为了搬而搬。
 */
public final class PkgDev {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("devtools", "开发与诊断");
        p.version = "1.1";
        p.tools.add(new SelfCheckTool());
        // 自检本体在包里，通过桥回去给宿主用
        SelfCheckBridge.set(new SelfCheckBridge.Impl() {
            @Override public String report(android.content.Context c) { return SelfCheck.report(c); }
            @Override public java.util.List<?> run(android.content.Context c) { return SelfCheck.run(c); }
        });
        p.tools.add(new WebUiTool());
        p.tools.add(new Diag());
        p.tools.add(new Info());
        p.tools.add(new Export());
        Kernel.register(p);
    }

    static final class SelfCheckTool extends Kernel.PkgTool {
        public String name() { return "dev_selfcheck"; }
        public String capability() { return "fs.read"; }
        public String description() { return "跑一遍端上自检，报告各子系统是否正常。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            ctx.onTool("dev_selfcheck", "端上自检");
            return SelfCheck.report(ctx.app());
        }
    }

    static final class WebUiTool extends Kernel.PkgTool {
        public String name() { return "dev_webui"; }
        public String capability() { return "net.listen"; }
        public String description() {
            return "起本地 http 服务托管前端；traffic=true 时导出前端请求记录。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"traffic"}, new String[]{"boolean"},
                    new String[]{"导出前端请求记录而不是启动服务"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            if (a.optBoolean("traffic", false)) {
                java.io.File out = new java.io.File(ctx.workspace(), "webui-traffic.log");
                String where = WebUi.dumpTo(ctx.app(), out);
                return "前端请求记录已写入 " + where + "：\n" + WebUi.traffic();
            }
            int port = WebUi.start(ctx.app());
            if (port == 0) return "错误：本地 http 服务起不来";
            return "本地 UI 已启动：" + WebUi.url()
                    + "\n用 browser_open 打开它就能看到真实前端。";
        }
    }

    static final class Diag extends Kernel.PkgTool {
        public String name() { return "dev_diag"; }
        public String capability() { return "fs.read"; }
        public String description() { return "看最近的审计记录。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "out", "template", "values", "styles", "xlsx", "pptx", "max_chars", "lines"},
                    new String[]{"string", "string", "string", "object", "array", "object", "object", "integer", "integer"},
                    new String[]{"路径", "输出路径", "模板路径", "占位符值", "样式规则", "xlsx 规则", "pptx 规则", "最多字符", "日志行数"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            android.content.Context c = ctx.app();
            
                int want = Math.max(5, Math.min(200, a.optInt("lines", 40)));
                File log = new File(ctx.app().getFilesDir(), "audit.log");
                if (!log.isFile()) return "还没有审计记录（audit.log 不存在）。";
                java.util.List<String> all = new java.util.ArrayList<>();
                try {
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(new java.io.FileInputStream(log), "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) all.add(line);
                    br.close();
                } catch (Exception e) {
                    return "读审计失败：" + e.getMessage();
                }
                int from = Math.max(0, all.size() - want);
                StringBuilder sb = new StringBuilder();
                for (int i = from; i < all.size(); i++) sb.append(all.get(i)).append('\n');
                return "最近 " + (all.size() - from) + " 条审计（共 " + all.size() + "）：\n" + sb;
            
        }
    }

    /** 一眼看清版本、设备、工作区、会话。 */
    static final class Info extends Kernel.PkgTool {
        public String name() { return "dev_info"; }
        public String capability() { return "fs.read"; }
        public String description() { return "版本、设备、工作区、会话等自检信息。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return ctx.host().info(); }
    }

    /** 导出审计日志。 */
    static final class Export extends Kernel.PkgTool {
        public String name() { return "dev_export"; }
        public String capability() { return "fs.read"; }
        public String description() { return "把最近的审计日志导出成可读文本。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) { return ctx.host().exportLog(); }
    }
}

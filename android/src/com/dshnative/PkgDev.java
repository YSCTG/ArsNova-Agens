package com.dshnative;

import org.json.JSONObject;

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
        p.tools.add(new WebUiTool());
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
}

package com.dshnative;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;

/**
 * 能力包：文档（Office）。
 *
 * 这是"一切皆插件"的第一个搬进内核的包，验证接口设计。
 * 工具体从 Agent 里原样搬过来，逻辑没动——搬的是**归属**，不是实现。
 *
 * 已迁移：office_preview、office_pdf
 * 待迁移：office_write、office_read、office_template、office_restyle
 *         （它们各自几百行，一次搬一个，避免一次性搅动核心）
 */
public final class PkgOffice {

    public static final String ID = "office";

    private PkgOffice() {}

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg(ID, "文档与表格");
        p.version = "1.0";
        p.core = false;                       // 可以关：关掉后 6 个工具真的不存在
        p.config.add(new Kernel.Conf("engine", "boolean", "使用内置排版引擎", "true"));

        p.tools.add(new PreviewTool());
        p.tools.add(new PdfTool());

        Kernel.register(p);
    }

    // ===================== office_preview =====================

    static final class PreviewTool extends Kernel.PkgTool {
        public String name() { return "office_preview"; }
        public String capability() { return "fs.write"; }

        public String description() {
            return "把刚生成的 pdf / html 渲染成图，**直接把图给你看**，用来检查排版效果。\n"
                    + "不要为了看效果去起本地服务器（http.server 这类命令永不返回，会把任务挂死）。\n"
                    + "pdf 渲染指定页（默认第 1 页）；html 整页截图。渲染完这张图会在下一轮作为图片给你。\n"
                    + "同类文件（docx/xlsx/pptx）也能渲染第一页。";
        }

        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(
                    ToolCatalog.props(new String[]{"path", "page", "pages"},
                            new String[]{"string", "integer", "string"},
                            new String[]{"pdf / html / pptx 的路径", "PDF 页码，1 起，默认 1",
                                    "多页对照：\"1-3\" / \"1,3,5\" / \"all\"，给这个就忽略 page"}),
                    new String[]{"path"});
        }

        public String call(JSONObject a, Kernel.Ctx ctx) {
            String p = a.optString("path", "");
            if (p.isEmpty()) return "错误：path 不能为空";
            File src = new File(p);
            if (!src.isAbsolute()) src = new File(ctx.workspace(), p);
            if (!src.isFile()) return "错误：文件不存在 " + src.getAbsolutePath();

            int page = a.optInt("page", 1);
            String pages = a.optString("pages", "").trim();
            boolean multi = !pages.isEmpty();
            File out = new File(ctx.workspace(),
                    "preview-" + src.getName().replaceAll("\\.[^.]+$", "")
                            + (multi ? "-multi" : (page > 1 ? "-p" + page : "")) + ".png");

            ctx.onTool("office_preview", src.getName());
            String err = multi
                    ? Preview.renderMulti(ctx.app(), src, pages, out)
                    : Preview.render(ctx.app(), src, page, out);
            if (err != null) return "错误：" + err;

            ctx.attachImage(out);
            return "已渲染：" + out.getAbsolutePath()
                    + "（下一轮你会直接看到这张图，可据此调整排版）";
        }
    }

    // ===================== office_pdf =====================

    static final class PdfTool extends Kernel.PkgTool {
        public String name() { return "office_pdf"; }
        public String capability() { return "fs.write"; }

        public String description() {
            return "把 docx / xlsx / pptx 转成矢量 PDF：文字可选可搜、表格按内容分页。"
                    + "走内置 LibreOffice 引擎，和电脑版同一套排版。";
        }

        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(
                    ToolCatalog.props(new String[]{"path", "out"},
                            new String[]{"string", "string"},
                            new String[]{"docx / xlsx / pptx 路径",
                                    "输出 PDF 路径（默认同名 .pdf）"}),
                    new String[]{"path"});
        }

        public String call(JSONObject a, Kernel.Ctx ctx) {
            String rel = a.optString("path", "").trim();
            if (rel.isEmpty()) return "错误：需要 path";
            File srcF = new File(rel);
            if (!srcF.isAbsolute()) srcF = new File(ctx.workspace(), rel);
            if (!srcF.isFile()) return "错误：找不到 " + rel;

            String outRel = a.optString("out", "").trim();
            if (outRel.isEmpty()) {
                String base = srcF.getName();
                int dot = base.lastIndexOf('.');
                outRel = (dot > 0 ? base.substring(0, dot) : base) + ".pdf";
            }
            File outF = new File(outRel);
            if (!outF.isAbsolute()) outF = new File(ctx.workspace(), outRel);

            ctx.onTool("office_pdf", outF.getName());
            String err = LokEngine.toPdf(ctx.app(), srcF, outF);
            if (err != null) return "转 PDF 失败：" + err + "（引擎未就绪，可重开一次 App 再试）";

            long size = outF.length();
            return "已生成 " + outF.getName() + "（" + (size / 1024) + " KB）。"
                    + "矢量 PDF：文字可选可搜，表格按内容分页。";
        }
    }
}

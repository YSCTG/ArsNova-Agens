package com.arsnova.agens;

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
        p.tools.add(new Read());
        p.tools.add(new Restyle());
        p.tools.add(new Template());
        p.tools.add(new Write());

        Kernel.register(p);
        // 把文档引擎自己注册进桥：宿主那边的 Office.write 才能落到这里
        OfficeBridge.set(new OfficeImpl());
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

        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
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

        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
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

    static final class Read extends Kernel.PkgTool {
        public String name() { return "office_read"; }
        public String capability() { return "fs.read"; }
        public String description() { return "读文档正文（引擎解析，域/编号/合并单元格都摊平）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "out", "template", "values", "styles", "xlsx", "pptx", "max_chars", "lines"},
                    new String[]{"string", "string", "string", "object", "array", "object", "object", "integer", "integer"},
                    new String[]{"路径", "输出路径", "模板路径", "占位符值", "样式规则", "xlsx 规则", "pptx 规则", "最多字符", "日志行数"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
            
                String p0 = a.optString("path", "").trim();
                if (p0.isEmpty()) return "错误：path 为空";
                int max = a.optInt("max_chars", 6000);
                if (max < 500) max = 500;
                if (max > 30000) max = 30000;
                java.io.File rf = new java.io.File(p0);
            // 先用引擎读（和电脑版同一套解析：域、编号、合并单元格都由它摊平）；
            // xlsx 仍走结构化读取，因为引擎的文本导出只有第一张表。
            boolean calc = p0.toLowerCase().endsWith(".xlsx") || p0.toLowerCase().endsWith(".xls");
            if (!calc) {
                String engine = LokEngine.extractText(c, rf);
                if (engine != null && !engine.trim().isEmpty()) {
                    return engine.length() > max ? engine.substring(0, max) + "\n…（已截断）" : engine;
                }
            }
            return OfficeRead.summary(rf, max);
            
        }
    }

    static final class Restyle extends Kernel.PkgTool {
        public String name() { return "office_restyle"; }
        public String capability() { return "fs.write"; }
        public String description() { return "按规则改一份文档的样式（原地或另存）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "out", "template", "values", "styles", "xlsx", "pptx", "max_chars", "lines"},
                    new String[]{"string", "string", "string", "object", "array", "object", "object", "integer", "integer"},
                    new String[]{"路径", "输出路径", "模板路径", "占位符值", "样式规则", "xlsx 规则", "pptx 规则", "最多字符", "日志行数"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
            
                String src = a.optString("path", "").trim();
                if (src.isEmpty()) return "错误：path 为空";
                String dst = a.optString("out", "").trim();
                if (dst.isEmpty()) dst = src;
                org.json.JSONObject sp = new org.json.JSONObject();
                sp.put("styles", a.optJSONArray("styles") == null ? new org.json.JSONArray() : a.optJSONArray("styles"));
                if (a.optJSONObject("xlsx") != null) sp.put("xlsx", a.optJSONObject("xlsx"));
                if (a.optJSONObject("pptx") != null) sp.put("pptx", a.optJSONObject("pptx"));
                return OfficeRestyle.run(new java.io.File(src), new java.io.File(dst), sp);
            
        }
    }

    static final class Template extends Kernel.PkgTool {
        public String name() { return "office_template"; }
        public String capability() { return "fs.write"; }
        public String description() { return "用模板填占位符（${key} / {{key}} / [[key]]）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"path", "out", "template", "values", "styles", "xlsx", "pptx", "max_chars", "lines"},
                    new String[]{"string", "string", "string", "object", "array", "object", "object", "integer", "integer"},
                    new String[]{"路径", "输出路径", "模板路径", "占位符值", "样式规则", "xlsx 规则", "pptx 规则", "最多字符", "日志行数"}),
                    new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            android.content.Context c = ctx.app();
            
                String tplRel = a.optString("template", "").trim();
                String outRel = a.optString("out", "").trim();
                if (tplRel.isEmpty() || outRel.isEmpty()) return "错误：需要 template 和 out";
                File tpl = new File(tplRel);
                if (!tpl.isAbsolute()) tpl = new File(ctx.workspace(), tplRel);
                if (!tpl.isFile()) return "错误：找不到模板 " + tplRel;
                File dst = new File(outRel);
                if (!dst.isAbsolute()) dst = new File(ctx.workspace(), outRel);

                org.json.JSONObject vals = a.optJSONObject("values");
                java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
                if (vals != null) {
                    java.util.Iterator<String> it = vals.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        map.put(k, vals.optString(k, ""));
                    }
                }
                ctx.onTool("office_template", tpl.getName() + " → " + dst.getName());
                // 可选：追加一段结构化正文（同一套 DocxRich 规格），模板管版式、结构管内容
                String appendBlocks = null;
                org.json.JSONObject append = a.optJSONObject("append");
                if (append != null) {
                    appendBlocks = DocxRich.blocks(append, ctx.workspace());
                }
                try {
                    OfficeTemplate.Result r = OfficeTemplate.fill(tpl, map, dst, appendBlocks);
                    StringBuilder msg = new StringBuilder("已生成 " + dst.getName()
                            + "（替换 " + r.replaced + " 处）");
                    if (r.missing > 0) {
                        msg.append("。有 ").append(r.missing).append(" 个占位符没替换：")
                           .append(r.unresolved)
                           .append("——多半是被 Word 拆成了多段文字，建议在模板里重新打一遍占位符。");
                    }
                    return msg.toString();
                } catch (Exception e) {
                    return "填充失败：" + e.getMessage();
                }
            
        }
    }

    /** 生成文档：docx / xlsx / pptx，可顺带预览成图。 */
    static final class Write extends Kernel.PkgTool {
        public String name() { return "office_write"; }
        public String capability() { return "fs.write"; }
        public String description() {
            return "按 spec 生成 docx / xlsx / pptx。preview=true 时生成完立刻渲染成图给你看。";
        }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"format", "path", "spec", "preview"},
                    new String[]{"string", "string", "object", "boolean"},
                    new String[]{"docx/xlsx/pptx", "输出路径", "文档结构", "是否自动预览"}),
                    new String[]{"format", "path"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {

                        String fmt = a.optString("format", "");
                        String path = a.optString("path", "");
                        if (path.isEmpty()) return "错误：path 不能为空";
                        File f = new File(path);
                        if (!f.isAbsolute()) f = new File(ctx.workspace(), path);
                        JSONObject spec = a.optJSONObject("spec");
                        ctx.onTool("office_write", fmt + " → " + f.getName());
                        String res = Office.write(ctx.app(), fmt, f.getAbsolutePath(),
                                spec == null ? "{}" : spec.toString());
                        // preview:true —— 生成完立刻渲染，把图交给模型，省一次往返
                        boolean wantPreview = a.optBoolean("preview", false)
                                || (spec != null && spec.optBoolean("preview", false));
                        if (wantPreview && res != null && !res.startsWith("错误")) {
                            File shot = new File(ctx.workspace(),
                                    "preview-" + f.getName().replaceAll("\\.[^.]+$", "") + ".png");
                            String err = Preview.render(ctx.app(), f, 1, shot);
                            if (err == null) {
                                ctx.attachImage(new File(shot.getAbsolutePath()));
                                res += "\n已自动预览（下一轮你会看到这张图）。"
                                        + "看到问题就直接改 spec 重新生成一次，不必先问我——"
                                        + "最多再调一次，避免来回改；没问题就一句话说明你检查了什么。";
                            } else {
                                res += "\n（自动预览失败：" + err + "）";
                            }
                        }
                        return res;
        
        }
    }
}

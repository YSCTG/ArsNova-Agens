package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 富文本 pptx 写入器。
 *
 * 和 docx / xlsx 一条思路：python-pptx 在手机上没有，就把 PresentationML 写对。
 * 这里不依赖母版占位符——每页都显式画形状（色带、标题框、正文框、页码、图片），
 * 所以排出来的样子由代码决定，不会因为母版缺占位符而跑版。
 *
 * 规格（office_write 的 spec.pptx）：
 * {
 *   "pptx": {
 *     "size": "16:9",                                  // 或 4:3
 *     "theme": {"bg":"#0F1115","ink":"#FFFFFF","accent":"#E46F24","muted":"#9AA0A6"},
 *     "slides": [
 *       {"layout":"title","kicker":"ARSNOVA AGENS","title":"季度复盘","subtitle":"2026 Q4"},
 *       {"layout":"bullets","title":"完成的三件事",
 *        "bullets":[{"t":"接入引擎"},{"t":"富文本写作"},{"t":"表格与图片","lvl":1}]},
 *       {"layout":"image","title":"架构","image":"out/a.png","caption":"引擎跑在进程内"}
 *     ]
 *   }
 * }
 */
public final class PptxRich {

    private PptxRich() {}

    private static final long EMU_W_169 = 12192000L;
    private static final long EMU_H_169 = 6858000L;
    private static final long EMU_W_43 = 9144000L;
    private static final long EMU_H_43 = 6858000L;

    public static String write(File out, JSONObject spec) {
        try {
            JSONObject theme = spec.optJSONObject("theme");
            String bg = hex(theme, "bg", "#0F1115");
            String ink = hex(theme, "ink", "#FFFFFF");
            String accent = hex(theme, "accent", "#E46F24");
            String muted = hex(theme, "muted", "#9AA0A6");

            boolean wide = !"4:3".equals(spec.optString("size", "16:9"));
            long W = wide ? EMU_W_169 : EMU_W_43;
            long H = wide ? EMU_H_169 : EMU_H_43;

            JSONObject master = spec.optJSONObject("master");
            JSONArray slides = spec.optJSONArray("slides");
            if (slides == null || slides.length() == 0) return "错误：slides 不能为空";

            boolean anyNotes = false;
            for (int i = 0; i < slides.length(); i++) {
                JSONObject s0 = slides.optJSONObject(i);
                if (s0 != null && !s0.optString("notes", "").isEmpty()) { anyNotes = true; break; }
            }

            Media media = new Media();
            Charts charts = new Charts();
            List<String> slideXml = new ArrayList<>();
            for (int i = 0; i < slides.length(); i++) {
                JSONObject s = slides.optJSONObject(i);
                if (s == null) s = new JSONObject();
                slideXml.add(slide(s, i + 1, slides.length(), W, H, bg, ink, accent, muted,
                        media, charts, master, out.getParentFile()));
            }

            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
                put(z, "[Content_Types].xml", contentTypes(slides.length(), media, charts));
                put(z, "_rels/.rels", relsRoot());
                put(z, "ppt/presentation.xml", presentation(W, H, slides.length(), anyNotes));
                put(z, "ppt/_rels/presentation.xml.rels", presentationRels(slides.length(), anyNotes));
                put(z, "ppt/theme/theme1.xml", themeXml(ink, bg, accent));
                put(z, "ppt/slideMasters/slideMaster1.xml", master(bg));
                put(z, "ppt/slideMasters/_rels/slideMaster1.xml.rels", masterRels());
                put(z, "ppt/slideLayouts/slideLayout1.xml", layout());
                put(z, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", layoutRels());
                if (anyNotes) {
                    put(z, "ppt/notesMasters/notesMaster1.xml", notesMasterXml());
                    put(z, "ppt/notesMasters/_rels/notesMaster1.xml.rels", notesMasterRels());
                }
                for (int i = 0; i < slideXml.size(); i++) {
                    put(z, "ppt/slides/slide" + (i + 1) + ".xml", slideXml.get(i));
                    JSONObject s0 = slides.optJSONObject(i);
                    String note = s0 == null ? "" : s0.optString("notes", "");
                    put(z, "ppt/slides/_rels/slide" + (i + 1) + ".xml.rels",
                            slideRels(media, charts, i + 1, !note.isEmpty()));
                    if (!note.isEmpty()) {
                        put(z, "ppt/notesSlides/notesSlide" + (i + 1) + ".xml", notesSlideXml(note));
                        put(z, "ppt/notesSlides/_rels/notesSlide" + (i + 1) + ".xml.rels", notesSlideRels());
                    }
                }
                for (Media.Entry e : media.entries) putBytes(z, "ppt/media/" + e.name, e.bytes);
                for (Charts.Entry c : charts.entries) put(z, "ppt/charts/" + c.name, c.xml);
            }
            return null;
        } catch (Throwable t) {
            return "pptx 生成失败：" + t.getMessage();
        }
    }

    // ===================== 单页 =====================

    private static String slide(JSONObject s, int page, int total, long W, long H,
                                String bg, String ink, String accent, String muted,
                                Media media, Charts charts, JSONObject master, File baseDir) {
        String layout = s.optString("layout", "bullets");
        StringBuilder sp = new StringBuilder();

        // 背景
        sp.append(rect("bg", 0, 0, W, H, bg, null));

        long pad = W / 12;               // 左右留白 ≈ 1/12 页宽
        long top = H / 8;
        long barW = 120000;              // 细色带

        if ("title".equals(layout)) {
            String kicker = s.optString("kicker", "");
            if (!kicker.isEmpty()) {
                sp.append(text("kicker", pad, top, W - 2 * pad, 400000, 1200,
                        accent, true, false, kicker, 0, 0));
            }
            sp.append(text("title", pad, H / 2 - 900000, W - 2 * pad, 1200000, 4000,
                    ink, true, false, s.optString("title", ""), 0, 0));
            sp.append(rect("bar", pad, H / 2 + 380000, 900000, 60000, accent, null));
            String sub = s.optString("subtitle", "");
            if (!sub.isEmpty()) {
                sp.append(text("sub", pad, H / 2 + 520000, W - 2 * pad, 700000, 1800,
                        muted, false, false, sub, 0, 0));
            }
        } else if ("image".equals(layout)) {
            String title = s.optString("title", "");
            if (!title.isEmpty()) {
                sp.append(rect("bar", pad, top - 150000, barW, 60000, accent, null));
                sp.append(text("title", pad, top, W - 2 * pad, 800000, 2800, ink, true, false, title, 0, 0));
                top += 900000;
            }
            JSONObject img = s.optJSONObject("image");
            if (img != null) {
                long boxW = W - 2 * pad;
                long boxH = H - top - H / 6;
                sp.append(picture("pic", img, media, baseDir, pad, top, boxW, boxH, accent, page));
            }
            String cap = s.optString("caption", "");
            if (!cap.isEmpty()) {
                sp.append(text("cap", pad, H - H / 6 + 60000, W - 2 * pad, 400000, 1200,
                        muted, false, false, cap, 0, 0));
            }
        } else if ("two".equals(layout)) {
            // 左文右图
            String title = s.optString("title", "");
            if (!title.isEmpty()) {
                sp.append(rect("bar", pad, top - 160000, barW, 60000, accent, null));
                sp.append(text("title", pad, top, W - 2 * pad, 800000, 2800, ink, true, false, title, 0, 0));
                top += 950000;
            }
            long half = (W - 3 * pad) / 2;
            StringBuilder body = new StringBuilder();
            JSONArray arr = s.optJSONArray("bullets");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    Object o = arr.opt(i);
                    int lvl = 0;
                    String t;
                    if (o instanceof JSONObject) { lvl = ((JSONObject) o).optInt("lvl", 0); t = ((JSONObject) o).optString("t", ""); }
                    else t = String.valueOf(o);
                    body.append(paragraph(t, lvl, ink, accent));
                }
            }
            sp.append(textBox("left", pad, top, half - 100000, H - top - H / 6, body.toString()));
            JSONObject img = s.optJSONObject("image");
            if (img != null) {
                sp.append(picture("pic", img, media, baseDir,
                        pad + half + 200000, top, half, H - top - H / 6, accent, page));
            }
        } else if ("table".equals(layout)) {
            String title = s.optString("title", "");
            if (!title.isEmpty()) {
                sp.append(rect("bar", pad, top - 160000, barW, 60000, accent, null));
                sp.append(text("title", pad, top, W - 2 * pad, 800000, 2800, ink, true, false, title, 0, 0));
                top += 950000;
            }
            sp.append(tableFrame(s.optJSONObject("table"), pad, top, W - 2 * pad,
                    H - top - H / 6, ink, accent, header3(s)));
        } else if ("chart".equals(layout)) {
            String title = s.optString("title", "");
            if (!title.isEmpty()) {
                sp.append(rect("bar", pad, top - 160000, barW, 60000, accent, null));
                sp.append(text("title", pad, top, W - 2 * pad, 800000, 2800, ink, true, false, title, 0, 0));
                top += 950000;
            }
            JSONObject chart = s.optJSONObject("chart");
            if (chart != null) {
                try { chart.put("ink", "#" + ink); } catch (Exception ignored) {}
                Charts.Entry ce = charts.add(chart, page);
                sp.append(chartFrame(ce.rid, pad, top, W - 2 * pad, H - top - H / 6));
            }
        } else {
            // bullets
            String title = s.optString("title", "");
            if (!title.isEmpty()) {
                sp.append(rect("bar", pad, top - 160000, barW, 60000, accent, null));
                sp.append(text("title", pad, top, W - 2 * pad, 900000, 3000, ink, true, false, title, 0, 0));
                top += 1000000;
            }
            JSONArray bullets = s.optJSONArray("bullets");
            StringBuilder body = new StringBuilder();
            if (bullets != null) {
                for (int i = 0; i < bullets.length(); i++) {
                    Object o = bullets.opt(i);
                    int lvl = 0;
                    String t;
                    if (o instanceof JSONObject) {
                        JSONObject bo = (JSONObject) o;
                        lvl = bo.optInt("lvl", 0);
                        t = bo.optString("t", "");
                    } else {
                        t = String.valueOf(o);
                    }
                    body.append(paragraph(t, lvl, ink, accent));
                }
            }
            sp.append(textBox("body", pad, top, W - 2 * pad, H - top - H / 6 - 200000, body.toString()));
        }

        // 母版元素：页脚文字 + 页码 + logo，所有页统一
        String foot = master == null ? "" : master.optString("footer", "");
        boolean hasLogo = master != null && master.has("logo");
        // 有 logo 时页脚文字右移，否则两者会叠在一起
        long footX = hasLogo ? pad + 1100000 : pad;
        if (!foot.isEmpty()) {
            sp.append(text("foot", footX, H - 520000, W / 2, 300000, 1100, muted, false, false, foot, 0, 0));
        }
        boolean showNum = master == null || master.optBoolean("pageNumber", true);
        if (showNum) {
            sp.append(text("num", W - pad - 900000, H - 520000, 900000, 300000, 1100,
                    muted, false, true, page + " / " + total, 0, 0));
        }
        if (master != null && master.has("logo")) {
            JSONObject logo = new JSONObject();
            try {
                logo.put("path", master.optString("logo", ""));
                logo.put("width", 0);
            } catch (Exception ignored) {}
            sp.append(logoPic(logo, media, baseDir, pad, H - 600000, 1000000, 260000, page));
        }

        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                + "<p:cSld><p:spTree>"
                + "<p:nvGrpSpPr><p:cNvPr id=\"0\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>"
                + "<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                + sp
                + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>"
                + transition(s.optString("transition", ""))
                + "</p:sld>";
    }

    /** 纯色矩形。 */
    private static String rect(String name, long x, long y, long w, long h, String fill, String line) {
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"" + id() + "\" name=\"" + esc(name) + "\"/>"
                + "<p:cNvSpPr/><p:nvPr/></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/>"
                + "<a:ext cx=\"" + w + "\" cy=\"" + h + "\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>"
                + "<a:solidFill><a:srgbClr val=\"" + fill + "\"/></a:solidFill>"
                + (line == null ? "<a:ln><a:noFill/></a:ln>" : "<a:ln><a:solidFill><a:srgbClr val=\"" + line + "\"/></a:solidFill></a:ln>")
                + "</p:spPr></p:sp>";
    }

    /** 单行文本（标题、说明、页码）。 */
    private static String text(String name, long x, long y, long w, long h, int sizeHundredths,
                               String color, boolean bold, boolean right, String content,
                               int lvl, int unused) {
        String rPr = "<a:rPr lang=\"zh-CN\" sz=\"" + sizeHundredths + "\" b=\"" + (bold ? 1 : 0) + "\" dirty=\"0\">"
                + "<a:solidFill><a:srgbClr val=\"" + color + "\"/></a:solidFill>"
                + "<a:latin typeface=\"+mn-lt\"/><a:ea typeface=\"+mn-ea\"/></a:rPr>";
        String algn = right ? "r" : "l";
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"" + id() + "\" name=\"" + esc(name) + "\"/>"
                + "<p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/>"
                + "<a:ext cx=\"" + w + "\" cy=\"" + h + "\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>"
                + "<p:txBody><a:bodyPr wrap=\"square\" lIns=\"0\" rIns=\"0\" tIns=\"0\" bIns=\"0\" anchor=\"t\">"
                + "<a:normAutofit/></a:bodyPr><a:lstStyle/>"
                + "<a:p><a:pPr algn=\"" + algn + "\"/><a:r>" + rPr
                + "<a:t>" + esc(content) + "</a:t></a:r></a:p></p:txBody></p:sp>";
    }

    /** 多段文本容器。 */
    private static String textBox(String name, long x, long y, long w, long h, String paragraphs) {
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"" + id() + "\" name=\"" + esc(name) + "\"/>"
                + "<p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/>"
                + "<a:ext cx=\"" + w + "\" cy=\"" + h + "\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>"
                + "<p:txBody><a:bodyPr wrap=\"square\" lIns=\"0\" rIns=\"0\" tIns=\"0\" bIns=\"0\" anchor=\"t\"/>"
                + "<a:lstStyle/>" + paragraphs + "</p:txBody></p:sp>";
    }

    /** 一个要点段落：项目符号 + 层级缩进。 */
    private static String paragraph(String text, int lvl, String ink, String accent) {
        int sz = lvl == 0 ? 2000 : 1600;
        long marL = lvl == 0 ? 350000 : 750000;
        long indent = -300000;
        String bullet = lvl == 0 ? "•" : "–";
        return "<a:p><a:pPr marL=\"" + marL + "\" indent=\"" + indent + "\" lvl=\"" + lvl + "\">"
                + "<a:spcBef><a:spcPts val=\"1200\"/></a:spcBef>"
                + "<a:buClr><a:srgbClr val=\"" + accent + "\"/></a:buClr>"
                + "<a:buFont typeface=\"Arial\"/><a:buChar char=\"" + bullet + "\"/>"
                + "</a:pPr>"
                + "<a:r><a:rPr lang=\"zh-CN\" sz=\"" + sz + "\" dirty=\"0\">"
                + "<a:solidFill><a:srgbClr val=\"" + (lvl == 0 ? ink : accent) + "\"/></a:solidFill>"
                + "<a:latin typeface=\"+mn-lt\"/><a:ea typeface=\"+mn-ea\"/></a:rPr>"
                + "<a:t>" + esc(text) + "</a:t></a:r></a:p>";
    }

    /** 图片：等比缩放后居中放进给定盒子。 */
    private static String picture(String name, JSONObject img, Media media, File baseDir,
                                  long boxX, long boxY, long boxW, long boxH, String accent,
                                  int slideNo) {
        try {
            Media.Entry e = media.add(new File(img.optString("path", "")), baseDir);
            e.slide = slideNo;
            android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(e.bytes, 0, e.bytes.length, opt);
            int pxW = Math.max(1, opt.outWidth);
            int pxH = Math.max(1, opt.outHeight);

            double scale = Math.min((double) boxW / pxW, (double) boxH / pxH);
            long cx = Math.round(pxW * scale);
            long cy = Math.round(pxH * scale);
            long x = boxX + (boxW - cx) / 2;
            long y = boxY + (boxH - cy) / 2;

            return "<p:pic><p:nvPicPr><p:cNvPr id=\"" + id() + "\" name=\"" + esc(e.name) + "\"/>"
                    + "<p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>"
                    + "<p:blipFill><a:blip r:embed=\"" + e.rid + "\"/>"
                    + "<a:stretch><a:fillRect/></a:stretch></p:blipFill>"
                    + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/>"
                    + "<a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm>"
                    + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>";
        } catch (Throwable t) {
            return text("imgerr", boxX, boxY, boxW, 400000, 1200, accent, false, false,
                    "图片插入失败：" + t.getMessage(), 0, 0);
        }
    }


    /** 表格形状：a:tbl 放进 graphicFrame。 */
    private static String tableFrame(JSONObject t, long x, long y, long w, long h,
                                     String ink, String accent, String headerHex) {
        if (t == null) return "";
        JSONArray rows = t.optJSONArray("rows");
        if (rows == null || rows.length() == 0) return "";
        JSONArray widths = t.optJSONArray("widths");
        boolean header = t.optBoolean("header", true);
        int cols = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r != null) cols = Math.max(cols, r.length());
        }
        if (cols == 0) return "";

        // 行高按行数均分，最多不超过盒子高度
        int rowCount = rows.length();
        long rowH = Math.min(420000, h / Math.max(1, rowCount));
        long totalH = rowH * rowCount;

        StringBuilder sb = new StringBuilder();
        sb.append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"").append(id())
          .append("\" name=\"Table\"/>")
          .append("<p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr>")
          .append("<p:nvPr/></p:nvGraphicFramePr>")
          .append("<p:xfrm><a:off x=\"").append(x).append("\" y=\"").append(y).append("\"/>")
          .append("<a:ext cx=\"").append(w).append("\" cy=\"").append(totalH).append("\"/></p:xfrm>")
          .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\">")
          .append("<a:tbl><a:tblPr firstRow=\"").append(header ? 1 : 0)
          .append("\" bandRow=\"1\"><a:tableStyleId>{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}</a:tableStyleId></a:tblPr>")
          .append("<a:tblGrid>");
        for (int c = 0; c < cols; c++) {
            double pct = widths == null ? 1.0 / cols
                    : (c < widths.length() ? widths.optDouble(c, 1.0 / cols) : 1.0 / cols);
            sb.append("<a:gridCol w=\"").append(Math.round(w * pct)).append("\"/>");
        }
        sb.append("</a:tblGrid>");
        for (int i = 0; i < rowCount; i++) {
            JSONArray r = rows.optJSONArray(i);
            sb.append("<a:tr h=\"").append(rowH).append("\">");
            boolean isHead = header && i == 0;
            for (int c = 0; c < cols; c++) {
                String v = c < r.length() ? r.optString(c, "") : "";
                sb.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>")
                  .append("<a:p><a:pPr algn=\"").append(c == 0 ? "l" : "l").append("\"/>")
                  .append("<a:r><a:rPr lang=\"zh-CN\" sz=\"").append(isHead ? 1500 : 1300)
                  .append("\" b=\"").append(isHead ? 1 : 0).append("\" dirty=\"0\">")
                  .append("<a:solidFill><a:srgbClr val=\"").append(ink).append("\"/></a:solidFill>")
                  .append("</a:rPr><a:t>").append(esc(v)).append("</a:t></a:r></a:p></a:txBody>")
                  .append("<a:tcPr marL=\"91440\" marR=\"91440\" marT=\"45720\" marB=\"45720\">")
                  .append("<a:lnB w=\"12700\"><a:solidFill><a:srgbClr val=\"3A3F46\"/></a:solidFill></a:lnB>");
                if (isHead) {
                    sb.append("<a:solidFill><a:srgbClr val=\"").append(headerHex).append("\"/></a:solidFill>");
                }
                sb.append("</a:tcPr></a:tc>");
            }
            sb.append("</a:tr>");
        }
        sb.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>");
        return sb.toString();
    }

    /** 图表形状：引用 ppt/charts/chartN.xml。 */
    private static String chartFrame(String rid, long x, long y, long w, long h) {
        return "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"" + id() + "\" name=\"Chart\"/>"
                + "<p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr>"
                + "<p:nvPr/></p:nvGraphicFramePr>"
                + "<p:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/><a:ext cx=\"" + w + "\" cy=\"" + h + "\"/></p:xfrm>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">"
                + "<c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " r:id=\"" + rid + "\"/></a:graphicData></a:graphic></p:graphicFrame>";
    }

    /** 表头底色：主题强调色压暗一档。 */
    private static String header3(JSONObject s) {
        String c = s.optString("headerFill", "");
        if (!c.isEmpty()) {
            String v = c.startsWith("#") ? c.substring(1) : c;
            if (v.length() == 6) return v.toUpperCase(java.util.Locale.US);
        }
        return "23262B";
    }


    /** 母版 logo：贴着左下角，按给定高度等比缩小。 */
    private static String logoPic(JSONObject img, Media media, File baseDir,
                                  long x, long y, long maxW, long maxH, int slideNo) {
        try {
            Media.Entry e = media.add(new File(img.optString("path", "")), baseDir);
            e.slide = slideNo;
            android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(e.bytes, 0, e.bytes.length, opt);
            int pxW = Math.max(1, opt.outWidth);
            int pxH = Math.max(1, opt.outHeight);
            double scale = Math.min((double) maxW / pxW, (double) maxH / pxH);
            long cx = Math.round(pxW * scale);
            long cy = Math.round(pxH * scale);
            return "<p:pic><p:nvPicPr><p:cNvPr id=\"" + id() + "\" name=\"logo\"/>"
                    + "<p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>"
                    + "<p:blipFill><a:blip r:embed=\"" + e.rid + "\"/>"
                    + "<a:stretch><a:fillRect/></a:stretch></p:blipFill>"
                    + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + (y + (maxH - cy) / 2) + "\"/>"
                    + "<a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm>"
                    + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>";
        } catch (Throwable t) {
            return "";
        }
    }


    /** 切换效果：fade / push / wipe / zoom。没有就什么都不写。 */
    private static String transition(String kind) {
        if (kind == null || kind.isEmpty()) return "";
        String body;
        switch (kind) {
            case "push": body = "<p:push dir=\"l\"/>"; break;
            case "wipe": body = "<p:wipe dir=\"l\"/>"; break;
            case "zoom": body = "<p:zoom/>"; break;
            case "split": body = "<p:split orient=\"horz\" dir=\"out\"/>"; break;
            default: body = "<p:fade/>"; break;
        }
        return "<p:transition spd=\"med\">" + body + "</p:transition>";
    }

    /** 演讲者备注：notesSlide 里放一段正文。 */
    private static String notesSlideXml(String text) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:notes xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                + "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"0\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>"
                + "<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/>"
                + "<p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr>"
                + "<p:nvPr><p:ph type=\"sldImg\"/></p:nvPr></p:nvSpPr><p:spPr/></p:sp>"
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/>"
                + "<p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr>"
                + "<p:nvPr><p:ph type=\"body\" idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/>"
                + "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang=\"zh-CN\" dirty=\"0\"/>"
                + "<a:t>" + esc(text) + "</a:t></a:r></a:p></p:txBody></p:sp>"
                + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:notes>";
    }

    private static String notesMasterXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:notesMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                + "<p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg>"
                + "<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"0\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>"
                + "<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                + "</p:spTree></p:cSld>"
                + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\""
                + " accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\""
                + " accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                + "<p:notesStyle><a:lvl1pPr marL=\"0\" algn=\"l\"><a:defRPr sz=\"1200\"/></a:lvl1pPr></p:notesStyle>"
                + "</p:notesMaster>";
    }

    // ===================== 包结构 =====================


    private static String notesMasterRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/>"
                + "</Relationships>";
    }

    private static String notesSlideRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster\" Target=\"../notesMasters/notesMaster1.xml\"/>"
                + "</Relationships>";
    }

    private static String presentation(long W, long H, int slideCount, boolean notes) {
        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < slideCount; i++) {
            ids.append("<p:sldId id=\"").append(256 + i).append("\" r:id=\"rIdS").append(i + 1).append("\"/>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                + "<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rIdM1\"/></p:sldMasterIdLst>"
                + (notes ? "<p:notesMasterIdLst><p:notesMasterId r:id=\"rIdNM1\"/></p:notesMasterIdLst>" : "")
                + "<p:sldIdLst>" + ids + "</p:sldIdLst>"
                + "<p:sldSz cx=\"" + W + "\" cy=\"" + H + "\" type=\"screen16x9\"/>"
                + "<p:notesSz cx=\"6858000\" cy=\"9144000\"/>"
                + "</p:presentation>";
    }

    private static String presentationRels(int slideCount, boolean notes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
          .append("<Relationship Id=\"rIdM1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>")
          .append("<Relationship Id=\"rIdT1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"theme/theme1.xml\"/>");
        for (int i = 0; i < slideCount; i++) {
            sb.append("<Relationship Id=\"rIdS").append(i + 1)
              .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide")
              .append(i + 1).append(".xml\"/>");
        }
        if (notes) {
            sb.append("<Relationship Id=\"rIdNM1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesMaster\" Target=\"notesMasters/notesMaster1.xml\"/>");
        }
        sb.append("</Relationships>");
        return sb.toString();
    }

    private static String master(String bg) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:sldMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                + "<p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"" + bg + "\"/></a:solidFill>"
                + "<a:effectLst/></p:bgPr></p:bg>"
                + "<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"0\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>"
                + "<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                + "</p:spTree></p:cSld>"
                + "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\""
                + " accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\""
                + " accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
                + "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rIdL1\"/></p:sldLayoutIdLst>"
                + "</p:sldMaster>";
    }

    private static String masterRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdL1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>"
                + "<Relationship Id=\"rIdT1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme\" Target=\"../theme/theme1.xml\"/>"
                + "</Relationships>";
    }

    private static String layout() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<p:sldLayout xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                + " xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" type=\"blank\" preserve=\"1\">"
                + "<p:cSld name=\"Blank\"><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"0\" name=\"\"/>"
                + "<p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>"
                + "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>"
                + "<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
                + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>";
    }

    private static String layoutRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdM1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/>"
                + "</Relationships>";
    }

    private static String themeXml(String ink, String bg, String accent) {
        String dark = "000000";
        String light = "FFFFFF";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"ArsNova\">"
                + "<a:themeElements>"
                + "<a:clrScheme name=\"ArsNova\">"
                + "<a:dk1><a:srgbClr val=\"" + dark + "\"/></a:dk1>"
                + "<a:lt1><a:srgbClr val=\"" + light + "\"/></a:lt1>"
                + "<a:dk2><a:srgbClr val=\"" + bg + "\"/></a:dk2>"
                + "<a:lt2><a:srgbClr val=\"" + ink + "\"/></a:lt2>"
                + "<a:accent1><a:srgbClr val=\"" + accent + "\"/></a:accent1>"
                + "<a:accent2><a:srgbClr val=\"4A90D9\"/></a:accent2>"
                + "<a:accent3><a:srgbClr val=\"6FBF73\"/></a:accent3>"
                + "<a:accent4><a:srgbClr val=\"F2C94C\"/></a:accent4>"
                + "<a:accent5><a:srgbClr val=\"B07CE8\"/></a:accent5>"
                + "<a:accent6><a:srgbClr val=\"EB5757\"/></a:accent6>"
                + "<a:hlink><a:srgbClr val=\"4A90D9\"/></a:hlink>"
                + "<a:folHlink><a:srgbClr val=\"B07CE8\"/></a:folHlink>"
                + "</a:clrScheme>"
                + "<a:fontScheme name=\"ArsNova\">"
                + "<a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Noto Sans CJK SC\"/><a:cs typeface=\"\"/></a:majorFont>"
                + "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"Noto Sans CJK SC\"/><a:cs typeface=\"\"/></a:minorFont>"
                + "</a:fontScheme>"
                + "<a:fmtScheme name=\"ArsNova\">"
                + "<a:fillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
                + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
                + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:fillStyleLst>"
                + "<a:lnStyleLst><a:ln w=\"9525\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln>"
                + "<a:ln w=\"25400\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln>"
                + "<a:ln w=\"38100\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln></a:lnStyleLst>"
                + "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle>"
                + "<a:effectStyle><a:effectLst/></a:effectStyle>"
                + "<a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>"
                + "<a:bgFillStyleLst><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
                + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
                + "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:bgFillStyleLst>"
                + "</a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>";
    }

    private static String contentTypes(int slideCount, Media media, Charts charts) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
          .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
          .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
          .append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>")
          .append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>")
          .append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>")
          .append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>");
        for (int i = 0; i < slideCount; i++) {
            sb.append("<Override PartName=\"/ppt/slides/slide").append(i + 1)
              .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>");
        }
        for (Media.Entry e : media.entries) {
            sb.append("<Default Extension=\"").append(e.ext)
              .append("\" ContentType=\"image/").append(e.ext).append("\"/>");
        }
        sb.append("<Override PartName=\"/ppt/notesMasters/notesMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesMaster+xml\"/>");
        for (int i = 0; i < slideCount; i++) {
            sb.append("<Override PartName=\"/ppt/notesSlides/notesSlide").append(i + 1)
              .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml\"/>");
        }
        for (Charts.Entry c : charts.entries) {
            sb.append("<Override PartName=\"/ppt/charts/").append(c.name)
              .append("\" ContentType=\"application/vnd.openxmlformats-officedocument.drawingml.chart+xml\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static String relsRoot() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/>"
                + "</Relationships>";
    }

    private static String slideRels(Media media, Charts charts, int slideNo, boolean hasNotes) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
          .append("<Relationship Id=\"rIdL1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/>");
        if (hasNotes) {
            sb.append("<Relationship Id=\"rIdNotes\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide\" Target=\"../notesSlides/notesSlide")
              .append(slideNo).append(".xml\"/>");
        }
        for (Media.Entry e : media.entries) {
            if (e.slide == slideNo) {
                sb.append("<Relationship Id=\"").append(e.rid)
                  .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"../media/")
                  .append(e.name).append("\"/>");
            }
        }
        for (Charts.Entry c : charts.entries) {
            if (c.slide == slideNo) {
                sb.append("<Relationship Id=\"").append(c.rid)
                  .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart\" Target=\"../charts/")
                  .append(c.name).append("\"/>");
            }
        }
        sb.append("</Relationships>");
        return sb.toString();
    }

    // ===================== 图片收集 =====================

    /** 内嵌图表：每页最多一张，写成 ppt/charts/chartN.xml。 */
    static final class Charts {
        static final class Entry {
            String name;
            String xml;
            String rid;
            int slide;
        }
        final List<Entry> entries = new ArrayList<>();

        Entry add(JSONObject chart, int slideNo) {
            Entry e = new Entry();
            e.slide = slideNo;
            e.rid = "rIdChart" + (entries.size() + 1);
            e.name = "chart" + (entries.size() + 1) + ".xml";
            e.xml = ChartXml.chartSpace(chart);
            entries.add(e);
            return e;
        }
    }

    static final class Media {
        static final class Entry {
            String name;
            byte[] bytes;
            String rid;
            String ext;
            int slide;
        }
        final List<Entry> entries = new ArrayList<>();

        Entry add(File f, File baseDir) throws Exception {
            File src = f.isAbsolute() ? f : new File(baseDir, f.getPath());
            if (!src.isFile()) throw new IllegalStateException("找不到图片：" + src);
            String name = src.getName();
            String ext = "png";
            int dot = name.lastIndexOf('.');
            if (dot > 0) ext = name.substring(dot + 1).toLowerCase(java.util.Locale.US);
            Entry e = new Entry();
            e.ext = ext;
            e.name = "image" + (entries.size() + 1) + "." + ext;
            e.rid = "rIdImg" + (entries.size() + 1);
            e.slide = 0;
            try (java.io.InputStream in = new java.io.FileInputStream(src)) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                e.bytes = bo.toByteArray();
            }
            entries.add(e);
            return e;
        }
    }

    // ===================== 小工具 =====================

    private static int idSeq = 10;

    private static int id() { return ++idSeq; }

    private static void put(ZipOutputStream z, String name, String content) throws Exception {
        putBytes(z, name, content.getBytes("UTF-8"));
    }

    private static void putBytes(ZipOutputStream z, String name, byte[] data) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    private static String hex(JSONObject o, String key, String def) {
        String v = o == null ? "" : o.optString(key, "");
        if (v.startsWith("#")) v = v.substring(1);
        if (v.length() != 6) v = def.startsWith("#") ? def.substring(1) : def;
        return v.toUpperCase(java.util.Locale.US);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

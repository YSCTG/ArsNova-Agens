package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 富文本 docx 写入器。
 *
 * 为什么要有它：手机上没有 python-docx（依赖 lxml），也不能安全地驱动引擎的
 * UNO 命令（`postUnoCommand` 会把进程带崩，见 52.3 的实验）。剩下唯一可靠的路是
 * **把 OOXML 写对**——样式、字符属性、段落间距、表格边框都是公开规范，
 * Word / WPS / 我们内置的引擎都按同一套渲染。
 *
 * 规格（office_write 的 spec.doc）：
 * {
 *   "page":   {"size":"A4","margin":[2,2,1.8,1.8]},        // cm
 *   "styles": {"title":{"font":"Noto Sans CJK SC","size":24,"bold":true,
 *                       "color":"#1B1B1C","before":0,"after":18,"line":1.2},
 *              "h1":{...}, "h2":{...}, "body":{...}},
 *   "header": "内部资料",
 *   "footer": {"pageNumber":true,"text":"机密"},
 *   "blocks": [
 *     {"style":"h1","text":"季度复盘"},
 *     {"p":{"runs":[{"t":"金额 "},{"t":"12800","bold":true,"color":"#E46F24"}]},
 *      "align":"both","after":10,"line":1.6},
 *     {"table":{"widths":[0.4,0.3,0.3],"header":true,"rows":[["a","b","c"]]}},
 *     {"divider":true},
 *     {"pagebreak":true}
 *   ]
 * }
 *
 * 单位换算：字号用半磅（24pt → 48）、间距与缩进用 twip（1pt = 20 twip）、
 * 页面与边距用 twip（A4 = 11906×16838）。
 */
public final class DocxRich {


    public static final int EMU_PER_CM = 360000;

    /** 超链接与脚注：都要额外的部件或关系，收集后统一写。 */
    static final class Extras {
        static final class Link {
            String rid;
            String url;
        }
        final java.util.List<Link> links = new java.util.ArrayList<>();
        final java.util.List<String> footnotes = new java.util.ArrayList<>();
        int footnoteSeq = 0;

        String addLink(String url) {
            for (Link l : links) if (l.url.equals(url)) return l.rid;
            Link l = new Link();
            l.url = url;
            l.rid = "rIdL" + (links.size() + 1);
            links.add(l);
            return l.rid;
        }
        int addFootnote(String text) {
            footnotes.add(text);
            return ++footnoteSeq;
        }
    }

    /** 图片部件收集器。 */
    static final class Media {
        static final class Entry {
            String name;
            byte[] bytes;
            String rid;
            String ext;
        }
        final java.util.List<Entry> entries = new java.util.ArrayList<>();
        int picId = 1;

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

    private DocxRich() {}

    private static final int A4_W = 11906;
    private static final int A4_H = 16838;

    /** 只生成正文块（不含 sectPr），给"模板 + 追加内容"用。 */
    public static String blocks(JSONObject doc, File baseDir) {
        Media media = new Media();
        return body(doc, doc.optJSONObject("styles"), media, new Extras(), baseDir);
    }

    /** 渲染一份 docx。成功返回 null。 */
    public static String write(File out, JSONObject doc, File baseDir) {
        try {
            JSONObject page = doc.optJSONObject("page");
            Media media = new Media();
            Extras extras = new Extras();
            JSONObject styles = doc.optJSONObject("styles");
            boolean hasHeader = !doc.optString("header", "").isEmpty();
            boolean hasFooter = doc.optJSONObject("footer") != null;
            String body = body(doc, styles, media, extras, baseDir);

            String documentXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                    + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                    + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                    + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                    + "<w:body>" + body
                    + sectPr(page, hasHeader, hasFooter,
                             doc.optJSONObject("headerFirst") != null,
                             doc.optInt("columns", 1))
                    + "</w:body></w:document>";

            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
                put(z, "[Content_Types].xml", contentTypes(hasHeader, hasFooter, media));
                put(z, "_rels/.rels", relsRoot());
                put(z, "word/document.xml", documentXml);
                put(z, "word/styles.xml", stylesXml(styles));
                String docRels = docRels(hasHeader, hasFooter, media, extras, doc);
                put(z, "word/_rels/document.xml.rels", docRels);
                put(z, "word/numbering.xml", numberingXml());
                for (int i = 0; i < media.entries.size(); i++) {
                    putBytes(z, "word/media/" + media.entries.get(i).name, media.entries.get(i).bytes);
                }
                if (hasHeader) put(z, "word/header1.xml", headerXml(doc.optString("header", "")));
                JSONObject hdr = doc.optJSONObject("headerFirst");
                if (hdr != null) put(z, "word/header2.xml", headerXml(hdr.optString("text", "")));
                if (!extras.footnotes.isEmpty()) put(z, "word/footnotes.xml", footnotesXml(extras));
                if (hasFooter) put(z, "word/footer1.xml", footerXml(doc.optJSONObject("footer")));
            }
            return null;
        } catch (Throwable t) {
            return "docx 生成失败：" + t.getMessage();
        }
    }

    // ===================== 正文 =====================

    private static String body(JSONObject doc, JSONObject styles, Media media, Extras extras, File baseDir) {
        StringBuilder sb = new StringBuilder(4096);
        JSONArray blocks = doc.optJSONArray("blocks");
        if (blocks == null) return sb.toString();
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject b = blocks.optJSONObject(i);
            if (b == null) continue;

            if (b.has("table")) {
                sb.append(table(b.optJSONObject("table")));
            } else if (b.has("list")) {
                sb.append(list(b.optJSONObject("list"), styles, extras));
            } else if (b.has("image")) {
                JSONObject img = b.optJSONObject("image");
                sb.append(image(img, media, baseDir));
                String cap = img == null ? "" : img.optString("caption", "");
                if (!cap.isEmpty()) sb.append(caption(cap));
            } else if (b.has("images")) {
                sb.append(imageGrid(b.optJSONObject("images"), media, baseDir));
            } else if (b.optBoolean("divider", false)) {
                sb.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\" "
                        + "w:space=\"1\" w:color=\"D8D8D8\"/></w:pBdr>"
                        + "<w:spacing w:before=\"120\" w:after=\"200\"/></w:pPr></w:p>");
            } else if (b.optBoolean("pagebreak", false)) {
                sb.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            } else if (b.has("p")) {
                sb.append(paragraph(b, styles, -1, extras));
            } else {
                // {"style":"h1","text":"..."} 或 {"text":"..."}
                String style = b.optString("style", "body");
                sb.append(paragraph(b, styles, -1, extras));
            }
        }
        return sb.toString();
    }

    /** 段落：要么 runs，要么纯 text；样式来自 blocks[i].style 或 styles 表。 */
    private static String paragraph(JSONObject b, JSONObject styles) {
        return paragraph(b, styles, -1, null);
    }

    private static String paragraph(JSONObject b, JSONObject styles, int numId, Extras extras) {
        JSONObject p = b.optJSONObject("p");
        JSONObject src = p == null ? b : p;
        String styleName = src.optString("style", "");
        JSONObject st = styleDef(styles, styleName);

        StringBuilder pPr = new StringBuilder("<w:pPr>");
        if (st != null && st.has("id")) pPr.append("<w:pStyle w:val=\"").append(st.optString("id")).append("\"/>");
        if (numId >= 0) {
            pPr.append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"").append(numId).append("\"/></w:numPr>");
        }
        String align = src.optString("align", st == null ? "" : st.optString("align", ""));
        if (!align.isEmpty()) pPr.append("<w:jc w:val=\"").append(jc(align)).append("\"/>");

        // 注意单位：before/after 是 pt，line 是倍数。默认值也必须是 pt，
        // 之前默认写成 120（那是 twip 的数量级），一个普通段落就被撑出 120pt 的空隙。
        int before = src.optInt("before", st == null ? 0 : st.optInt("before", 0));
        int after = src.optInt("after", st == null ? 10 : st.optInt("after", 120));
        double line = src.optDouble("line", st == null ? 1.35 : st.optDouble("line", 1.3));
        pPr.append("<w:spacing w:before=\"").append(pt2twip(before))
           .append("\" w:after=\"").append(pt2twip(after))
           .append("\" w:line=\"").append((int) Math.round(line * 240))
           .append("\" w:lineRule=\"auto\"/>");

        int indent = src.optInt("indent", 0);
        int firstLine = src.optInt("firstLine", 0);
        if (indent != 0 || firstLine != 0) {
            pPr.append("<w:ind");
            if (indent != 0) pPr.append(" w:left=\"").append(pt2twip(indent)).append("\"");
            if (firstLine != 0) pPr.append(" w:firstLine=\"").append(pt2twip(firstLine)).append("\"");
            pPr.append("/>");
        }
        pPr.append("</w:pPr>");

        StringBuilder runs = new StringBuilder();
        JSONArray arr = src.optJSONArray("runs");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject r = arr.optJSONObject(i);
                if (r == null) continue;
                runs.append(runExt(r, st, extras));
            }
        } else {
            runs.append(runExt(src, st, extras));
        }
        return "<w:p>" + pPr + runs + "</w:p>";
    }

/** 带超链接/脚注的 run。 */
    private static String runExt(JSONObject r, JSONObject st, Extras extras) {
        // 纯文本块用的是 "text"，runs 里用的是 "t"——两种都要认
        String text = r.has("t") ? r.optString("t", "") : r.optString("text", "");
        String link = r.optString("link", "");
        String note = r.optString("footnote", "");
        if (!note.isEmpty() && extras != null) {
            int id = extras.addFootnote(note);
            return run(text, r, st)
                    + "<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr>"
                    + "<w:footnoteReference w:id=\"" + id + "\"/></w:r>";
        }
        if (!link.isEmpty() && extras != null) {
            String rid = extras.addLink(link);
            String inner = run(text, r, st);
            if (r.optString("color", "").isEmpty()) {
                inner = inner.replace("<w:rPr>",
                        "<w:rPr><w:color w:val=\"2F6FBF\"/><w:u w:val=\"single\"/>");
            }
            return "<w:hyperlink r:id=\"" + rid + "\">" + inner + "</w:hyperlink>";
        }
        return run(text, r, st);
    }

    /** 一段文字：rPr 优先取 run 自己的，其次段落样式的。 */
    private static String run(String text, JSONObject f, JSONObject st) {
        boolean bold = f.optBoolean("bold", st != null && st.optBoolean("bold", false));
        boolean italic = f.optBoolean("italic", false);
        boolean underline = f.optBoolean("underline", false);
        int size = f.optInt("size", st == null ? 11 : st.optInt("size", 11));
        String color = f.optString("color", st == null ? "" : st.optString("color", ""));
        String font = f.optString("font", st == null ? "" : st.optString("font", ""));

        StringBuilder rPr = new StringBuilder("<w:rPr>");
        if (bold) rPr.append("<w:b/>");
        if (italic) rPr.append("<w:i/>");
        if (underline) rPr.append("<w:u w:val=\"single\"/>");
        if (!font.isEmpty()) {
            rPr.append("<w:rFonts w:ascii=\"").append(esc(font))
               .append("\" w:hAnsi=\"").append(esc(font))
               .append("\" w:eastAsia=\"").append(esc(font)).append("\"/>");
        }
        rPr.append("<w:sz w:val=\"").append(size * 2).append("\"/>");
        rPr.append("<w:szCs w:val=\"").append(size * 2).append("\"/>");
        String hex = hexOf(color);
        if (!hex.isEmpty()) rPr.append("<w:color w:val=\"").append(hex).append("\"/>");
        rPr.append("</w:rPr>");

        String safe = esc(text).replace("\n", "</w:t></w:r><w:r><w:br/></w:r><w:r><w:t xml:space=\"preserve\">");
        return "<w:r>" + rPr + "<w:t xml:space=\"preserve\">" + safe + "</w:t></w:r>";
    }


    /** 编号定义：numId 1 = 圆点，numId 2 = 阿拉伯数字。 */
    private static String numberingXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"singleLevel\"/>"
                + "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/>"
                + "<w:lvlText w:val=\"•\"/><w:lvlJc w:val=\"left\"/>"
                + "<w:pPr><w:ind w:left=\"420\" w:hanging=\"240\"/></w:pPr></w:lvl></w:abstractNum>"
                + "<w:abstractNum w:abstractNumId=\"1\"><w:multiLevelType w:val=\"singleLevel\"/>"
                + "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/>"
                + "<w:lvlText w:val=\"%1.\"/><w:lvlJc w:val=\"left\"/>"
                + "<w:pPr><w:ind w:left=\"420\" w:hanging=\"240\"/></w:pPr></w:lvl></w:abstractNum>"
                + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>"
                + "<w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num>"
                + "</w:numbering>";
    }

    /** 列表：每项一个带 numPr 的段落。 */
    private static String list(JSONObject l, JSONObject styles, Extras extras) {
        if (l == null) return "";
        boolean numbered = "number".equals(l.optString("type", "bullet"));
        int numId = numbered ? 2 : 1;
        JSONArray items = l.optJSONArray("items");
        StringBuilder sb = new StringBuilder();
        if (items == null) return "";
        for (int i = 0; i < items.length(); i++) {
            Object o = items.opt(i);
            JSONObject b = new JSONObject();
            try {
                if (o instanceof JSONObject) {
                    b.put("p", o);
                    b.put("style", l.optString("style", "body"));
                } else {
                    b.put("text", String.valueOf(o));
                    b.put("style", l.optString("style", "body"));
                }
            } catch (Exception ignored) {}
            sb.append(paragraph(b, styles, numId, extras));
        }
        return sb.toString();
    }

    /** 内联图片：按宽度百分比/厘米摆放，宽高保持一致比例。 */
    private static String image(JSONObject img, Media media, File baseDir) {
        if (img == null) return "";
        try {
            Media.Entry e = media.add(new File(img.optString("path", "")), baseDir);

            android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options();
            opt.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(e.bytes, 0, e.bytes.length, opt);
            int pxW = Math.max(1, opt.outWidth);
            int pxH = Math.max(1, opt.outHeight);

            double widthCm = img.optDouble("width", 0);
            int cx, cy;
            if (widthCm > 0) {
                cx = (int) Math.round(widthCm * EMU_PER_CM);
            } else {
                cx = pxW * 9525;   // 96dpi
            }
            cy = (int) Math.round((double) cx * pxH / pxW);

            int id = media.picId++;

            // 边框：给图片外框描一条细线，压在彩色背景上时才不像贴图
            String borderHex = hexOf(img.optString("border", ""));
            String borderXml = borderHex.isEmpty() ? ""
                    : "<a:ln w=\"12700\"><a:solidFill><a:srgbClr val=\"" + borderHex
                      + "\"/></a:solidFill></a:ln>";
            String align = img.optString("align", "center");
            String jc = "left".equals(align) ? "left" : ("right".equals(align) ? "right" : "center");

            return "<w:p><w:pPr><w:jc w:val=\"" + jc + "\"/>"
                    + "<w:spacing w:before=\"" + pt2twip(img.optInt("before", 6))
                    + "\" w:after=\"" + pt2twip(img.optInt("after", 10)) + "\"/></w:pPr>"
                    + "<w:r><w:drawing><wp:inline xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                    + "<wp:extent cx=\"" + cx + "\" cy=\"" + cy + "\"/>"
                    + "<wp:docPr id=\"" + id + "\" name=\"Picture " + id + "\"/>"
                    + "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
                    + "<a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                    + "<pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                    + "<pic:nvPicPr><pic:cNvPr id=\"" + id + "\" name=\"" + esc(e.name) + "\"/>"
                    + "<pic:cNvPicPr/></pic:nvPicPr>"
                    + "<pic:blipFill><a:blip r:embed=\"" + e.rid + "\"/>"
                    + "<a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
                    + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/>"
                    + "<a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm>"
                    + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>" + borderXml + "</pic:spPr>"
                    + "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
        } catch (Throwable t) {
            return "<w:p><w:r><w:t>（图片插入失败：" + esc(t.getMessage()) + "）</w:t></w:r></w:p>";
        }
    }


    /** 图片题注：居中小字，灰色。 */
    private static String caption(String text) {
        return "<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"2\" w:after=\"10\"/></w:pPr>"
                + "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + esc(text) + "</w:t></w:r></w:p>";
    }

    /**
     * 并排图片：用一个无边框表格摆，每格一张图。
     * 表格比"多个 inline 图片挤在一段"稳——宽度按列均分，不会因为图高不同而错位。
     */
    private static String imageGrid(JSONObject grid, Media media, File baseDir) {
        if (grid == null) return "";
        JSONArray items = grid.optJSONArray("items");
        if (items == null && grid.has("paths")) {
            items = new JSONArray();
            JSONArray paths = grid.optJSONArray("paths");
            for (int i = 0; paths != null && i < paths.length(); i++) {
                JSONObject o = new JSONObject();
                try { o.put("path", paths.optString(i)); } catch (Exception ignored) {}
                items.put(o);
            }
        }
        if (items == null || items.length() == 0) return "";
        int cols = Math.max(1, Math.min(4, grid.optInt("cols", Math.min(2, items.length()))));
        int totalW = (A4_W - 2268);
        int cellW = totalW / cols;

        StringBuilder sb = new StringBuilder();
        sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"").append(totalW).append("\" w:type=\"dxa\"/>")
          .append("<w:tblBorders>")
          .append("<w:top w:val=\"none\"/><w:left w:val=\"none\"/><w:bottom w:val=\"none\"/>")
          .append("<w:right w:val=\"none\"/><w:insideH w:val=\"none\"/><w:insideV w:val=\"none\"/>")
          .append("</w:tblBorders><w:tblCellMar>")
          .append("<w:top w:w=\"40\" w:type=\"dxa\"/><w:left w:w=\"110\" w:type=\"dxa\"/>")
          .append("<w:bottom w:w=\"40\" w:type=\"dxa\"/><w:right w:w=\"110\" w:type=\"dxa\"/>")
          .append("</w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int c = 0; c < cols; c++) sb.append("<w:gridCol w:w=\"").append(cellW).append("\"/>");
        sb.append("</w:tblGrid>");

        for (int i = 0; i < items.length(); i += cols) {
            sb.append("<w:tr>");
            for (int c = 0; c < cols; c++) {
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(cellW)
                  .append("\" w:type=\"dxa\"/></w:tcPr>");
                int idx = i + c;
                if (idx < items.length()) {
                    JSONObject im = items.optJSONObject(idx);
                    if (im != null) {
                        JSONObject copy = new JSONObject();
                        try {
                            java.util.Iterator<String> it = im.keys();
                            while (it.hasNext()) {
                                String k = it.next();
                                copy.put(k, im.get(k));
                            }
                            // 默认按单元格宽度算：不给宽度时图会按原始像素铺开，
                            // 并排时必然超出一半页宽，把两栏挤在一起。
                            if (!copy.has("width")) {
                                double cellCm = (double) cellW / 567.0;
                                copy.put("width", Math.max(2.0, cellCm - 0.4));
                            }
                        } catch (Exception ignored) {}
                        sb.append(image(copy, media, baseDir));
                    }
                } else {
                    sb.append("<w:p/>");
                }
                sb.append("</w:tc>");
            }
            sb.append("</w:tr>");
            // 题注行：图片下面一行小字
            JSONArray caps = grid.optJSONArray("captions");
            if (caps != null) {
                sb.append("<w:tr>");
                for (int c = 0; c < cols; c++) {
                    int idx = i + c;
                    sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(cellW)
                      .append("\" w:type=\"dxa\"/></w:tcPr>");
                    String cap = idx < caps.length() ? caps.optString(idx, "") : "";
                    sb.append("<w:p><w:pPr><w:jc w:val=\"center\"/>")
                      .append("<w:spacing w:before=\"0\" w:after=\"60\"/></w:pPr>")
                      .append("<w:r><w:rPr><w:sz w:val=\"16\"/><w:color w:val=\"8A8A8E\"/></w:rPr>")
                      .append("<w:t xml:space=\"preserve\">").append(esc(cap)).append("</w:t></w:r></w:p>")
                      .append("</w:tc>");
                }
                sb.append("</w:tr>");
            }
        }
        sb.append("</w:tbl>");
        sb.append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"120\"/></w:pPr></w:p>");
        return sb.toString();
    }

    // ===================== 表格 =====================

    private static String table(JSONObject t) {
        if (t == null) return "";
        JSONArray rows = t.optJSONArray("rows");
        if (rows == null || rows.length() == 0) return "";
        JSONArray widths = t.optJSONArray("widths");
        JSONArray aligns = t.optJSONArray("aligns");
        boolean header = t.optBoolean("header", true);
        boolean zebra = t.optBoolean("zebra", false);
        int size = t.optInt("size", 10);
        String headerFill = hexOf(t.optString("headerFill", "#F2F3F5"));
        if (headerFill.isEmpty()) headerFill = "F2F3F5";
        String zebraFill = hexOf(t.optString("zebraFill", "#FAFAFB"));
        if (zebraFill.isEmpty()) zebraFill = "FAFAFB";
        String borderColor = hexOf(t.optString("border", "#BFC4C9"));
        if (borderColor.isEmpty()) borderColor = "BFC4C9";

        int cols = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r != null) cols = Math.max(cols, r.length());
        }
        if (cols == 0) return "";

        int totalW = (A4_W - 2268);   // 页面宽减去左右边距
        int[] colW = new int[cols];
        for (int i = 0; i < cols; i++) {
            double pct = widths == null ? 1.0 / cols
                    : (i < widths.length() ? widths.optDouble(i, 1.0 / cols) : 1.0 / cols);
            colW[i] = (int) Math.round(totalW * pct);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<w:tbl><w:tblPr>")
          .append("<w:tblW w:w=\"").append(totalW).append("\" w:type=\"dxa\"/>")
          .append("<w:tblBorders>")
          .append("<w:top w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("<w:left w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("<w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("<w:right w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("<w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("<w:insideV w:val=\"single\" w:sz=\"4\" w:color=\"").append(borderColor).append("\"/>")
          .append("</w:tblBorders><w:tblCellMar>")
          .append("<w:top w:w=\"60\" w:type=\"dxa\"/><w:left w:w=\"90\" w:type=\"dxa\"/>")
          .append("<w:bottom w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"90\" w:type=\"dxa\"/>")
          .append("</w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int w : colW) sb.append("<w:gridCol w:w=\"").append(w).append("\"/>");
        sb.append("</w:tblGrid>");

        for (int i = 0; i < rows.length(); i++) {
            JSONArray r = rows.optJSONArray(i);
            if (r == null) continue;
            boolean isHead = header && i == 0;
            // 隔行浅底：跳过表头后按数据行序算，表头不参与斑马纹
            boolean zebraRow = zebra && !isHead && ((i - (header ? 1 : 0)) % 2 == 1);
            sb.append("<w:tr>");
            // 表头跨页重复：tblHeader 让阅读器在新页自动重画表头
            if (isHead) sb.append("<w:trPr><w:tblHeader/></w:trPr>");
            for (int c = 0; c < cols; c++) {
                String v = c < r.length() ? r.optString(c, "") : "";
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(colW[c]).append("\" w:type=\"dxa\"/>");
                if (isHead) {
                    sb.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"")
                      .append(headerFill).append("\"/>");
                } else if (zebraRow) {
                    sb.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"")
                      .append(zebraFill).append("\"/>");
                }
                sb.append("</w:tcPr>");

                JSONObject rf = new JSONObject();
                try {
                    rf.put("bold", isHead);
                    rf.put("size", size);
                } catch (Exception ignored) {}
                String colAlign = (aligns != null && c < aligns.length()) ? aligns.optString(c, "") : "";
                sb.append("<w:p><w:pPr>")
                  .append(colAlign.isEmpty() ? "" : "<w:jc w:val=\"" + jc(colAlign) + "\"/>")
                  .append("<w:spacing w:before=\"1\" w:after=\"1\" w:line=\"264\" w:lineRule=\"auto\"/>")
                  .append("</w:pPr>").append(run(v, rf, null)).append("</w:p></w:tc>");
            }
            sb.append("</w:tr>");
        }
        sb.append("</w:tbl>");
        sb.append("<w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"120\"/></w:pPr></w:p>");
        return sb.toString();
    }

    // ===================== 页面 / 页眉页脚 =====================

    private static String sectPr(JSONObject page, boolean hasHeader, boolean hasFooter) {
        return sectPr(page, hasHeader, hasFooter, false, 0);
    }

    private static String sectPr(JSONObject page, boolean hasHeader, boolean hasFooter,
                                 boolean titlePage, int columns) {
        int w = A4_W, h = A4_H;
        int margin = (int) Math.round(2.0 * 567);   // 2cm ≈ 1134 twip
        if (page != null) {
            String size = page.optString("size", "A4").toUpperCase(java.util.Locale.US);
            if ("A5".equals(size)) { w = 8391; h = 11906; }
            JSONArray m = page.optJSONArray("margin");
            if (m != null && m.length() >= 1) margin = (int) Math.round(m.optDouble(0, 2) * 567);
        }
        int top = margin, right = margin, bottom = margin, left = margin;
        if (page != null) {
            JSONArray m = page.optJSONArray("margin");
            if (m != null) {
                if (m.length() >= 1) top = (int) Math.round(m.optDouble(0, 2) * 567);
                if (m.length() >= 2) right = (int) Math.round(m.optDouble(1, 2) * 567);
                if (m.length() >= 3) bottom = (int) Math.round(m.optDouble(2, 2) * 567);
                if (m.length() >= 4) left = (int) Math.round(m.optDouble(3, 2) * 567);
            }
        }
        // 顺序不能错：Word 按 schema 校验，titlePg 必须在 pgSz/pgMar/cols 之后，
        // 否则整段 sectPr 会被忽略——页眉页脚和分栏一起消失，看起来像"没生效"。
        return "<w:sectPr>"
                + (hasHeader ? "<w:headerReference w:type=\"default\" r:id=\"rIdH1\"/>" : "")
                + (titlePage ? "<w:headerReference w:type=\"first\" r:id=\"rIdH2\"/>" : "")
                + (hasFooter ? "<w:footerReference w:type=\"default\" r:id=\"rIdF1\"/>" : "")
                + "<w:pgSz w:w=\"" + w + "\" w:h=\"" + h + "\"/>"
                + "<w:pgMar w:top=\"" + top + "\" w:right=\"" + right
                + "\" w:bottom=\"" + bottom + "\" w:left=\"" + left
                + "\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/>"
                + (columns > 1 ? "<w:cols w:num=\"" + columns + "\" w:space=\"425\"/>" : "")
                + (titlePage ? "<w:titlePg/>" : "")
                + "</w:sectPr>";
    }

    private static String headerXml(String text) {
        return wrapPart("<w:p><w:pPr><w:jc w:val=\"right\"/><w:pBdr><w:bottom w:val=\"single\" "
                + "w:sz=\"4\" w:space=\"1\" w:color=\"D8D8D8\"/></w:pBdr></w:pPr>"
                + "<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + esc(text) + "</w:t></w:r></w:p>", "header");
    }

    private static String footerXml(JSONObject f) {
        StringBuilder sb = new StringBuilder("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>");
        String text = f == null ? "" : f.optString("text", "");
        if (!text.isEmpty()) {
            sb.append("<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>")
              .append("<w:t xml:space=\"preserve\">").append(esc(text)).append("</w:t></w:r>");
        }
        if (!text.isEmpty() && (f == null || f.optBoolean("pageNumber", true))) {
            sb.append("<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr>")
              .append("<w:t xml:space=\"preserve\">  ·  </w:t></w:r>");
        }
        if (f == null || f.optBoolean("pageNumber", true)) {
            sb.append("<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>")
              .append("<w:r><w:instrText xml:space=\"preserve\"> PAGE </w:instrText></w:r>")
              .append("<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>")
              .append("<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A8A8E\"/></w:rPr><w:t>1</w:t></w:r>")
              .append("<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>");
        }
        sb.append("</w:p>");
        return wrapPart(sb.toString(), "footer");
    }

    /** 页眉的根元素是 w:hdr，页脚是 w:ftr——写成 w:header/w:footer 时 Word 和 LibreOffice 都会忽略整块。 */
    private static String wrapPart(String inner, String kind) {
        String root = "header".equals(kind) ? "hdr" : "ftr";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:" + root + " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + inner + "</w:" + root + ">";
    }


    /** 脚注部件：两条分隔符（id -1 / 0）是规范要求，不能省。 */
    private static String footnotesXml(Extras extras) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<w:footnotes xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
          .append("<w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:pPr>")
          .append("<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>")
          .append("<w:r><w:separator/></w:r></w:p></w:footnote>")
          .append("<w:footnote w:type=\"continuationSeparator\" w:id=\"0\"><w:p><w:pPr>")
          .append("<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>")
          .append("<w:r><w:continuationSeparator/></w:r></w:p></w:footnote>");
        for (int i = 0; i < extras.footnotes.size(); i++) {
            sb.append("<w:footnote w:id=\"").append(i + 1).append("\"><w:p>")
              .append("<w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>")
              .append("<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr>")
              .append("<w:footnoteRef/></w:r>")
              .append("<w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"4A4A4E\"/></w:rPr>")
              .append("<w:t xml:space=\"preserve\"> ").append(esc(extras.footnotes.get(i)))
              .append("</w:t></w:r></w:p></w:footnote>");
        }
        sb.append("</w:footnotes>");
        return sb.toString();
    }

    // ===================== 样式表 =====================

    private static JSONObject styleDef(JSONObject styles, String name) {
        if (styles == null || name.isEmpty()) return null;
        JSONObject st = styles.optJSONObject(name);
        if (st == null) return null;
        JSONObject copy = new JSONObject();
        try {
            java.util.Iterator<String> it = st.keys();
            while (it.hasNext()) {
                String k = it.next();
                copy.put(k, st.get(k));
            }
            copy.put("id", styleId(name));
        } catch (Exception ignored) {}
        return copy;
    }

    private static String styleId(String name) {
        switch (name) {
            case "title": return "Title";
            case "h1": return "Heading1";
            case "h2": return "Heading2";
            case "h3": return "Heading3";
            default: return "BodyText";
        }
    }

    private static String stylesXml(JSONObject styles) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
          .append("<w:docDefaults><w:rPrDefault><w:rPr>")
          .append("<w:rFonts w:ascii=\"Calibri\" w:eastAsia=\"Microsoft YaHei\" w:hAnsi=\"Calibri\"/>")
          .append("<w:sz w:val=\"22\"/><w:color w:val=\"1A1A1A\"/></w:rPr></w:rPrDefault>")
          .append("<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"312\" w:lineRule=\"auto\"/>")
          .append("</w:pPr></w:pPrDefault></w:docDefaults>")
          .append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">")
          .append("<w:name w:val=\"Normal\"/></w:style>");

        sb.append(styleEntry("BodyText", "Body Text", styles, "body", 11, false, "1A1A1A"));
        sb.append(styleEntry("Title", "Title", styles, "title", 24, true, "121212"));
        sb.append(styleEntry("Heading1", "heading 1", styles, "h1", 18, true, "121212"));
        sb.append(styleEntry("Heading2", "heading 2", styles, "h2", 14, true, "1F2328"));
        sb.append(styleEntry("Heading3", "heading 3", styles, "h3", 12, true, "2A2F36"));

        sb.append("</w:styles>");
        return sb.toString();
    }

    private static String styleEntry(String id, String name, JSONObject styles,
                                     String key, int defSize, boolean defBold, String defColor) {
        JSONObject st = styles == null ? null : styles.optJSONObject(key);
        int size = st == null ? defSize : st.optInt("size", defSize);
        boolean bold = st == null ? defBold : st.optBoolean("bold", defBold);
        String color = hexOf(st == null ? "" : st.optString("color", ""));
        if (color.isEmpty()) color = defColor;
        String font = st == null ? "" : st.optString("font", "");
        int before = st == null ? 0 : st.optInt("before", 0);
        int after = st == null ? 120 : st.optInt("after", 120);
        double line = st == null ? 1.3 : st.optDouble("line", 1.3);

        StringBuilder sb = new StringBuilder();
        sb.append("<w:style w:type=\"paragraph\" w:styleId=\"").append(id).append("\">")
          .append("<w:name w:val=\"").append(name).append("\"/>")
          .append("<w:basedOn w:val=\"Normal\"/><w:next w:val=\"BodyText\"/><w:qFormat/>")
          .append("<w:pPr><w:spacing w:before=\"").append(pt2twip(before))
          .append("\" w:after=\"").append(pt2twip(after))
          .append("\" w:line=\"").append((int) Math.round(line * 240))
          .append("\" w:lineRule=\"auto\"/></w:pPr>")
          .append("<w:rPr>")
          .append(bold ? "<w:b/>" : "")
          .append("<w:sz w:val=\"").append(size * 2).append("\"/>")
          .append("<w:szCs w:val=\"").append(size * 2).append("\"/>")
          .append("<w:color w:val=\"").append(color).append("\"/>");
        if (!font.isEmpty()) {
            sb.append("<w:rFonts w:ascii=\"").append(esc(font))
              .append("\" w:hAnsi=\"").append(esc(font))
              .append("\" w:eastAsia=\"").append(esc(font)).append("\"/>");
        }
        sb.append("</w:rPr></w:style>");
        return sb.toString();
    }

    // ===================== 包结构 =====================

    private static String contentTypes(boolean header, boolean footer, Media media) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
          .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
          .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
          .append("<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>")
          .append("<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>")
          .append("<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>");
        if (header) sb.append("<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>");
        sb.append("<Override PartName=\"/word/footnotes.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footnotes+xml\"/>");
        if (footer) sb.append("<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>");
        for (Media.Entry e : media.entries) {
            sb.append("<Default Extension=\"").append(e.ext)
              .append("\" ContentType=\"image/").append(e.ext).append("\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static String relsRoot() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>";
    }

    private static String docRels(boolean header, boolean footer, Media media, Extras extras, JSONObject doc) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
          .append("<Relationship Id=\"rIdS1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
          .append("<Relationship Id=\"rIdN1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/>");
        if (header) sb.append("<Relationship Id=\"rIdH1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header1.xml\"/>");
        if (footer) sb.append("<Relationship Id=\"rIdF1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer\" Target=\"footer1.xml\"/>");
        for (Media.Entry e : media.entries) {
            sb.append("<Relationship Id=\"").append(e.rid)
              .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/")
              .append(e.name).append("\"/>");
        }
        if (extras != null) {
            for (Extras.Link l : extras.links) {
                sb.append("<Relationship Id=\"").append(l.rid)
                  .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink\" Target=\"")
                  .append(esc(l.url)).append("\" TargetMode=\"External\"/>");
            }
            if (!extras.footnotes.isEmpty()) {
                sb.append("<Relationship Id=\"rIdFn\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footnotes\" Target=\"footnotes.xml\"/>");
            }
        }
        if (doc != null && doc.optJSONObject("headerFirst") != null) {
            sb.append("<Relationship Id=\"rIdH2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header2.xml\"/>");
        }
        sb.append("</Relationships>");
        return sb.toString();
    }

    // ===================== 小工具 =====================

    private static void put(ZipOutputStream z, String name, String content) throws Exception {
        putBytes(z, name, content.getBytes("UTF-8"));
    }

    private static void putBytes(ZipOutputStream z, String name, byte[] data) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    private static int pt2twip(int pt) { return pt * 20; }

    private static String jc(String align) {
        switch (align) {
            case "center": return "center";
            case "right": return "right";
            case "both":
            case "justify": return "both";
            default: return "left";
        }
    }

    private static String hexOf(String color) {
        if (color == null) return "";
        String c = color.trim();
        if (c.startsWith("#")) c = c.substring(1);
        if (c.length() == 8) c = c.substring(2);
        if (c.length() != 6) return "";
        return c.toUpperCase(java.util.Locale.US);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

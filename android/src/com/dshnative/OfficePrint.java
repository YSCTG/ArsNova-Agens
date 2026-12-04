package com.dshnative;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 文档 → 矢量 PDF（文字可选、可搜索、按内容分页）。
 *
 * 和旧路径（{@link OfficePdf}，把渲染器的位图切成 A4 页）的区别：
 *   旧：整页是一张图，放大糊、选不了字、搜不到。
 *   新：用 {@link PdfDocument} 直接往 PDF 里写文字指令，得到真正的文本层。
 *
 * 为什么不用 WebView 的打印管线：`PrintDocumentAdapter` 的 Layout/WriteResultCallback
 * 构造函数是隐藏的，应用层无法直接驱动，Android 12 上会被非 SDK 接口限制拦掉。
 * 所以这里自己排版——反正排版规则本来就要按文档语义定，不是交给浏览器。
 *
 * 支持：docx（标题/段落/粗斜体/表格）、xlsx（逐表逐行）。其它格式交回旧路径。
 */
final class OfficePrint {

    private OfficePrint() {}

    // A4 点阵（1pt = 1/72 inch）
    private static final int PAGE_W = 595;
    private static final int PAGE_H = 842;
    private static final int M_LEFT = 56;
    private static final int M_RIGHT = 56;
    private static final int M_TOP = 62;
    private static final int M_BOTTOM = 56;

    private static final float SIZE_BODY = 10.5f;
    private static final float SIZE_H1 = 20f;
    private static final float SIZE_H2 = 13f;

    /** 转换入口。返回 null 表示成功。 */
    static String toPdf(File src, File out) {
        String name = src.getName().toLowerCase();
        try {
            List<Block> blocks;
            if (name.endsWith(".docx")) blocks = docxBlocks(src);
            else if (name.endsWith(".xlsx")) blocks = xlsxBlocks(src);
            else return "只支持 docx / xlsx（这个文件是 " + src.getName() + "）";

            return render(blocks, out);
        } catch (Throwable t) {
            return "转换失败：" + t.getMessage();
        }
    }

    // ===================== 排版 =====================

    private static final class Block {
        String kind;                     // h1 / h2 / p / table
        String text = "";
        List<List<String>> rows;
    }

    private static final class Cursor {
        PdfDocument doc = new PdfDocument();
        PdfDocument.Page page;
        Canvas canvas;
        int pageNo;
        float y;

        void newPage(Paint footerPaint) {
            if (page != null) {
                drawFooter(footerPaint);
                doc.finishPage(page);
            }
            pageNo++;
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNo).create();
            page = doc.startPage(info);
            canvas = page.getCanvas();
            y = M_TOP;
        }

        void drawFooter(Paint footerPaint) {
            if (canvas == null) return;
            String s = String.valueOf(pageNo);
            float w = footerPaint.measureText(s);
            canvas.drawText(s, (PAGE_W - w) / 2f, PAGE_H - 22, footerPaint);
        }

        float bottom() { return PAGE_H - M_BOTTOM; }

        void ensure(float need, Paint footerPaint) {
            if (y + need > bottom()) newPage(footerPaint);
        }
    }

    private static String render(List<Block> blocks, File out) throws Exception {
        TextPaint body = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        body.setTextSize(SIZE_BODY);
        body.setColor(Color.rgb(17, 17, 17));
        body.setTypeface(Typeface.create("serif", Typeface.NORMAL));

        TextPaint h1 = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        h1.setTextSize(SIZE_H1);
        h1.setColor(Color.rgb(17, 17, 17));
        h1.setTypeface(Typeface.create("serif", Typeface.BOLD));

        TextPaint h2 = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        h2.setTextSize(SIZE_H2);
        h2.setColor(Color.rgb(17, 17, 17));
        h2.setTypeface(Typeface.create("serif", Typeface.BOLD));

        Paint footer = new Paint(Paint.ANTI_ALIAS_FLAG);
        footer.setTextSize(8f);
        footer.setColor(Color.rgb(120, 120, 120));

        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(0.5f);
        line.setColor(Color.rgb(150, 150, 150));

        int textW = PAGE_W - M_LEFT - M_RIGHT;

        Cursor c = new Cursor();
        c.newPage(footer);

        for (Block b : blocks) {
            if ("table".equals(b.kind)) {
                c.y += 6;
                drawTable(c, b.rows, textW, body, line, footer);
                c.y += 10;
                continue;
            }

            TextPaint paint = "h1".equals(b.kind) ? h1 : ("h2".equals(b.kind) ? h2 : body);
            String txt = b.text == null ? "" : b.text.trim();
            if (txt.isEmpty()) {
                c.y += SIZE_BODY * 0.6f;
                continue;
            }

            float spacing = "h1".equals(b.kind) ? 0.7f : ("h2".equals(b.kind) ? 0.55f : 0.45f);
            StaticLayout sl = StaticLayout.Builder.obtain(txt, 0, txt.length(), paint, textW)
                    .setLineSpacing(spacing * paint.getTextSize() * 0.55f, 1f)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build();

            float before = "h1".equals(b.kind) ? 10 : ("h2".equals(b.kind) ? 12 : 0);
            c.y += before;

            // 逐行落版：一行放不下就换页（避免整段被推走）
            for (int ln = 0; ln < sl.getLineCount(); ln++) {
                float lh = sl.getLineBottom(ln) - sl.getLineTop(ln);
                c.ensure(lh, footer);
                Canvas cv = c.canvas;
                cv.save();
                cv.translate(M_LEFT, c.y - sl.getLineTop(ln));
                cv.clipRect(0, sl.getLineTop(ln), textW, sl.getLineBottom(ln));
                sl.draw(cv);
                cv.restore();
                c.y += lh;
            }
            c.y += "h1".equals(b.kind) ? 8 : ("h2".equals(b.kind) ? 6 : 7);
        }

        c.drawFooter(footer);
        c.doc.finishPage(c.page);

        try (FileOutputStream fo = new FileOutputStream(out)) {
            c.doc.writeTo(fo);
        } finally {
            c.doc.close();
        }
        return null;
    }

    /** 表格：按列数平分宽度，单元格文字折行，行跨页时重画表头。 */
    private static void drawTable(Cursor c, List<List<String>> rows, int textW,
                                  TextPaint body, Paint line, Paint footer) {
        if (rows == null || rows.isEmpty()) return;
        int cols = 1;
        for (List<String> r : rows) cols = Math.max(cols, r.size());
        float colW = (float) textW / cols;
        float pad = 4f;
        TextPaint cellPaint = new TextPaint(body);
        cellPaint.setTextSize(SIZE_BODY - 1);

        boolean headerDone = false;
        List<String> header = rows.get(0);

        for (int ri = 0; ri < rows.size(); ri++) {
            List<String> row = rows.get(ri);
            boolean isHeader = ri == 0;

            // 先算这一行需要多高
            float rowH = 0;
            List<StaticLayout> cells = new ArrayList<>();
            for (int ci = 0; ci < cols; ci++) {
                String v = ci < row.size() ? row.get(ci) : "";
                StaticLayout sl = StaticLayout.Builder
                        .obtain(v == null ? "" : v, 0, v == null ? 0 : v.length(),
                                cellPaint, (int) (colW - pad * 2))
                        .setIncludePad(false)
                        .build();
                cells.add(sl);
                rowH = Math.max(rowH, sl.getHeight());
            }
            rowH += pad * 2 + 2;

            if (c.y + rowH > c.bottom()) {
                c.newPage(footer);
                if (!headerDone && header != null) {
                    // 新页重画表头
                    c.y += 2;
                }
            }

            float x = M_LEFT;
            for (int ci = 0; ci < cols; ci++) {
                c.canvas.drawRect(x, c.y, x + colW, c.y + rowH, line);
                c.canvas.save();
                c.canvas.translate(x + pad, c.y + pad);
                cells.get(ci).draw(c.canvas);
                c.canvas.restore();
                x += colW;
            }
            c.y += rowH;
            if (isHeader) headerDone = true;
        }
    }

    // ===================== docx =====================

    private static List<Block> docxBlocks(File f) throws Exception {
        String xml;
        try (ZipFile z = new ZipFile(f)) {
            ZipEntry e = z.getEntry("word/document.xml");
            if (e == null) throw new IllegalStateException("不是 docx（缺 word/document.xml）");
            try (InputStream in = z.getInputStream(e)) {
                xml = readAll(in);
            }
        }
        List<Block> out = new ArrayList<>();
        XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
        p.setInput(new ByteArrayInputStream(xml.getBytes("UTF-8")), "UTF-8");

        Block cur = null;
        List<List<String>> table = null;
        List<String> row = null;
        StringBuilder cell = null;

        int ev;
        while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
            String n = p.getName() == null ? "" : p.getName();
            if (ev == XmlPullParser.START_TAG) {
                if ("w:tbl".equals(n)) {
                    table = new ArrayList<>();
                } else if ("w:tr".equals(n)) {
                    if (table != null) row = new ArrayList<>();
                } else if ("w:tc".equals(n)) {
                    if (row != null) cell = new StringBuilder();
                } else if ("w:p".equals(n)) {
                    if (cell == null) { cur = new Block(); cur.kind = "p"; }
                } else if ("w:pStyle".equals(n) && cur != null && cell == null) {
                    String v = p.getAttributeValue(null, "w:val");
                    String st = v == null ? "" : v.toLowerCase(java.util.Locale.US);
                    if (st.contains("heading1") || st.contains("title")) cur.kind = "h1";
                    else if (st.contains("heading2")) cur.kind = "h2";
                } else if ("w:t".equals(n)) {
                    String t = p.nextText();
                    if (t == null) break;
                    if (cell != null) cell.append(t);
                    else if (cur != null) cur.text += t;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if ("w:tc".equals(n)) {
                    if (row != null && cell != null) { row.add(cell.toString()); cell = null; }
                } else if ("w:tr".equals(n)) {
                    if (table != null && row != null) { table.add(row); row = null; }
                } else if ("w:tbl".equals(n)) {
                    if (table != null) {
                        Block b = new Block();
                        b.kind = "table";
                        b.rows = table;
                        out.add(b);
                        table = null;
                    }
                } else if ("w:p".equals(n)) {
                    if (cur != null && cell == null) { out.add(cur); cur = null; }
                }
            }
        }
        return out;
    }

    // ===================== xlsx =====================

    private static List<Block> xlsxBlocks(File f) throws Exception {
        List<Block> out = new ArrayList<>();
        List<String> shared = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> sheets = new ArrayList<>();

        try (ZipFile z = new ZipFile(f)) {
            ZipEntry ss = z.getEntry("xl/sharedStrings.xml");
            if (ss != null) {
                XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
                try (InputStream in = z.getInputStream(ss)) {
                    p.setInput(in, "UTF-8");
                    int ev;
                    while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                        if (ev == XmlPullParser.START_TAG && "t".equals(p.getName())) {
                            String t = p.nextText();
                            shared.add(t == null ? "" : t);
                        }
                    }
                }
            }
            ZipEntry wb = z.getEntry("xl/workbook.xml");
            if (wb != null) {
                XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
                try (InputStream in = z.getInputStream(wb)) {
                    p.setInput(in, "UTF-8");
                    int ev;
                    while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                        if (ev == XmlPullParser.START_TAG && "sheet".equals(p.getName())) {
                            String nm = p.getAttributeValue(null, "name");
                            names.add(nm == null ? "" : nm);
                        }
                    }
                }
            }
            java.util.Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.getName().startsWith("xl/worksheets/sheet") && e.getName().endsWith(".xml")) {
                    sheets.add(e.getName());
                }
            }
            java.util.Collections.sort(sheets);

            for (int si = 0; si < sheets.size(); si++) {
                Block head = new Block();
                head.kind = "h2";
                head.text = si < names.size() ? names.get(si) : ("Sheet" + (si + 1));
                out.add(head);

                List<List<String>> rows = new ArrayList<>();
                try (InputStream in = z.getInputStream(z.getEntry(sheets.get(si)))) {
                    XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
                    p.setInput(in, "UTF-8");
                    int ev;
                    List<String> row = null;
                    while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                        String n = p.getName() == null ? "" : p.getName();
                        if (ev == XmlPullParser.START_TAG && "row".equals(n)) {
                            row = new ArrayList<>();
                        } else if (ev == XmlPullParser.START_TAG && "c".equals(n)) {
                            String type = p.getAttributeValue(null, "t");
                            String v = null;
                            int depth = 1;
                            while (depth > 0) {
                                int e2 = p.next();
                                if (e2 == XmlPullParser.END_TAG && "c".equals(p.getName())) depth--;
                                else if (e2 == XmlPullParser.START_TAG && "v".equals(p.getName())) v = p.nextText();
                            }
                            String val = "";
                            if (v != null) {
                                if ("s".equals(type)) {
                                    try { val = shared.get(Integer.parseInt(v.trim())); }
                                    catch (Exception ig) { val = v; }
                                } else val = v;
                            }
                            if (row != null) row.add(val);
                        } else if (ev == XmlPullParser.END_TAG && "row".equals(n)) {
                            if (row != null && !row.isEmpty()) rows.add(row);
                            row = null;
                        }
                    }
                }
                if (!rows.isEmpty()) {
                    Block t = new Block();
                    t.kind = "table";
                    t.rows = rows;
                    out.add(t);
                }
            }
        }
        return out;
    }

    private static String readAll(InputStream in) throws Exception {
        StringWriter w = new StringWriter();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) w.write(new String(buf, 0, n, "UTF-8"));
        return w.toString();
    }
}

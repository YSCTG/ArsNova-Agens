package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 富文本 xlsx 写入器（不依赖任何库）。
 *
 * 和 docx 那条线同样的思路：python-openpyxl 在手机上装不出来，所以直接把
 * SpreadsheetML 写对——列宽、数字格式、表头底纹、边框、冻结窗格、合并单元格、
 * 斑马纹都只是 XML。
 *
 * 规格（office_write 的 spec.xlsx）：
 * {
 *   "sheets": [{
 *     "name": "季度数据",
 *     "freeze": true,                        // 冻结首行
 *     "header": true,                        // 首行当表头（加粗 + 底纹 + 边框）
 *     "zebra": true,                         // 数据行隔行浅底
 *     "columns": [
 *       {"title":"项目", "width":16, "align":"left"},
 *       {"title":"数量", "width":10, "numFmt":"0",  "align":"right"},
 *       {"title":"占比", "width":10, "numFmt":"0%", "align":"right"}
 *     ],
 *     "rows": [["文档", 128, 0.42], ["表格", 96, 0.31]],
 *     "merges": ["A1:C1"],                   // 可选
 *     "note": "数据来自 2026 Q4 复盘"        // 可选，写在表格下方
 *   }]
 * }
 */
public final class XlsxRich {

    private XlsxRich() {}

    // 样式索引（对应 styles.xml 里 cellXfs 的顺序）
    private static final int S_DEFAULT = 0;
    private static final int S_HEADER = 1;
    private static final int S_BODY = 2;
    private static final int S_BODY_ZEBRA = 3;
    private static final int S_NOTE = 4;
    private static final int S_TITLE = 5;

    public static String write(File out, JSONObject spec) {
        try {
            JSONArray sheets = spec.optJSONArray("sheets");
            if (sheets == null || sheets.length() == 0) return "错误：sheets 不能为空";

            try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
                StringBuilder sheetList = new StringBuilder();
                StringBuilder rels = new StringBuilder();
                for (int i = 0; i < sheets.length(); i++) {
                    sheetList.append("<sheet name=\"").append(esc(sheets.optJSONObject(i)
                            .optString("name", "Sheet" + (i + 1)))).append("\" sheetId=\"")
                            .append(i + 1).append("\" r:id=\"rIdS").append(i + 1).append("\"/>");
                    rels.append("<Relationship Id=\"rIdS").append(i + 1)
                        .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                        .append(i + 1).append(".xml\"/>");
                }

                put(z, "[Content_Types].xml", contentTypes(sheets.length(), sheets));
                put(z, "_rels/.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                        + "</Relationships>");
                put(z, "xl/workbook.xml",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
                        + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                        + "<sheets>" + sheetList + "</sheets></workbook>");
                put(z, "xl/_rels/workbook.xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + rels
                        + "<Relationship Id=\"rIdSty\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                        + "</Relationships>");
                put(z, "xl/styles.xml", stylesXml());

                for (int i = 0; i < sheets.length(); i++) {
                    JSONObject sh = sheets.optJSONObject(i);
                    put(z, "xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(sh));
                    JSONObject chart = sh == null ? null : sh.optJSONObject("chart");
                    if (chart != null) {
                        int n = i + 1;
                        put(z, "xl/worksheets/_rels/sheet" + n + ".xml.rels", sheetRels(n));
                        put(z, "xl/drawings/drawing" + n + ".xml", drawingXml(n, chart));
                        put(z, "xl/drawings/_rels/drawing" + n + ".xml.rels", drawingRels(n));
                        put(z, "xl/charts/chart" + n + ".xml", chartXml(chart));
                    }
                }
            }
            return null;
        } catch (Throwable t) {
            return "xlsx 生成失败：" + t.getMessage();
        }
    }

    // ===================== 工作表 =====================

    private static String sheetXml(JSONObject sh) {
        if (sh == null) sh = new JSONObject();

        JSONArray cols = sh.optJSONArray("columns");
        JSONArray rows = sh.optJSONArray("rows");
        boolean header = sh.optBoolean("header", true);
        boolean zebra = sh.optBoolean("zebra", true);
        boolean freeze = sh.optBoolean("freeze", true);
        String note = sh.optString("note", "");

        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"")
          .append(" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">")
          .append("<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>");

        // 冻结首行：视图与窗格
        sb.append("<sheetViews><sheetView workbookViewId=\"0\">");
        if (freeze && header) {
            sb.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>");
        }
        sb.append("</sheetView></sheetViews>");

        // 列宽
        if (cols != null && cols.length() > 0) {
            sb.append("<cols>");
            for (int i = 0; i < cols.length(); i++) {
                JSONObject c = cols.optJSONObject(i);
                double w = c == null ? 12 : c.optDouble("width", 12);
                sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                  .append("\" width=\"").append(w).append("\" customWidth=\"1\"/>");
            }
            sb.append("</cols>");
        }

        sb.append("<sheetData>");
        int r = 0;
        int colCount = cols == null ? 0 : cols.length();

        // 表头
        if (header && cols != null) {
            r++;
            sb.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < cols.length(); c++) {
                JSONObject cc = cols.optJSONObject(c);
                String title = cc == null ? "" : cc.optString("title", "");
                sb.append(cell(c + 1, r, title, S_HEADER, null));
            }
            sb.append("</row>");
        }

        // 数据行
        if (rows != null) {
            for (int i = 0; i < rows.length(); i++) {
                r++;
                JSONArray row = rows.optJSONArray(i);
                boolean zebraRow = zebra && (i % 2 == 1);
                sb.append("<row r=\"").append(r).append("\">");
                if (row != null) {
                    for (int c = 0; c < row.length(); c++) {
                        Object v = row.opt(c);
                        int style = zebraRow ? S_BODY_ZEBRA : S_BODY;
                        String numFmt = null;
                        String align = null;
                        if (cols != null && c < cols.length()) {
                            JSONObject cc = cols.optJSONObject(c);
                            if (cc != null) {
                                numFmt = cc.optString("numFmt", "");
                                align = cc.optString("align", "");
                            }
                        }
                        sb.append(cell(c + 1, r, v, style, numFmt, align));
                    }
                }
                sb.append("</row>");
            }
        }

        // 表下的说明
        int noteRow = 0;
        if (!note.isEmpty()) {
            r += 2;
            noteRow = r;
            sb.append("<row r=\"").append(r).append("\">");
            sb.append(cell(1, r, note, S_NOTE, null, null));
            sb.append("</row>");
        }
        sb.append("</sheetData>");

        // 自动筛选：放在 sheetData 与 mergeCells 之间（schema 顺序）
        if (sh.optBoolean("filter", false) && colCount > 0 && rows != null && rows.length() > 0) {
            int lastRow = (header ? 1 : 0) + rows.length();
            sb.append("<autoFilter ref=\"A1:").append(colName(colCount)).append(lastRow).append("\"/>");
        }

        // 合并单元格：显式写的 + 说明行自动铺满整行
        JSONArray merges = sh.optJSONArray("merges");
        java.util.List<String> mergeList = new java.util.ArrayList<>();
        if (noteRow > 0) {
            int lastCol = Math.max(1, colCount);
            mergeList.add("A" + noteRow + ":" + colName(lastCol) + noteRow);
        }
        if (merges != null) {
            for (int i = 0; i < merges.length(); i++) mergeList.add(merges.optString(i));
        }
        if (!mergeList.isEmpty()) {
            sb.append("<mergeCells count=\"").append(mergeList.size()).append("\">");
            for (String m : mergeList) sb.append("<mergeCell ref=\"").append(esc(m)).append("\"/>");
            sb.append("</mergeCells>");
        }

        // 条件格式（合并单元格之后、数据验证之前）
        JSONArray condFmt = sh.optJSONArray("condFmt");
        if (condFmt != null && condFmt.length() > 0) {
            sb.append(conditionalFormatting(condFmt));
        }

        // 数据验证（下拉列表）
        JSONArray validations = sh.optJSONArray("validation");
        if (validations != null && validations.length() > 0) {
            sb.append(dataValidations(validations));
        }

        if (sh.optJSONObject("chart") != null) {
            sb.append("<drawing r:id=\"rIdD1\"/>");
        }
        // A4 纵向 + 按一页宽缩放：表格和图表不会被切到两页
        sb.append("<pageMargins left=\"0.5\" right=\"0.5\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/>")
          .append("<pageSetup paperSize=\"9\" orientation=\"portrait\" fitToWidth=\"1\" fitToHeight=\"0\"/>");
        sb.append("</worksheet>");
        return sb.toString();
    }

    /**
     * 一个单元格。
     *
     * 数字写成 <v>，文本写成 inlineStr（不建 sharedStrings，包更小、
     * 也不需要在多个工作表之间维护字符串表）。
     */
    private static String cell(int col, int row, Object v, int style, String numFmt) {
        return cell(col, row, v, style, numFmt, null);
    }

    private static String cell(int col, int row, Object v, int style, String numFmt, String align) {
        String ref = colName(col) + row;
        StringBuilder sb = new StringBuilder();
        sb.append("<c r=\"").append(ref).append("\"");
        int s = style;
        // 数字格式与对齐：用 styles.xml 里预置的序号，避免每格带一堆属性
        if (numFmt != null && !numFmt.isEmpty()) s = styleFor(style, numFmt, align);
        else if (align != null && !align.isEmpty()) s = styleFor(style, "", align);
        if (s != S_DEFAULT) sb.append(" s=\"").append(s).append("\"");

        if (v == null || v == JSONObject.NULL) {
            sb.append("/>");
            return sb.toString();
        }

        // 类型属性必须在 ">" 之前写出来；之前把 ">" 先合上再加 t="…"，
        // 结果是 <c r="A1"> t="inlineStr"> 这种坏结构，LibreOffice 直接把整格丢掉。
        if (v instanceof Boolean) {
            sb.append(" t=\"b\"><v>").append(((Boolean) v) ? 1 : 0).append("</v>");
        } else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            sb.append("><v>").append(fmtNum(d)).append("</v>");
        } else {
            String str = String.valueOf(v);
            if (str.startsWith("=")) {
                sb.append("><f>").append(esc(str.substring(1))).append("</f>");
            } else {
                sb.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                  .append(esc(str)).append("</t></is>");
            }
        }
        sb.append("</c>");
        return sb.toString();
    }

    /** 把 (基础样式, 数字格式, 对齐) 映射到一个预先写好的单元格样式序号。 */
    private static int styleFor(int base, String numFmt, String align) {
        boolean isNum = numFmt != null && !numFmt.isEmpty();
        boolean right = "right".equals(align);
        boolean center = "center".equals(align);

        if (base == S_HEADER) return center ? 6 : S_HEADER;             // 表头默认左对齐
        // 数据行：数字格式优先
        if ("0%".equals(numFmt) || "0.0%".equals(numFmt)) {
            return base == S_BODY_ZEBRA ? 8 : 7;
        }
        if ("#,##0".equals(numFmt) || "#,##0.00".equals(numFmt)) {
            return base == S_BODY_ZEBRA ? 10 : 9;
        }
        if ("0".equals(numFmt)) return base == S_BODY_ZEBRA ? 12 : 11;
        if (isNum) return base == S_BODY_ZEBRA ? 12 : 11;
        if (right) return base == S_BODY_ZEBRA ? 14 : 13;
        return base;
    }

    // ===================== 样式表 =====================

    private static String stylesXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                // 字体：0 正文、1 表头加粗、2 说明灰
                + "<fonts count=\"3\">"
                + "<font><sz val=\"11\"/><name val=\"Calibri\"/><color rgb=\"FF1A1A1A\"/></font>"
                + "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/><color rgb=\"FF1A1A1A\"/></font>"
                + "<font><sz val=\"10\"/><name val=\"Calibri\"/><color rgb=\"FF8A8A8E\"/></font>"
                + "</fonts>"
                // 填充：0 none、1 灰(超出)、2 表头底纹、3 斑马纹
                + "<fills count=\"4\">"
                + "<fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF2F3F5\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFAFAFB\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "</fills>"
                // 边框：0 无、1 细线
                + "<borders count=\"2\">"
                + "<border><left/><right/><top/><bottom/><diagonal/></border>"
                + "<border><left style=\"thin\"><color rgb=\"FFBFC4C9\"/></left>"
                + "<right style=\"thin\"><color rgb=\"FFBFC4C9\"/></right>"
                + "<top style=\"thin\"><color rgb=\"FFBFC4C9\"/></top>"
                + "<bottom style=\"thin\"><color rgb=\"FFBFC4C9\"/></bottom><diagonal/></border>"
                + "</borders>"
                // 数字格式：164=0%、165=#,##0、166=0.00
                + "<numFmts count=\"3\">"
                + "<numFmt numFmtId=\"164\" formatCode=\"0%\"/>"
                + "<numFmt numFmtId=\"165\" formatCode=\"#,##0\"/>"
                + "<numFmt numFmtId=\"166\" formatCode=\"0\"/>"
                + "</numFmts>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"15\">"
                + xf(0, 0, 0, 0, 0, false)                    // 0 默认
                + xf(0, 1, 2, 1, 0, true)                     // 1 表头
                + xf(0, 0, 0, 1, 0, false)                    // 2 数据（细边框）
                + xf(0, 0, 3, 1, 0, false)                    // 3 数据斑马
                + xf(0, 2, 0, 0, 0, false)                    // 4 说明
                + xf(0, 1, 2, 0, 0, false)                    // 5 标题
                + xf(0, 1, 2, 1, 0, true)                     // 6 表头居中
                + xf(164, 0, 0, 1, 0, false)                  // 7 百分比
                + xf(164, 0, 3, 1, 0, false)                  // 8 百分比斑马
                + xf(165, 0, 0, 1, 0, false)                  // 9 千分位
                + xf(165, 0, 3, 1, 0, false)                  // 10 千分位斑马
                + xf(166, 0, 0, 1, 0, false)                  // 11 整数
                + xf(166, 0, 3, 1, 0, false)                  // 12 整数斑马
                + xf(0, 0, 0, 1, 0, false)                    // 13 右对齐
                + xf(0, 0, 3, 1, 0, false)                    // 14 右对齐斑马
                + "</cellXfs>"
                + "<dxfs count=\"2\">"
                + "<dxf><font><color rgb=\"FF1E7B34\"/></font>"
                + "<fill><patternFill><bgColor rgb=\"FFC6EFCE\"/></patternFill></fill></dxf>"
                + "<dxf><font><color rgb=\"FF9C0006\"/></font>"
                + "<fill><patternFill><bgColor rgb=\"FFFFC7CE\"/></patternFill></fill></dxf>"
                + "</dxfs>"
                + "</styleSheet>";
    }

    /** 一条 cellXf；horiz 非空时写对齐。 */
    private static String xf(int numFmtId, int fontId, int fillId, int borderId,
                             int horiz, boolean center) {
        StringBuilder sb = new StringBuilder("<xf numFmtId=\"" + numFmtId
                + "\" fontId=\"" + fontId + "\" fillId=\"" + fillId
                + "\" borderId=\"" + borderId + "\" xfId=\"0\"");
        if (numFmtId != 0) sb.append(" applyNumberFormat=\"1\"");
        if (fontId != 0) sb.append(" applyFont=\"1\"");
        if (fillId != 0) sb.append(" applyFill=\"1\"");
        if (borderId != 0) sb.append(" applyBorder=\"1\"");
        sb.append(">");
        if (center) sb.append("<alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/>");
        sb.append("</xf>");
        return sb.toString();
    }


    /**
     * 条件格式：色阶、数据条、单元格规则。
     *
     * 都是"读的时候按值算颜色"，不是把颜色烤进单元格——
     * 改数据颜色会跟着变，这正是它比手涂底色有用的地方。
     */
    private static String conditionalFormatting(JSONArray list) {
        StringBuilder sb = new StringBuilder();
        int priority = 1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject cf = list.optJSONObject(i);
            if (cf == null) continue;
            String ref = cf.optString("ref", "");
            if (ref.isEmpty()) continue;
            String type = cf.optString("type", "colorScale");

            if ("dataBar".equals(type)) {
                String color = hexOf(cf.optString("color", "#638EC6"));
                if (color.isEmpty()) color = "638EC6";
                sb.append("<conditionalFormatting sqref=\"").append(ref).append("\">")
                  .append("<cfRule type=\"dataBar\" priority=\"").append(priority++).append("\">")
                  .append("<dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/>")
                  .append("<color rgb=\"FF").append(color).append("\"/></dataBar>")
                  .append("</cfRule></conditionalFormatting>");
            } else if ("cellIs".equals(type)) {
                String op = cf.optString("operator", "greaterThan");
                String formula = cf.optString("formula", "0");
                String style = "good".equals(cf.optString("style", "bad")) ? "0" : "1";
                sb.append("<conditionalFormatting sqref=\"").append(ref).append("\">")
                  .append("<cfRule type=\"cellIs\" dxfId=\"").append(style)
                  .append("\" priority=\"").append(priority++).append("\" operator=\"").append(op).append("\">")
                  .append("<formula>").append(esc(formula)).append("</formula>")
                  .append("</cfRule></conditionalFormatting>");
            } else {
                JSONArray colors = cf.optJSONArray("colors");
                sb.append("<conditionalFormatting sqref=\"").append(ref).append("\">")
                  .append("<cfRule type=\"colorScale\" priority=\"").append(priority++).append("\">")
                  .append("<colorScale>");
                if (colors == null || colors.length() < 2) {
                    sb.append("<cfvo type=\"min\"/><cfvo type=\"max\"/>")
                      .append("<color rgb=\"FFFF5B5B\"/><color rgb=\"FF63BE7B\"/>");
                } else if (colors.length() == 2) {
                    sb.append("<cfvo type=\"min\"/><cfvo type=\"max\"/>")
                      .append("<color rgb=\"FF").append(hexOf(colors.optString(0))).append("\"/>")
                      .append("<color rgb=\"FF").append(hexOf(colors.optString(1))).append("\"/>");
                } else {
                    sb.append("<cfvo type=\"min\"/><cfvo type=\"percentile\" val=\"50\"/><cfvo type=\"max\"/>")
                      .append("<color rgb=\"FF").append(hexOf(colors.optString(0))).append("\"/>")
                      .append("<color rgb=\"FF").append(hexOf(colors.optString(1))).append("\"/>")
                      .append("<color rgb=\"FF").append(hexOf(colors.optString(2))).append("\"/>");
                }
                sb.append("</colorScale></cfRule></conditionalFormatting>");
            }
        }
        return sb.toString();
    }

    /** 数据验证：list 类型就是下拉框。 */
    private static String dataValidations(JSONArray list) {
        StringBuilder sb = new StringBuilder("<dataValidations count=\"" + list.length() + "\">");
        for (int i = 0; i < list.length(); i++) {
            JSONObject v = list.optJSONObject(i);
            if (v == null) continue;
            String ref = v.optString("ref", "");
            if (ref.isEmpty()) continue;
            JSONArray items = v.optJSONArray("list");
            if (items == null) continue;
            StringBuilder joined = new StringBuilder();
            for (int k = 0; k < items.length(); k++) {
                if (k > 0) joined.append(",");
                joined.append(items.optString(k));
            }
            sb.append("<dataValidation type=\"list\" allowBlank=\"1\" showDropDown=\"0\" sqref=\"").append(ref).append("\">")
              .append("<formula1>\"").append(esc(joined.toString())).append("\"</formula1>")
              .append("</dataValidation>");
        }
        sb.append("</dataValidations>");
        return sb.toString();
    }

    // ===================== 包结构 =====================

    private static String contentTypes(int sheetCount) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
          .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
          .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
          .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
          .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
          .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 0; i < sheetCount; i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
              .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static String contentTypes(int sheetCount, JSONArray sheets) {
        StringBuilder sb = new StringBuilder(contentTypes(sheetCount));
        StringBuilder extra = new StringBuilder();
        for (int i = 0; i < sheets.length(); i++) {
            JSONObject sh = sheets.optJSONObject(i);
            if (sh == null || sh.optJSONObject("chart") == null) continue;
            int n = i + 1;
            extra.append("<Override PartName=\"/xl/drawings/drawing").append(n)
                 .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawing+xml\"/>")
                 .append("<Override PartName=\"/xl/charts/chart").append(n)
                 .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.drawingml.chart+xml\"/>");
        }
        int at = sb.lastIndexOf("</Types>");
        return sb.substring(0, at) + extra + "</Types>";
    }

    // ===================== 图表 =====================

    private static String sheetRels(int n) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdD1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing\" Target=\"../drawings/drawing" + n + ".xml\"/>"
                + "</Relationships>";
    }

    private static String drawingRels(int n) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdC1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart\" Target=\"../charts/chart" + n + ".xml\"/>"
                + "</Relationships>";
    }

    /** 把图表锚在表格右侧：from 列由 anchor 决定，宽度按列数估。 */
    private static String drawingXml(int n, JSONObject chart) {
        // 默认放在表格下方：右侧锚定容易超出打印区域，被页边距裁掉半个图
        int fromCol = chart.optInt("col", 0);
        int fromRow = chart.optInt("row", 12);
        int cols = chart.optInt("cols", 7);
        int rows = chart.optInt("rows", 20);
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<xdr:wsDr xmlns:xdr=\"http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
                + "<xdr:twoCellAnchor>"
                + "<xdr:from><xdr:col>" + fromCol + "</xdr:col><xdr:colOff>0</xdr:colOff>"
                + "<xdr:row>" + fromRow + "</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>"
                + "<xdr:to><xdr:col>" + (fromCol + cols) + "</xdr:col><xdr:colOff>0</xdr:colOff>"
                + "<xdr:row>" + (fromRow + rows) + "</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>"
                + "<xdr:graphicFrame macro=\"\">"
                + "<xdr:nvGraphicFramePr><xdr:cNvPr id=\"2\" name=\"Chart " + n + "\"/>"
                + "<xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>"
                + "<xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">"
                + "<c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" r:id=\"rIdC1\"/>"
                + "</a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/>"
                + "</xdr:twoCellAnchor></xdr:wsDr>";
    }

    /** 图表交给共用的生成器（xlsx 与 pptx 同一份实现）。 */
    private static String chartXml(JSONObject chart) {
        return ChartXml.chartSpace(chart);
    }

    // ===================== 小工具 =====================

    private static String colName(int col) {
        StringBuilder sb = new StringBuilder();
        int c = col;
        while (c > 0) {
            int rem = (c - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            c = (c - 1) / 26;
        }
        return sb.toString();
    }

    private static String fmtNum(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }

    private static void put(ZipOutputStream z, String name, String content) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes("UTF-8"));
        z.closeEntry();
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
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}

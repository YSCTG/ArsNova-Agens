package com.arsnova.agens;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * DrawingML 图表生成器（xlsx 与 pptx 共用）。
 *
 * 支持：
 *   bar   柱状（clustered / stacked / percentStacked，barDir 可横放）
 *   line  折线（可带标记点）
 *   pie   饼图
 *   scatter 散点（需要 x / y 两列）
 *   combo 组合图：主轴上柱状、副轴上折线（常见于"数量 + 占比"）
 *
 * 数据一律写成字面量缓存（numLit / strLit），不引用单元格范围——
 * 这样 pptx 里也能用同一份图表，不必依赖工作表。
 */
public final class ChartXml {

    private ChartXml() {}

    /** 多系列默认配色：同色会让堆叠/簇状完全分不清。 */
    private static final String[] PALETTE = {
            "E46F24", "4A90D9", "6FBF73", "F2C94C", "B07CE8", "EB5757"};

    private static final String AX_CAT = "111111";
    private static final String AX_VAL = "222222";
    private static final String AX_CAT2 = "333333";
    private static final String AX_VAL2 = "444444";

    /**
     * @param chart {type,title,cats,series[,stacking,horizontal,color]}
     */
    public static String chartSpace(JSONObject chart) {
        String type = chart.optString("type", "bar").toLowerCase(java.util.Locale.US);
        String title = chart.optString("title", "");
        String accent = hex(chart.optString("color", "#E46F24"));
        String ink = hex(chart.optString("ink", "#262626"));

        String plot;
        boolean hasAxes = !"pie".equals(type);
        boolean secondary = false;

        if ("pie".equals(type)) {
            plot = "<c:pieChart><c:varyColors val=\"1\"/>" + seriesList(chart, null, false)
                    + "</c:pieChart>";
        } else if ("scatter".equals(type)) {
            plot = "<c:scatterChart><c:scatterStyle val=\"lineMarker\"/><c:varyColors val=\"0\"/>"
                    + scatterSeries(chart)
                    + "<c:axId val=\"" + AX_CAT + "\"/><c:axId val=\"" + AX_VAL + "\"/>"
                    + "</c:scatterChart>";
        } else if ("combo".equals(type)) {
            secondary = true;
            StringBuilder bars = new StringBuilder();
            StringBuilder lines = new StringBuilder();
            JSONArray sers = chart.optJSONArray("series");
            if (sers != null) {
                for (int i = 0; i < sers.length(); i++) {
                    JSONObject s = sers.optJSONObject(i);
                    if (s == null) continue;
                    boolean line = "line".equalsIgnoreCase(s.optString("as", "bar"));
                    JSONArray cats = chart.optJSONArray("cats");
                    if (line) lines.append(series(s, i, true, true, cats));
                    else bars.append(series(s, i, false, false, cats));
                }
            }
            plot = "<c:barChart><c:barDir val=\"col\"/><c:grouping val=\"clustered\"/>"
                    + "<c:varyColors val=\"0\"/>" + bars
                    + "<c:gapWidth val=\"80\"/><c:axId val=\"" + AX_CAT + "\"/><c:axId val=\"" + AX_VAL + "\"/>"
                    + "</c:barChart>"
                    + "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>" + lines
                    + "<c:marker val=\"1\"/><c:axId val=\"" + AX_CAT2 + "\"/><c:axId val=\"" + AX_VAL2 + "\"/>"
                    + "</c:lineChart>";
        } else if ("line".equals(type)) {
            plot = "<c:lineChart><c:grouping val=\"standard\"/><c:varyColors val=\"0\"/>"
                    + seriesList(chart, null, true)
                    + "<c:marker val=\"1\"/>"
                    + "<c:axId val=\"" + AX_CAT + "\"/><c:axId val=\"" + AX_VAL + "\"/>"
                    + "</c:lineChart>";
        } else {
            String stacking = chart.optString("stacking", "clustered");
            String grouping = "stacked".equals(stacking) ? "stacked"
                    : ("percentStacked".equals(stacking) ? "percentStacked" : "clustered");
            String dir = chart.optBoolean("horizontal", false) ? "bar" : "col";
            plot = "<c:barChart><c:barDir val=\"" + dir + "\"/><c:grouping val=\"" + grouping + "\"/>"
                    + "<c:varyColors val=\"0\"/>"
                    + seriesList(chart, null, false)
                    + "<c:gapWidth val=\"60\"/>"
                    + "<c:axId val=\"" + AX_CAT + "\"/><c:axId val=\"" + AX_VAL + "\"/>"
                    + "</c:barChart>";
        }

        String axes = "";
        if (hasAxes) {
            axes = catAx(AX_CAT, AX_VAL, "b") + valAx(AX_VAL, AX_CAT, "l", false);
            if (secondary) {
                axes += catAx(AX_CAT2, AX_VAL2, "b")
                        + valAx(AX_VAL2, AX_CAT2, "r", true);
            }
        }

        String legend = "pie".equals(type)
                ? "<c:legend><c:legendPos val=\"r\"/><c:overlay val=\"0\"/></c:legend>"
                : "<c:legend><c:legendPos val=\"b\"/><c:overlay val=\"0\"/></c:legend>";

        String titleXml = title.isEmpty()
                ? "<c:autoTitleDeleted val=\"1\"/>"
                : "<c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r>"
                + "<a:rPr lang=\"zh-CN\" sz=\"1200\" b=\"1\"/><a:t>" + esc(title) + "</a:t></a:r></a:p>"
                + "</c:rich></c:tx><c:overlay val=\"0\"/></c:title><c:autoTitleDeleted val=\"0\"/>";

        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<c:roundedCorners val=\"0\"/><c:chart>" + titleXml
                + "<c:plotArea><c:layout/>" + plot + axes + "</c:plotArea>"
                + legend
                + "<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/>"
                + "</c:chart>"
                + "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"900\">"
                + "<a:solidFill><a:srgbClr val=\"" + ink + "\"/></a:solidFill>"
                + "</a:defRPr></a:pPr><a:endParaRPr lang=\"zh-CN\"/></a:p></c:txPr>"
                + "</c:chartSpace>";
    }

    // ===================== 系列 =====================

    /** 通用系列：柱状 / 折线 / 饼。给 secondary 时挂到副轴。 */
    private static String series(JSONObject s, int idx, boolean line, boolean secondary,
                                 JSONArray defaultCats) {
        JSONArray vals = s.optJSONArray("vals");
        String own = s.optString("color", "");
        String hex = own.isEmpty() ? PALETTE[idx % PALETTE.length] : hex(own);
        String name = s.optString("name", "系列" + (idx + 1));

        StringBuilder sb = new StringBuilder();
        sb.append("<c:ser><c:idx val=\"").append(idx).append("\"/><c:order val=\"").append(idx).append("\"/>")
          .append("<c:tx><c:strRef><c:f>\"series\"</c:f><c:strCache><c:ptCount val=\"1\"/>")
          .append("<c:pt idx=\"0\"><c:v>").append(esc(name)).append("</c:v></c:pt>")
          .append("</c:strCache></c:strRef></c:tx>")
          .append("<c:spPr>")
          .append(line
                  ? "<a:ln w=\"28575\"><a:solidFill><a:srgbClr val=\"" + hex + "\"/></a:solidFill></a:ln>"
                  : "<a:solidFill><a:srgbClr val=\"" + hex + "\"/></a:solidFill><a:ln><a:noFill/></a:ln>")
          .append("</c:spPr>")
          .append("<c:cat><c:strLit><c:ptCount val=\"0\"/></c:strLit></c:cat>")
          .append("<c:val><c:numLit><c:ptCount val=\"0\"/></c:numLit></c:val>");
        // 上面两个占位稍后由调用方替换更麻烦，这里直接写实
        sb.setLength(0);
        sb.append("<c:ser><c:idx val=\"").append(idx).append("\"/><c:order val=\"").append(idx).append("\"/>")
          .append("<c:tx><c:strRef><c:f>\"series\"</c:f><c:strCache><c:ptCount val=\"1\"/>")
          .append("<c:pt idx=\"0\"><c:v>").append(esc(name)).append("</c:v></c:pt>")
          .append("</c:strCache></c:strRef></c:tx>")
          .append("<c:spPr>")
          .append(line
                  ? "<a:ln w=\"28575\"><a:solidFill><a:srgbClr val=\"" + hex + "\"/></a:solidFill></a:ln>"
                  : "<a:solidFill><a:srgbClr val=\"" + hex + "\"/></a:solidFill><a:ln><a:noFill/></a:ln>")
          .append("</c:spPr>")
          .append(catLit(s, defaultCats))
          .append(numLit(vals));
        if (secondary) sb.append("<c:spPr><a:ln w=\"28575\"><a:solidFill><a:srgbClr val=\"")
                            .append(hex).append("\"/></a:solidFill></a:ln></c:spPr>");
        sb.append("</c:ser>");
        return sb.toString();
    }

    private static String seriesList(JSONObject chart, String unused, boolean line) {
        StringBuilder sb = new StringBuilder();
        JSONArray sers = chart.optJSONArray("series");
        if (sers == null) return "";
        for (int i = 0; i < sers.length(); i++) {
            JSONObject s = sers.optJSONObject(i);
            JSONArray cats = chart.optJSONArray("cats");
            if (s != null) sb.append(series(s, i, line, false, cats));
        }
        return sb.toString();
    }

    /** 散点系列：xVal / yVal 两组字面量。 */
    private static String scatterSeries(JSONObject chart) {
        StringBuilder sb = new StringBuilder();
        JSONArray sers = chart.optJSONArray("series");
        if (sers == null) return "";
        for (int i = 0; i < sers.length(); i++) {
            JSONObject s = sers.optJSONObject(i);
            if (s == null) continue;
            JSONArray xs = s.optJSONArray("x");
            JSONArray ys = s.optJSONArray("y");
            if (ys == null) ys = s.optJSONArray("vals");
            String own = s.optString("color", "");
            String hex = own.isEmpty() ? PALETTE[i % PALETTE.length] : hex(own);
            sb.append("<c:ser><c:idx val=\"").append(i).append("\"/><c:order val=\"").append(i).append("\"/>")
              .append("<c:tx><c:strRef><c:f>\"series\"</c:f><c:strCache><c:ptCount val=\"1\"/>")
              .append("<c:pt idx=\"0\"><c:v>").append(esc(s.optString("name", "系列" + (i + 1))))
              .append("</c:v></c:pt></c:strCache></c:strRef></c:tx>")
              .append("<c:spPr><a:ln w=\"19050\"><a:solidFill><a:srgbClr val=\"").append(hex)
              .append("\"/></a:solidFill></a:ln></c:spPr>")
              .append("<c:xVal>").append(numLitBody(xs)).append("</c:xVal>")
              .append("<c:yVal>").append(numLitBody(ys)).append("</c:yVal>")
              .append("</c:ser>");
        }
        return sb.toString();
    }

    private static String catLit(JSONObject s, JSONArray defaultCats) {
        JSONArray cats = s.optJSONArray("cats");
        if (cats == null) cats = defaultCats;
        StringBuilder sb = new StringBuilder("<c:cat><c:strLit><c:ptCount val=\"")
                .append(cats == null ? 0 : cats.length()).append("\"/>");
        if (cats != null) {
            for (int i = 0; i < cats.length(); i++) {
                sb.append("<c:pt idx=\"").append(i).append("\"><c:v>")
                  .append(esc(cats.optString(i))).append("</c:v></c:pt>");
            }
        }
        return sb.append("</c:strLit></c:cat>").toString();
    }

    private static String numLit(JSONArray vals) {
        return "<c:val>" + numLitBody(vals) + "</c:val>";
    }

    private static String numLitBody(JSONArray vals) {
        StringBuilder sb = new StringBuilder("<c:numLit><c:ptCount val=\"")
                .append(vals == null ? 0 : vals.length()).append("\"/>");
        if (vals != null) {
            for (int i = 0; i < vals.length(); i++) {
                sb.append("<c:pt idx=\"").append(i).append("\"><c:v>")
                  .append(vals.optDouble(i, 0)).append("</c:v></c:pt>");
            }
        }
        return sb.append("</c:numLit>").toString();
    }

    // ===================== 坐标轴 =====================

    private static String catAx(String id, String crossId, String pos) {
        return "<c:catAx><c:axId val=\"" + id + "\"/>"
                + "<c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/>"
                + "<c:axPos val=\"" + pos + "\"/><c:crossAx val=\"" + crossId + "\"/>"
                + "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"900\"/></a:pPr>"
                + "<a:endParaRPr/></a:p></c:txPr></c:catAx>";
    }

    private static String valAx(String id, String crossId, String pos, boolean secondary) {
        return "<c:valAx><c:axId val=\"" + id + "\"/>"
                + "<c:scaling><c:orientation val=\"minMax\"/></c:scaling><c:delete val=\"0\"/>"
                + "<c:axPos val=\"" + pos + "\"/>"
                + (secondary ? "<c:crosses val=\"max\"/>" : "")
                + "<c:majorGridlines/><c:crossAx val=\"" + crossId + "\"/>"
                + "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"900\"/></a:pPr>"
                + "<a:endParaRPr/></a:p></c:txPr></c:valAx>";
    }

    // ===================== 小工具 =====================

    private static String hex(String c) {
        if (c == null) return "E46F24";
        String v = c.startsWith("#") ? c.substring(1) : c;
        if (v.length() == 8) v = v.substring(2);
        return v.length() == 6 ? v.toUpperCase(java.util.Locale.US) : "E46F24";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

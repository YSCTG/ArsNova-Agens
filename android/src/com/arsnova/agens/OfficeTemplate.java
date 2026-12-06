package com.arsnova.agens;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 模板填充：把现成的 docx 当模板，替换里面的 ${占位符}。
 *
 * 为什么要这么做：引擎不负责"创作"，我们手写的 OOXML 也不可能有真正的版面设计。
 * 但模板可以从 Word / WPS / 网页导出，带着字体、配色、页边距、页眉页脚——
 * 我们只替换文字，版面原样保留，成品就和电脑版做出来的一样。
 *
 * 只在**字符层**做替换：不解析样式、不重建文档，其余字节原样拷贝。
 * 占位符支持 ${key}、{{key}}、[[key]] 三种写法。
 */
public final class OfficeTemplate {

    private OfficeTemplate() {}

    /** 结果：成功了几处、哪些没替换（跨了多个 run 或者没提供值）。 */
    public static final class Result {
        public int replaced;
        public int missing;
        public final List<String> unresolved = new ArrayList<>();
    }

    /**
     * @param values  占位符 → 文本
     * @param outFile 输出 docx
     */
    public static Result fill(File template, Map<String, String> values, File outFile) throws Exception {
        return fill(template, values, outFile, null);
    }

    /**
     * 填充 + 追加。
     *
     * appendDoc 非空时，把 DocxRich 生成的正文块插到模板 sectPr 之前——
     * 于是"品牌版式来自模板、正文来自结构化内容"可以在同一份文件里成立。
     * 图片不参与追加（追加内容只进 document.xml，不带 media 部件）。
     */
    public static Result fill(File template, Map<String, String> values, File outFile,
                       String appendBlocks) throws Exception {
        Result result = new Result();
        try (ZipFile zip = new ZipFile(template);
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(outFile))) {

            java.util.Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                byte[] data;
                String name = e.getName();
                boolean textPart = name.startsWith("word/")
                        && name.endsWith(".xml")
                        && (name.contains("document") || name.contains("header")
                            || name.contains("footer") || name.contains("footnotes"));
                try (InputStream in = zip.getInputStream(e)) {
                    data = readAll(in);
                }
                if (textPart) {
                    String xml = new String(data, "UTF-8");
                    String replaced = replaceInRuns(xml, values, result);
                    if (appendBlocks != null && !appendBlocks.isEmpty()
                            && "word/document.xml".equals(name)) {
                        replaced = appendToBody(replaced, appendBlocks);
                    }
                    data = replaced.getBytes("UTF-8");
                }
                ZipEntry ne = new ZipEntry(name);
                ne.setTime(e.getTime());
                out.putNextEntry(ne);
                out.write(data);
                out.closeEntry();
            }
        }
        return result;
    }

    /**
     * 在 <w:t> 文本节点里替换。
     *
     * 只处理"完整落在一个 w:t 里"的占位符——这是手打模板的常见形态。
     * 被 Word 拆成多个 run 的占位符（中间夹着拼写检查或格式标记）不在这里硬凑，
     * 而是记进 unresolved，让调用方知道该改模板。
     */
    private static String replaceInRuns(String xml, Map<String, String> values, Result result) {
        StringBuilder sb = new StringBuilder(xml.length() + 256);
        int i = 0;
        while (true) {
            int open = xml.indexOf("<w:t", i);
            if (open < 0) { sb.append(xml, i, xml.length()); break; }
            int txtStart = xml.indexOf('>', open);
            if (txtStart < 0) { sb.append(xml, i, xml.length()); break; }
            txtStart++;
            int close = xml.indexOf("</w:t>", txtStart);
            if (close < 0) { sb.append(xml, i, xml.length()); break; }

            sb.append(xml, i, txtStart);
            String text = xml.substring(txtStart, close);
            String replaced = text;
            for (Map.Entry<String, String> kv : values.entrySet()) {
                for (String form : new String[]{"${" + kv.getKey() + "}",
                        "{{" + kv.getKey() + "}}", "[[" + kv.getKey() + "]]"}) {
                    if (replaced.contains(form)) {
                        replaced = replaced.replace(form, escape(kv.getValue()));
                        result.replaced++;
                    }
                }
            }
            // 没替换掉的占位符记一笔（便于调用方提示"模板里有没给值的变量"）
            if (replaced.contains("${") || replaced.contains("{{")) {
                result.missing++;
                if (result.unresolved.size() < 8) result.unresolved.add(text.trim());
            }
            sb.append(replaced);
            i = close;
        }
        return sb.toString();
    }


    /** 把正文块插到最后一个 sectPr 之前（sectPr 必须留在 body 末尾）。 */
    private static String appendToBody(String xml, String blocks) {
        int sect = xml.lastIndexOf("<w:sectPr");
        if (sect > 0) return xml.substring(0, sect) + blocks + xml.substring(sect);
        int bodyEnd = xml.lastIndexOf("</w:body>");
        if (bodyEnd > 0) return xml.substring(0, bodyEnd) + blocks + xml.substring(bodyEnd);
        return xml;
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }
}

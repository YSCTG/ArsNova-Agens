package com.arsnova.agens;

import org.json.JSONObject;

/**
 * 能力包：网络与浏览器。
 *
 * 浏览器那组工具的实现本来就只依赖 `Browser` 静态接口，
 * 所以直接把 Agent 里的分支搬过来即可——不需要宿主提供新的钩子。
 * 这一族能干净地搬走，说明 fs 那轮定的 Ctx 是够用的。
 */
public final class PkgWeb {

    public static void install() {
        Kernel.Pkg p = new Kernel.Pkg("web", "网络与浏览器");
        p.version = "1.1";
        p.tools.add(new Fetch());
        p.tools.add(new Search());
        p.tools.add(new Open());
        p.tools.add(new Text());
        p.tools.add(new Js());
        p.tools.add(new Enter());
        p.tools.add(new Click());
        p.tools.add(new Type());
        Kernel.register(p);
    }

    static final class Fetch extends Kernel.PkgTool {
        public String name() { return "net_fetch"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "抓一个网址的正文（纯文本），用于读文档 / 接口返回。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"url"}, new String[]{"string"}, new String[]{"http(s) 地址"}),
                    new String[]{"url"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            return netFetch(ctx, a.optString("url", ""));
        }
    }

    static final class Search extends Kernel.PkgTool {
        public String name() { return "web_search"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "搜索网页，返回标题 + 链接 + 摘要。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"query", "count"}, new String[]{"string", "integer"},
                    new String[]{"查询词", "返回几条，默认 8"}),
                    new String[]{"query"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            return webSearch(ctx, a.optString("query", ""));
        }
    }

    static final class Open extends Kernel.PkgTool {
        public String name() { return "browser_open"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "用隐藏浏览器打开网址并读回正文（不会把界面顶到用户面前）。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"url"}, new String[]{"string"}, new String[]{"http(s) / file:// / 绝对路径"}),
                    new String[]{"url"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String url = a.optString("url", "").trim();
            if (url.startsWith("/")) url = "file://" + url;
            if (!url.startsWith("http") && !url.startsWith("file://")) {
                return "错误：url 要是 http(s):// 或 file:// 或绝对路径";
            }
            String err = Browser.open(url, 40);
            if (err != null) return err;
            String txt = Browser.text(20);
            if (txt.length() > 6000) txt = txt.substring(0, 6000) + "\n…已截断";
            return Browser.where() + "\n\n" + txt;
        }
    }

    static final class Text extends Kernel.PkgTool {
        public String name() { return "browser_text"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "读当前页面正文。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(new String[]{}, new String[]{}, new String[]{}), new String[]{});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String txt = Browser.text(20);
            if (txt == null || txt.isEmpty()) return "页面没有可见文字（可能还在加载，或者被拦了）";
            return txt.length() > 8000 ? txt.substring(0, 8000) + "\n…已截断" : txt;
        }
    }

    static final class Js extends Kernel.PkgTool {
        public String name() { return "browser_js"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "在当前页面执行一段 JS 并取回结果。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"code"}, new String[]{"string"}, new String[]{"JS 代码"}),
                    new String[]{"code"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String r = Browser.js(a.optString("code", ""), 20);
            return r == null || r.isEmpty() ? "（返回空）" : r;
        }
    }

    static final class Enter extends Kernel.PkgTool {
        public String name() { return "browser_enter"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "在输入框里按回车提交。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"selector"}, new String[]{"string"}, new String[]{"CSS 选择器"}),
                    new String[]{"selector"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String sel = a.optString("selector", "");
            String r = Browser.enter(sel);
            if ("NOT_FOUND".equals(r)) return "没找到这个元素：" + sel;
            return "已提交（" + r + "）";
        }
    }

    static final class Click extends Kernel.PkgTool {
        public String name() { return "browser_click"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "点击页面元素。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"selector"}, new String[]{"string"}, new String[]{"CSS 选择器"}),
                    new String[]{"selector"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String sel = a.optString("selector", "");
            String r = Browser.click(sel);
            return "NOT_FOUND".equals(r) ? "没找到这个元素：" + sel : "已点击（" + r + "）";
        }
    }

    static final class Type extends Kernel.PkgTool {
        public String name() { return "browser_type"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "往输入框里输入文字。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"selector", "value"}, new String[]{"string", "string"},
                    new String[]{"CSS 选择器", "要输入的内容"}),
                    new String[]{"selector", "value"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) {
            String sel = a.optString("selector", "");
            String r = Browser.type(sel, a.optString("value", ""));
            return "NOT_FOUND".equals(r) ? "没找到这个输入框：" + sel : "已输入（" + r + "）";
        }
    }

    // ===================== 实现（从 Agent 搬来） =====================

    public static final String[] SEARCH_ENGINES = {
            "https://cn.bing.com/search?format=rss&q=",
            "https://www.bing.com/search?format=rss&q=",
    };

    private static String httpText(Kernel.Ctx ctx, String url) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 ArsNova Agens/0.6");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            int code = c.getResponseCode();
            if (code >= 400) return null;
            return readText(c.getInputStream());
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) { try { c.disconnect(); } catch (Exception ignored) {} }
        }
    }

    public static String parseResults(String xml) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<item>([\\s\\S]*?)</item>", java.util.regex.Pattern.DOTALL).matcher(xml);
        while (m.find() && n < 6) {
            String item = m.group(1);
            String title = xmlText(item, "title");
            String link = xmlText(item, "link");
            if (title.isEmpty() || link.isEmpty()) continue;
            n++;
            sb.append(n).append(". ").append(title).append('\n')
              .append("   ").append(link).append('\n');
        }
        return n > 0 ? sb.toString() : null;
    }

    public static String netFetch(Kernel.Ctx ctx, String url) {
        if (url == null || url.isEmpty()) return "错误：空 URL";
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "错误：只支持 http/https";
        String host;
        try {
            host = new java.net.URI(url).getHost();
        } catch (Exception e) {
            return "错误：URL 解析失败：" + e.getMessage();
        }
        if (host == null) return "错误：URL 解析失败";
        if (!ctx.gate("net.fetch", host)) return ctx.denied("net.fetch");
        ctx.onTool("net_fetch", host);
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "ArsNova Agens/0.6");
            int code = c.getResponseCode();
            String body = readText(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (body.length() > 20000) body = body.substring(0, 20000) + "\n…已截断";
            return "HTTP " + code + "  " + c.getContentType() + "\n" + body;
        } catch (Exception e) {
            return "错误：" + e.getMessage();
        } finally {
            if (c != null) { try { c.disconnect(); } catch (Exception ignored) {} }
        }
    }

    public static String webSearch(Kernel.Ctx ctx, String query) {
        if (query == null || query.trim().isEmpty()) return "错误：空查询";
        if (!ctx.gate("net.fetch", "search: " + query)) return ctx.denied("net.fetch");
        ctx.onTool("web_search", query);

        String q;
        try { q = java.net.URLEncoder.encode(query, "UTF-8"); }
        catch (Exception e) { return "错误：查询编码失败"; }

        StringBuilder errs = new StringBuilder();
        long started = System.currentTimeMillis();
        for (String engine : SEARCH_ENGINES) {
            if (System.currentTimeMillis() - started > 16000) {
                errs.append("· 搜索链超时，停止尝试\n");
                break;
            }
            try {
                String html = httpText(ctx, engine + q);
                if (html == null) { errs.append("· ").append(engine).append(" 无响应\n"); continue; }
                String parsed = parseResults(html);
                if (parsed != null && !parsed.isEmpty()) return parsed;
                errs.append("· ").append(engine).append(" 没解析到结果\n");
            } catch (Exception e) {
                errs.append("· ").append(engine).append(" ").append(e.getMessage()).append('\n');
            }
        }
        return "所有搜索源都失败：\n" + errs
                + "可以用 net_fetch 直接打开你知道的网址。";
    }

    /** 读一个流为文本（搬来的私有工具函数）。 */
    private static String readText(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), "UTF-8");
    }


    public static String xmlText(String item, String tag) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<" + tag + ">([\\s\\S]*?)</" + tag + ">").matcher(item);
        if (!m.find()) return "";
        String v = m.group(1);
        v = v.replace("<![CDATA[", "").replace("]]>", "");
        v = v.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&#39;", "'");
        return stripTags(v);
    }


    public static String stripTags(String s) {
        return s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }
}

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
            // 读网页和把本机数据发出去不是一回事：
            // 带 body 的请求（POST/PUT/PATCH/DELETE）算"出境"，走 net.egress 这个能力。
            String m = a.optString("method", "GET").toUpperCase(java.util.Locale.US);
            if (!"GET".equals(m) && !"HEAD".equals(m) && a.has("body")) {
                if (!ctx.gate("net.egress", m + " " + a.optString("url", ""))) return ctx.denied("net.egress");
            }
            return netFetch(ctx, a.optString("url", ""));
        }
    }

    static final class Search extends Kernel.PkgTool {
        public String name() { return "web_search"; }
        public String capability() { return "net.fetch"; }
        public String description() { return "搜索网页，返回标题 + 链接 + 摘要。"; }
        public JSONObject schema() throws Exception {
            return ToolCatalog.schema(ToolCatalog.props(
                    new String[]{"query", "count", "read", "site"},
                    new String[]{"string", "integer", "boolean", "string"},
                    new String[]{"查询词", "返回几条，默认 8（上限 20）",
                            "true = 顺便把前 3 条的正文也读回来（慢一点，但省得再逐条抓）",
                            "只在某个站内搜（给域名）"}),
                    new String[]{"query"});
        }
        public String call(JSONObject a, Kernel.Ctx ctx) throws Exception {
            return webSearch(ctx, a.optString("query", ""), a.optInt("count", 8),
                    a.optBoolean("read", false), a.optString("site", ""));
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

    /** 引擎表：名字 → URL 模板。Bing 用 RSS（结构稳），DDG 用 HTML（覆盖面广）。 */
    /**
     * 引擎表：按"这条网络真的通"来选，不是按名气。
     * 实测（2026-12）：cn.bing 稳、360 可用；www.bing 返回空、ddg/brave 打不通。
     */
    public static final String[][] SEARCH_ENGINES = {
            {"cn.bing", "https://cn.bing.com/search?format=rss&q="},
            {"360", "https://www.so.com/s?q="},
    };

    /** 一条搜索结果。 */
    static final class Hit {
        String title, link, snippet, source;
        Hit(String t, String l, String sn, String src) { title = t; link = l; snippet = sn; source = src; }
    }

    /** 同义词缓存：10 分钟内的同一 query 直接返回，省时也省钱。 */
    private static final java.util.Map<String, Object[]> SEARCH_CACHE = new java.util.HashMap<>();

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
        return webSearch(ctx, query, 8, false, "");
    }

    /**
     * 全网搜索：并行打多个引擎、合并去重、可选把前几条的正文也读回来。
     *
     * 为什么并行：串行时第一个源慢就整轮慢，而且第一个源有结果就不再问第二个，
     * 覆盖面被人为压窄。并行 + 合并之后，慢的那个不再拖后腿。
     */
    public static String webSearch(Kernel.Ctx ctx, String query, int count, boolean read, String site) {
        if (query == null || query.trim().isEmpty()) return "错误：空查询";
        if (!ctx.gate("net.fetch", "search: " + query)) return ctx.denied("net.fetch");

        int want = Math.max(1, Math.min(20, count));
        final String q0 = site == null || site.trim().isEmpty()
                ? query.trim() : (query.trim() + " site:" + site.trim());
        String cacheKey = want + "|" + read + "|" + q0.toLowerCase();
        Object[] cached = SEARCH_CACHE.get(cacheKey);
        if (cached != null && System.currentTimeMillis() - (Long) cached[0] < 10 * 60 * 1000L) {
            return "（缓存，10 分钟内搜过）\n" + cached[1];
        }

        ctx.onTool("web_search", q0);
        final String q;
        try { q = java.net.URLEncoder.encode(q0, "UTF-8"); }
        catch (Exception e) { return "错误：查询编码失败"; }

        // —— 并行打引擎 ——
        final java.util.List<Hit> hits = java.util.Collections.synchronizedList(new java.util.ArrayList<Hit>());
        final StringBuilder errs = new StringBuilder();
        java.util.List<Thread> ts = new java.util.ArrayList<>();
        for (final String[] eng : SEARCH_ENGINES) {
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        String body = httpText(ctx, eng[1] + q);
                        if (body == null) { synchronized (errs) { errs.append("· ").append(eng[0]).append(" 无响应\n"); } return; }
                        java.util.List<Hit> got = "cn.bing".equals(eng[0])
                                ? parseRss(body, eng[0]) : parseAnchors(body, eng[0]);
                        if (got.isEmpty()) { synchronized (errs) { errs.append("· ").append(eng[0]).append(" 没解析到结果\n"); } return; }
                        hits.addAll(got);
                    } catch (Throwable e) {
                        synchronized (errs) { errs.append("· ").append(eng[0]).append(" ").append(e.getMessage()).append('\n'); }
                    }
                }
            }, "search-" + eng[0]);
            t.setDaemon(true);
            ts.add(t);
            t.start();
        }
        long deadline = System.currentTimeMillis() + 9000;
        for (Thread t : ts) {
            long left = deadline - System.currentTimeMillis();
            try { t.join(Math.max(200, left)); } catch (InterruptedException ignored) {}
        }
        if (hits.isEmpty()) {
            return "所有搜索源都失败：\n" + errs + "可以用 net_fetch 直接打开你知道的网址。";
        }

        // —— 合并去重：同一个链接只留先到的那条，来源合并显示 ——
        java.util.LinkedHashMap<String, Hit> uniq = new java.util.LinkedHashMap<>();
        for (Hit h : hits) {
            String key = normLink(h.link);
            Hit old = uniq.get(key);
            if (old == null) uniq.put(key, h);
            else if (!old.source.contains(h.source)) old.source = old.source + "+" + h.source;
        }
        java.util.List<Hit> list = new java.util.ArrayList<>(uniq.values());

        // 相关性：把查询词在标题里的命中算主分，摘要里算半分；同分保持引擎原有顺序
        final String[] terms = q0.toLowerCase().split("\\s+");
        java.util.List<Hit> scored = new java.util.ArrayList<>(list);
        final java.util.Map<Hit, Integer> score = new java.util.HashMap<>();
        for (Hit h : scored) {
            String t = (h.title == null ? "" : h.title.toLowerCase());
            String sn = (h.snippet == null ? "" : h.snippet.toLowerCase());
            int sc = 0;
            for (String term : terms) {
                if (term.length() < 2) continue;
                if (t.contains(term)) sc += 2;
                if (sn.contains(term)) sc += 1;
            }
            sc += domainScore(h.link, h.title);
            score.put(h, sc);
        }
        java.util.Collections.sort(scored, new java.util.Comparator<Hit>() {
            @Override public int compare(Hit x, Hit y) {
                return score.get(y) - score.get(x);
            }
        });
        list = scored;
        if (list.size() > want) list = list.subList(0, want);

        // —— 可选：把前 3 条的正文读回来（模型就不用再一条条 net_fetch） ——
        final java.util.Map<Integer, String> bodies = new java.util.concurrent.ConcurrentHashMap<>();
        if (read) {
            int top = Math.min(3, list.size());
            java.util.List<Thread> rt = new java.util.ArrayList<>();
            for (int i = 0; i < top; i++) {
                final int idx = i;
                final String url = list.get(i).link;
                Thread t = new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            String html = httpText(ctx, url);
                            if (html == null) return;
                            String txt = extractText(html, 700);
                            // 太短的多半是 JS 壳子或登录墙，宁可不给，也不拿噪声充正文
                            if (txt != null && txt.length() >= 120) bodies.put(idx, txt);
                        } catch (Throwable ignored) {}
                    }
                }, "read-" + i);
                t.setDaemon(true);
                rt.add(t);
                t.start();
            }
            for (Thread t : rt) { try { t.join(9000); } catch (InterruptedException ignored) {} }
        }
        final int readWant = read ? Math.min(3, list.size()) : 0;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            Hit h = list.get(i);
            sb.append(i + 1).append(". ").append(h.title).append('\n')
              .append("   ").append(h.link).append('\n');
            if (h.snippet != null && !h.snippet.isEmpty()) sb.append("   ").append(h.snippet).append('\n');
            String body = bodies.get(i);
            if (body != null && !body.isEmpty()) sb.append("   正文：").append(body).append('\n');
            sb.append("   [").append(h.source).append("]\n");
        }
        if (readWant > 0) {
            int got = 0;
            for (int i = 0; i < readWant; i++) if (bodies.containsKey(i)) got++;
            if (got < readWant) {
                sb.append("\n（正文只抓到 ").append(got).append("/").append(readWant)
                  .append(" 条：其余的要么打不开，要么是 JS 壳子/登录墙。"
                        + "真要读它们，用 browser_open 走渲染。）\n");
            }
        }
        if (errs.length() > 0) sb.append("\n（部分源失败）\n").append(errs);

        String out = sb.toString();
        synchronized (SEARCH_CACHE) {
            if (SEARCH_CACHE.size() > 50) SEARCH_CACHE.clear();
            SEARCH_CACHE.put(cacheKey, new Object[]{System.currentTimeMillis(), out});
        }
        return out;
    }

    /**
     * 相关性打分里的"非关键词"部分。
     *
     * 教训：只看关键词命中会把「xxx_360翻译」「xxx的相关推荐」抬到最前面 ——
     * 那些页面确实原样重复了查询词，但对人没用。所以按域名给分、按噪声扣分。
     */
    static int domainScore(String link, String title) {
        String u = link == null ? "" : link.toLowerCase();
        String t = title == null ? "" : title;
        int sc = 0;
        // 一手来源：文档、代码、问答
        String[] good = {"github.com", "stackoverflow.com", "developer.android.com",
                "developer.mozilla.org", "wikipedia.org", "juejin.cn", "zhihu.com",
                "medium.com", "android.googlesource.com", "kotlinlang.org"};
        for (String g : good) if (u.contains(g)) { sc += 6; break; }
        // 二手但常有干货
        String[] ok = {"csdn.net", "jianshu.com", "cnblogs.com", "segmentfault.com", "oschina.net"};
        for (String g : ok) if (u.contains(g)) { sc += 3; break; }
        // 噪声：翻译页、推荐位、下载站、聚合导航
        String[] junk = {"翻译", "相关推荐", "相关搜索", "下载", "官网", "破解", "免费下载",
                "论坛", "导航", "大全", "怎么读", "是什么意"};
        for (String j : junk) if (t.contains(j)) { sc -= 8; break; }
        String tl = t.toLowerCase();
        if (tl.endsWith(".zip") || tl.endsWith(".apk") || tl.endsWith(".rar")) sc -= 10;
        // 搜索站自己的页面（没解出来跳转的那种）
        if (u.contains("so.com/") || u.contains("baidu.com/s?") || u.contains("sogou.com/web")) sc -= 15;
        return sc;
    }

    /** 规范化链接：去协议、去 tracking 参数、小写 host，用来去重。 */
    static String normLink(String u) {
        if (u == null) return "";
        String x = u.trim();
        int q = x.indexOf('?');
        if (q > 0) {
            String base = x.substring(0, q), qs = x.substring(q + 1);
            StringBuilder keep = new StringBuilder();
            for (String kv : qs.split("&")) {
                String k = kv.split("=")[0].toLowerCase();
                if (k.startsWith("utm_") || k.equals("ref") || k.equals("spm") || k.equals("from")) continue;
                if (keep.length() > 0) keep.append('&');
                keep.append(kv);
            }
            x = keep.length() > 0 ? base + "?" + keep : base;
        }
        return x.toLowerCase().replace("https://", "").replace("http://", "").replace("www.", "").replaceAll("/+$", "");
    }

    /** 解析 Bing RSS。 */
    static java.util.List<Hit> parseRss(String xml, String source) {
        java.util.List<Hit> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<item>([\\s\\S]*?)</item>", java.util.regex.Pattern.DOTALL).matcher(xml);
        while (m.find()) {
            String item = m.group(1);
            String title = xmlText(item, "title");
            String link = xmlText(item, "link");
            if (title.isEmpty() || link.isEmpty()) continue;
            out.add(new Hit(title, link, strip(xmlText(item, "description")), source));
        }
        return out;
    }

    /**
     * 通用锚点提取：从结果页里捞出"像结果"的链接。
     *
     * 为什么不给每家写专用解析器：百度/搜狗/360 的标题都在 h3 里、链接在外层 a 上，
     * 而且年年改版。抓 <a> + 文本长度 + 导航词过滤，规则稳定得多，
     * 漏掉几条无所谓，宁可少也不要一片乱码。
     */
    static java.util.List<Hit> parseAnchors(String html, String source) {
        java.util.List<Hit> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<a\\s[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]{2,400}?)</a>",
                java.util.regex.Pattern.DOTALL).matcher(html);
        String[] nav = {"下一页", "上一页", "登录", "注册", "首页", "更多", "帮助", "反馈",
                "隐私", "条款", "广告", "地图", "翻译", "设置", "下载 App"};
        while (m.find()) {
            String link = m.group(1).trim();
            String title = strip(m.group(2));
            if (link.isEmpty() || title.length() < 8 || title.length() > 120) continue;
            boolean skip = false;
            for (String w : nav) if (title.equals(w) || title.startsWith(w)) { skip = true; break; }
            if (skip) continue;
            if (!link.startsWith("http")) {
                if (link.startsWith("//")) link = "https:" + link;
                else if ("360".equals(source)) link = "https://www.so.com" + link;
                else continue;
            }
            link = unwrapJump(link);
            if (link == null || !link.startsWith("http")) continue;
            out.add(new Hit(title, link, "", source));
        }
        return out;
    }

    /** 搜索引擎自己的跳转链接里藏着真实地址（so.com/jump?u=、sogou/link?url=…）。 */
    static String unwrapJump(String link) {
        try {
            if (link.contains("jump?u=") || link.contains("?u=http") || link.contains("&u=http")) {
                int i = link.indexOf("u=http");
                if (i >= 0) {
                    String enc = link.substring(i + 2);
                    int amp = enc.indexOf('&');
                    if (amp > 0) enc = enc.substring(0, amp);
                    String dec = java.net.URLDecoder.decode(enc, "UTF-8");
                    if (dec.startsWith("http")) return dec;
                }
            }
        } catch (Throwable ignored) {}
        return link;
    }

    /** 解析 DuckDuckGo 的 HTML 结果页（无 JS 版本）。 */
    static java.util.List<Hit> parseDdg(String html, String source) {
        java.util.List<Hit> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<a[^>]+class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>",
                java.util.regex.Pattern.DOTALL).matcher(html);
        java.util.List<String> links = new java.util.ArrayList<>();
        while (m.find()) {
            String link = m.group(1);
            String title = strip(m.group(2));
            if (link.startsWith("/l/?") || link.contains("uddg=")) link = unwrapDdg(link);
            if (link.isEmpty() || title.isEmpty()) continue;
            links.add(link);
            out.add(new Hit(title, link, "", source));
        }
        // 摘要：result__snippet，顺序与结果一致
        java.util.regex.Matcher sm = java.util.regex.Pattern.compile(
                "class=\"result__snippet\"[^>]*>([\\s\\S]*?)</a>",
                java.util.regex.Pattern.DOTALL).matcher(html);
        int i = 0;
        while (sm.find() && i < out.size()) out.get(i++).snippet = strip(sm.group(1));
        return out;
    }

    /** DDG 的跳转链接里藏着真实地址（uddg=）。 */
    static String unwrapDdg(String link) {
        try {
            int i = link.indexOf("uddg=");
            if (i < 0) return link;
            String enc = link.substring(i + 5);
            int amp = enc.indexOf('&');
            if (amp > 0) enc = enc.substring(0, amp);
            return java.net.URLDecoder.decode(enc, "UTF-8");
        } catch (Throwable e) {
            return link;
        }
    }

    /** 把 HTML 压成可读纯文本（够用就好，不追求完美正文提取）。 */
    static String extractText(String html, int max) {
        if (html == null) return "";
        String t = html.replaceAll("(?is)<script[^>]*>[\\s\\S]*?</script>", " ")
                       .replaceAll("(?is)<style[^>]*>[\\s\\S]*?</style>", " ")
                       .replaceAll("(?is)<(br|/p|/div|/li|/h[1-6])>", "\n")
                       .replaceAll("(?s)<[^>]+>", " ");
        t = strip(t);
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }

    /** 读一个流为文本（搬来的私有工具函数）。 */
    private static String readText(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return new String(bo.toByteArray(), "UTF-8");
    }


    /** 去标签、解实体、压空白。 */
    static String strip(String v) {
        if (v == null) return "";
        String t = v.replaceAll("(?s)<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return t.replaceAll("\\s+", " ").trim();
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

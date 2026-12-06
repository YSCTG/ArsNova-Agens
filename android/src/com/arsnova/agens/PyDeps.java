package com.arsnova.agens;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 纯 Python 轮子 + 依赖自动安装。
 *
 * 做法刻意保持简单：**只认 PEP 503 的 simple 索引**——
 *   GET {index}/{归一化包名}/  →  HTML 里一堆 <a href="xxx-1.2.3-py3-none-any.whl">
 * 从中挑一个纯 Python 轮子下载安装，再看它的 Requires-Dist，递归处理。
 *
 * 明确不做：
 *  - 版本约束（`>=1.2,<2` 只用来挑版本，不做完整 solver；冲突时报告而不是硬解）
 *  - C 扩展轮子（没有编译链）
 *  - 索引之外的源（不解析 JSON API，只解析 HTML 链接）
 */
public final class PyDeps {

    private PyDeps() {}

    /** 默认索引；国内访问不了 PyPI 时可在设置里改。 */
    public static final String DEFAULT_INDEX = "https://pypi.org/simple";

    private static final Pattern HREF = Pattern.compile("href=\"([^\"]+\\.whl[^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_VER = Pattern.compile("^(.+?)-([0-9][^-]*)-(.*)\\.whl$");
    private static final int MAX_PACKAGES = 12;      // 一次调用最多装这么多个包，防失控

    public static final class Outcome {
        public final List<String> installed = new ArrayList<>();
        public final List<String> skipped = new ArrayList<>();
        public final List<String> failed = new ArrayList<>();

        public String describe() {
            StringBuilder sb = new StringBuilder();
            if (!installed.isEmpty()) sb.append("已装：").append(join(installed));
            if (!skipped.isEmpty()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("跳过（已存在或非纯轮子）：").append(join(skipped));
            }
            if (!failed.isEmpty()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("没装上：").append(join(failed));
            }
            return sb.length() == 0 ? "（没有需要安装的依赖）" : sb.toString();
        }

        private static String join(List<String> xs) {
            StringBuilder b = new StringBuilder();
            for (String x : xs) {
                if (b.length() > 0) b.append("、");
                b.append(x);
            }
            return b.toString();
        }
    }

    /**
     * 从一个本地轮子出发，把它缺的依赖补齐。
     *
     * @param root     已经装好的那个轮子（只用来读 Requires-Dist）
     * @param indexUrl simple 索引地址（不带尾斜杠也行）
     */
    public static Outcome installDeps(Context c, File root, String indexUrl, int maxDepth) {
        Outcome out = new Outcome();
        String base = (indexUrl == null || indexUrl.trim().isEmpty())
                ? DEFAULT_INDEX : indexUrl.trim();
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);

        Set<String> done = new LinkedHashSet<>();
        Set<String> seen = new LinkedHashSet<>();
        done.addAll(installedNormalized(c));

        try {
            ZipFile zf = new ZipFile(root);
            List<String> direct = PyLib.requiresDist(zf);
            zf.close();
            walk(c, base, direct, done, seen, out, maxDepth, 0);
        } catch (Exception e) {
            out.failed.add("读依赖失败：" + e.getMessage());
        }
        return out;
    }

    private static void walk(Context c, String index, List<String> wanted,
                             Set<String> done, Set<String> seen, Outcome out,
                             int maxDepth, int depth) {
        if (depth >= maxDepth) return;
        for (String spec : wanted) {
            if (out.installed.size() + out.failed.size() >= MAX_PACKAGES) return;
            String name = normalize(packageName(spec));
            if (name.isEmpty() || seen.contains(name)) continue;
            seen.add(name);
            if (done.contains(name)) {
                out.skipped.add(name + "（已有）");
                continue;
            }
            if ("python".equals(name) || "setuptools".equals(name) || "pip".equals(name)) continue;

            String wheelUrl = findWheel(index, name);
            if (wheelUrl == null) {
                out.failed.add(name + "（索引里没有纯 Python 轮子）");
                continue;
            }
            File tmp = new File(c.getCacheDir(), "wheels/" + wheelUrl.substring(wheelUrl.lastIndexOf('/') + 1));
            File parent = tmp.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            if (!download(wheelUrl, tmp)) {
                out.failed.add(name + "（下载失败）");
                continue;
            }
            PyLib.Result r = PyLib.install(c, tmp);
            if (!r.ok) {
                out.failed.add(name + "（" + r.message.replace("\n", " ") + "）");
                continue;
            }
            out.installed.add(name);
            done.add(name);

            // 递归：这个包自己的依赖
            try {
                ZipFile zf = new ZipFile(tmp);
                List<String> sub = PyLib.requiresDist(zf);
                zf.close();
                walk(c, index, sub, done, seen, out, maxDepth, depth + 1);
            } catch (Exception ignored) {}
        }
    }

    /** 在 simple 索引里找一个能用的纯 Python 轮子，返回绝对 URL。 */
    public static String findWheel(String index, String normalizedName) {
        String page = index + "/" + normalizedName + "/";
        String html = fetchText(page);
        if (html == null) return null;

        List<String> candidates = new ArrayList<>();
        Matcher m = HREF.matcher(html);
        while (m.find()) {
            String href = m.group(1);
            String file = href.substring(href.lastIndexOf('/') + 1);
            String lower = file.toLowerCase();
            if (!lower.endsWith(".whl")) continue;
            // 只认纯 Python：名字里要有 none-any
            if (!lower.contains("-none-any")) continue;
            candidates.add(href.startsWith("http") ? href
                    : (index + "/" + normalizedName + "/" + trimPrefix(href)));
        }
        if (candidates.isEmpty()) return null;

        // 挑版本号最大的那个（简单比较：按数字段比大小，够用）
        String best = candidates.get(0);
        for (String cand : candidates) {
            if (compareVersions(versionOf(cand), versionOf(best)) > 0) best = cand;
        }
        return best;
    }

    private static String trimPrefix(String href) {
        int i = href.indexOf('/');
        return i == 0 ? href.substring(1) : href;
    }

    public static String versionOf(String wheelUrl) {
        String file = wheelUrl.substring(wheelUrl.lastIndexOf('/') + 1);
        Matcher m = NAME_VER.matcher(file);
        return m.matches() ? m.group(2) : "0";
    }

    public static int compareVersions(String a, String b) {
        String[] x = a.split("[._-]");
        String[] y = b.split("[._-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            String xs = i < x.length ? x[i] : "0";
            String ys = i < y.length ? y[i] : "0";
            int xn = numericPrefix(xs);
            int yn = numericPrefix(ys);
            if (xn != yn) return xn - yn;
            int cmp = xs.compareTo(ys);
            if (cmp != 0) return cmp;
        }
        return 0;
    }

    private static int numericPrefix(String s) {
        int v = 0;
        for (int i = 0; i < s.length() && Character.isDigit(s.charAt(i)); i++) {
            v = v * 10 + (s.charAt(i) - '0');
            if (v > 100000) break;
        }
        return v;
    }

    /** 包名归一化（PEP 503：小写、连续 -_. 变单个 -）。 */
    public static String normalize(String name) {
        return name == null ? "" : name.trim().toLowerCase().replaceAll("[-_.]+", "-");
    }

    /** 从 `requests (>=2.0) ; extra == 'x'` 里取包名。 */
    public static String packageName(String spec) {
        if (spec == null) return "";
        int cut = spec.length();
        for (int i = 0; i < spec.length(); i++) {
            char ch = spec.charAt(i);
            if (ch == ' ' || ch == ';' || ch == '(' || ch == '[' || ch == '<'
                    || ch == '>' || ch == '=' || ch == '!') {
                cut = i;
                break;
            }
        }
        return spec.substring(0, cut);
    }

    public static Set<String> installedNormalized(Context c) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : PyLib.list(c)) {
            int sp = s.indexOf(' ');
            out.add(normalize(sp > 0 ? s.substring(0, sp) : s));
        }
        return out;
    }

    // ---------------- 网络 ----------------

    public static String fetchText(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "ArsNovaAgens");
            c.setRequestProperty("Accept", "text/html");
            if (c.getResponseCode() >= 400) return null;
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 400_000) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static boolean download(String url, File out) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "ArsNovaAgens");
            if (c.getResponseCode() >= 400) return false;
            InputStream in = c.getInputStream();
            FileOutputStream fo = new FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                fo.write(buf, 0, n);
                total += n;
                if (total > 40L * 1024 * 1024) break;
            }
            fo.close();
            in.close();
            return total > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}

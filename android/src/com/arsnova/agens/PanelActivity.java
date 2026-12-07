package com.arsnova.agens;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONArray;

import java.io.File;

/**
 * 插件面板宿主 —— 让插件能画自己的界面。
 *
 * 为什么这么设计：主界面是 214 KB 手写 Java，把它整个改成插件化架构风险极大。
 * 更划算的做法是给插件开一个**宿主**：侧栏长出「插件面板」入口，
 * 点开是一个 WebView，HTML 由插件提供，通过 `DSH` 这个 JS 桥访问 App 的能力。
 *
 * 桥（全部限定在工作区内）：
 *   Agens.listFiles(path)         → JSON 数组
 *   Agens.readFile(path)          → 文本
 *   Agens.writeFile(path, text)   → true/false
 *   Agens.toast(msg)
 *   Agens.close()
 *
 * 面板 HTML 来源两种：
 *   - manifest 里 `ui.panels[i].html` 直接给
 *   - 或 `ui.panels[i].file` 指向插件目录里的 .html
 */
public class PanelActivity extends Activity {

    public static final String EXTRA_TITLE = "title";
    /** 插件声明的能力。没传 = 没声明 = 默认允许（工作区内的读写本来就该允许）。 */
    public static final String EXTRA_CAPS = "caps";

    /** 面板这个插件声明了哪些能力；null = 没声明。 */
    private String[] caps;

    /**
     * 这个 JS 桥能不能做某件事。
     *
     * 以前这里根本不看能力声明 —— 声明了也没用，纯属装饰。
     * 现在的规则：声明了就按声明的来；没声明按默认（允许工作区内读写）。
     */
    private boolean allows(String cap) {
        if (caps == null) return true;
        for (String x : caps) if (cap.equals(x)) return true;
        return false;
    }
    public static final String EXTRA_HTML = "html";
    /** 调试用：从设备上的文件读 HTML（也方便 adb 直接试面板）。 */
    public static final String EXTRA_FILE = "from_file";
    /** 这个面板被允许调用的工具（JSON 数组字符串）。 */
    public static final String EXTRA_ALLOWED = "allowed_tools";

    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        caps = getIntent().getStringArrayExtra(EXTRA_CAPS);
        String html = getIntent().getStringExtra(EXTRA_HTML);
        String fromFile = getIntent().getStringExtra(EXTRA_FILE);
        if (html == null && fromFile != null && !fromFile.isEmpty()) {
            try {
                File f = new File(fromFile);
                byte[] buf = new byte[(int) Math.min(f.length(), 500000)];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int n = in.read(buf);
                in.close();
                html = new String(buf, 0, Math.max(n, 0), "UTF-8");
            } catch (Exception e) {
                html = "<p style='font-family:sans-serif;color:#c00'>读不到 " + fromFile + "：" + e + "</p>";
            }
        }
        if (html == null) html = "<p style='font-family:sans-serif'>这个面板没有内容</p>";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg_base));

        // 顶部一条返回栏，保持和 App 其它页面一致的观感
        android.widget.TextView bar = new android.widget.TextView(this);
        bar.setText("←  " + (title == null ? "插件面板" : title));
        bar.setTextSize(18);
        bar.setPadding(dp(18), dp(16), dp(18), dp(16));
        bar.setTextColor(getColor(R.color.label_primary));
        bar.setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { finish(); }
        });
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Agens");
        web.setWebViewClient(new WebViewClient());
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 给面板用的桥：只能碰工作区。 */
    private class Bridge {

        private File resolve(String rel) {
            File ws = Ws.active(PanelActivity.this);
            File f = new File(ws, rel == null ? "" : rel);
            try {
                String base = ws.getCanonicalPath();
                String path = f.getCanonicalPath();
                if (!path.equals(base) && !path.startsWith(base + "/")) return null;
            } catch (Exception e) {
                return null;
            }
            return f;
        }

        @JavascriptInterface
        public String listFiles(String rel) {
            File f = resolve(rel == null ? "" : rel);
            JSONArray out = new JSONArray();
            if (f == null) return out.toString();
            File[] items = f.listFiles();
            if (items == null) return out.toString();
            java.util.Arrays.sort(items);
            for (File i : items) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("name", i.getName());
                    o.put("dir", i.isDirectory());
                    o.put("size", i.length());
                    out.put(o);
                } catch (Exception ignored) {}
            }
            return out.toString();
        }

        @JavascriptInterface
        public String readFile(String rel) {
            if (!allows("fs.read")) return "";
            File f = resolve(rel);
            if (f == null || !f.isFile()) return "";
            try {
                byte[] buf = new byte[(int) Math.min(f.length(), 200000)];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int n = in.read(buf);
                in.close();
                return n <= 0 ? "" : new String(buf, 0, n, "UTF-8");
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean writeFile(String rel, String text) {
            if (!allows("fs.write")) return false;
            File f = resolve(rel);
            if (f == null) return false;
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                java.io.FileOutputStream os = new java.io.FileOutputStream(f);
                os.write((text == null ? "" : text).getBytes("UTF-8"));
                os.close();
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        /**
         * 插件面板调用工具（只读白名单）。
         *
         * 这不是"插件能调任意工具"——那等于把 agent 的全部能力开给一段 HTML。
         * 现在只放行 bridge.tools 里声明、且确实实现了的只读工具；
         * 写操作仍然只能走 writeFile（限定工作区）。
         */
        @JavascriptInterface
        public String callTool(String name, String argsJson) {
            try {
                JSONObject args = new JSONObject(argsJson == null || argsJson.isEmpty() ? "{}" : argsJson);
                if (!allowedTools().contains(name)) {
                    return "{\"error\":\"这个面板没有调用 " + name + " 的权限\"}";
                }
                if ("fs_list".equals(name)) {
                    return listFiles(args.optString("path", ""));
                }
                if ("fs_read".equals(name)) {
                    String text = readFile(args.optString("path", ""));
                    JSONObject o = new JSONObject();
                    o.put("text", text);
                    return o.toString();
                }
                if ("dev_info".equals(name)) {
                    JSONObject o = new JSONObject();
                    o.put("sdk", android.os.Build.VERSION.SDK_INT);
                    o.put("model", android.os.Build.MODEL);
                    o.put("pkg", getPackageName());
                    return o.toString();
                }
                return "{\"error\":\"未实现\"}";
            } catch (Throwable e) {
                return "{\"error\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}";
            }
        }

        /** 面板被允许调用的工具：来自 manifest 的 bridge.tools，缺省为空。 */
        private java.util.List<String> allowedTools() {
            java.util.List<String> out = new java.util.ArrayList<>();
            try {
                String raw = getIntent().getStringExtra(EXTRA_ALLOWED);
                if (raw == null || raw.isEmpty()) return out;
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i));
            } catch (Throwable ignored) {}
            return out;
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    android.widget.Toast.makeText(PanelActivity.this, msg,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(new Runnable() {
                @Override public void run() { finish(); }
            });
        }
    }
}

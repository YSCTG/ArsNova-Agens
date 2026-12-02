package com.dshnative;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 启动动画（移植自 dsh-startup-screen，桌面端已在用）。
 *
 * 手机版不是"看一遍动画"，而是把动画的前两幕接成**真实动作**：
 *
 *   第一幕「需要访问许可」→ 打开系统的环境授权页（本 App 本来就有这套）
 *   第二幕「身份资料确认」→ 填 API key（真实写入 Keystore 加密存储）
 *   终幕文案            → 「允许 Android 访问」，然后进主界面
 *
 * 实现方式：WebView 全屏播 assets/startup/index.html，
 * 页面里通过 AndroidStartup 这个 JS 桥回调原生。
 * 时序由动画自己控制，原生只负责"打开哪个页面"和"什么时候放行"。
 */
public class StartupActivity extends Activity {

    private WebView web;
    private boolean wentToMain = false;
    private boolean needGrant = false;
    private boolean needKey = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 电脑版是横版版式（左边品牌块、中间大标题、右下 ID），竖屏会挤成一团。
        // 启动动画强制横屏，播完回主界面再恢复竖屏。
        try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE); }
        catch (Throwable ignored) {}

        // 全屏沉浸：启动动画本身就该占满整块屏
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);   // 动画要自动出声
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                // 带上标题和 innerHTML 长度：能区分"加载了别的页面"和"加载了我们这页但脚本没跑"
                v.evaluateJavascript(
                        "(function(){return 'title='+document.title"
                        + "+' len='+document.documentElement.innerHTML.length"
                        + "+' cfg='+(typeof window.__DSH_STARTUP__)"
                        + "+' scripts='+document.scripts.length;})()",
                        new android.webkit.ValueCallback<String>() {
                            @Override public void onReceiveValue(String val) {
                                android.util.Log.i("DSHSTART", "onPageFinished: " + val);
                            }
                        });
            }
            @Override public void onReceivedError(WebView v, int code, String desc, String url) {
                android.util.Log.e("DSHSTART", "加载失败 " + code + " " + desc + " " + url);
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidStartup");

        setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 页面里的 console.error / 未捕获异常都打到 logcat，否则一片黑只能瞎猜
        web.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                android.util.Log.i("DSHSTART", "console[" + m.messageLevel() + "] "
                        + m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                return true;
            }
        });

        java.io.File local = ensureLocalCopy();
        String pageUrl = "file://" + new java.io.File(local, "index.html").getAbsolutePath();
        android.util.Log.i("DSHSTART", "加载 " + pageUrl + "（存在=" + new java.io.File(local, "index.html").isFile() + "）");
        web.loadUrl(pageUrl);

        // 载入 4 秒后探一次 DOM：一眼看出"页面根本没渲染"还是"动画停住了"
        web.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    web.evaluateJavascript(
                            "(function(){"
                            + "var n=document.querySelectorAll('*').length;"
                            + "var lock=document.documentElement.className;"
                            + "var api=!!window.__DSH_STARTUP_API__;"
                            + "return 'nodes='+n+' lock='+lock+' api='+api;"
                            + "})()",
                            new android.webkit.ValueCallback<String>() {
                                @Override public void onReceiveValue(String v) {
                                    android.util.Log.i("DSHSTART", "探针: " + v);
                                }
                            });
                } catch (Throwable ignored) {}
            }
        }, 4000);
    }


    /**
     * 把启动动画资源解到私有目录。
     *
     * 为什么要解：`file:///android_asset/startup/index.html` 在这台设备上直接
     * 报 ERR_FILE_NOT_FOUND（资源确实在 APK 里，是 WebView 的 asset 加载器读不到）。
     * 解到 filesDir 再 loadUrl，路径完全由我们控制，不受厂商 WebView 影响。
     */
    private java.io.File ensureLocalCopy() {
        java.io.File dir = new java.io.File(getFilesDir(), "startup");
        java.io.File mark = new java.io.File(dir, ".ok");
        if (mark.isFile() && new java.io.File(dir, "index.html").isFile()) return dir;
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try {
            java.io.InputStream in = getAssets().open("startup.zip");
            java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in);
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[8192];
            int count = 0;
            while ((e = z.getNextEntry()) != null) {
                java.io.File out = new java.io.File(dir, e.getName());
                java.io.File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
                int k;
                while ((k = z.read(buf)) > 0) fo.write(buf, 0, k);
                fo.close();
                z.closeEntry();
                count++;
            }
            z.close();
            android.util.Log.i("DSHSTART", "已解出 " + count + " 个启动动画文件");
            java.io.FileOutputStream m = new java.io.FileOutputStream(mark);
            m.write("ok".getBytes());
            m.close();
        } catch (Throwable t) {
            android.util.Log.e("DSHSTART", "解压 startup.zip 失败: " + t);
        }
        return dir;
    }


    /** 五项环境授权是否都已经有了；齐了就不弹授权页，让动画完整播。 */
    private boolean envReady() {
        try {
            boolean a11y = UiAgentService.isReady() || Compat.a11yInSettings(this);
            boolean files = Ws.hasAllFiles(this);
            boolean screen = Screen.ready();
            boolean notif = true;
            try {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                notif = nm != null && nm.areNotificationsEnabled();
            } catch (Throwable ignored) {}
            boolean battery = KeepAlive.ignoringBatteryOptimizations(this);
            return a11y && files && screen && notif && battery;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 给网页用的桥。方法名和 splash.js 里的 androidHook 一一对应。 */
    /**
     * 给网页用的桥。动画里的两幕直接调用这里：
     *   envJson()   环境清单（哪些已授权）
     *   openItem(i) 去系统里授权第 i 项
     *   saveKey(k)  保存 API key
     *   hasKey()    是否已有 key
     */
    private class Bridge {
        @JavascriptInterface
        public String envJson() {
            org.json.JSONArray arr = new org.json.JSONArray();
            try {
                arr.put(item("无障碍服务", a11yReady(),
                        "读取界面文字、按文字点击（操作其他 App 的唯一内置路径）"));
                arr.put(item("所有文件访问", Ws.hasAllFiles(StartupActivity.this),
                        "读写共享存储：相册、下载、文档"));
                arr.put(item("电池优化白名单", KeepAlive.ignoringBatteryOptimizations(StartupActivity.this),
                        "锁屏和切后台时任务不被回收"));
                arr.put(item("通知权限", notifReady(),
                        "定时任务和长任务的结果发到通知栏"));
                arr.put(item("截屏授权", Screen.ready(),
                        "让 agent 能看见屏幕（重启 App 后要重新授权）"));
                arr.put(item("应用内安装其他应用", canInstall(),
                        "agent 装自己编译的 APK"));
                arr.put(item("后台弹窗（悬浮窗）", canOverlay(),
                        "后台任务能直接弹确认框"));
            } catch (Throwable ignored) {}
            org.json.JSONObject o = new org.json.JSONObject();
            try { o.put("items", arr); } catch (Throwable ignored) {}
            return o.toString();
        }

        @JavascriptInterface
        public void openItem(int i) {
            runOnUiThread(new Runnable() {
                @Override public void run() { openEnvItem(i); }
            });
        }

        @JavascriptInterface
        public void saveKey(String k) {
            try { Secret.put(Prefs.get(StartupActivity.this), k.trim()); } catch (Throwable ignored) {}
        }

        @JavascriptInterface
        public boolean hasKey() {
            try { return !Secret.get(Prefs.get(StartupActivity.this)).isEmpty(); }
            catch (Throwable t) { return false; }
        }

        @JavascriptInterface
        public void onDone() {
            runOnUiThread(new Runnable() {
                @Override public void run() { enterMain(); }
            });
        }
    }

    private org.json.JSONObject item(String name, boolean ok, String desc) {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            o.put("name", name);
            o.put("ok", ok);
            o.put("desc", desc);
        } catch (Throwable ignored) {}
        return o;
    }

    private boolean a11yReady() {
        try { return UiAgentService.isReady() || Compat.a11yInSettings(this); }
        catch (Throwable t) { return false; }
    }

    private boolean notifReady() {
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) { return true; }
    }

    private boolean canInstall() {
        try {
            return android.os.Build.VERSION.SDK_INT < 26
                    || getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) { return false; }
    }

    private boolean canOverlay() {
        try { return android.provider.Settings.canDrawOverlays(this); }
        catch (Throwable t) { return false; }
    }

    /** 第 i 项 → 打开对应的系统页面（顺序与 envJson 一致）。 */
    private void openEnvItem(int i) {
        try {
            switch (i) {
                case 0: Compat.openAccessibility(this); break;
                case 1: Compat.openAllFiles(this); break;
                case 2: Compat.openBattery(this); break;
                case 3: Compat.openNotifications(this); break;
                case 4: {
                    android.content.Intent it = Screen.consentIntent(this);
                    if (it != null) startActivityForResult(it, Screen.REQ_CONSENT);
                    break;
                }
                case 5:
                    startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + getPackageName())));
                    break;
                case 6:
                    startActivity(new android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + getPackageName())));
                    break;
                default: break;
            }
        } catch (Throwable t) {
            android.util.Log.w("DSHSTART", "打不开第 " + i + " 项: " + t);
        }
    }

    private void askKey() {
        final EditText e = new EditText(this);
        e.setHint("sk-...");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setPadding(dp(16), dp(12), dp(16), dp(12));
        e.setText(Secret.get(Prefs.get(this)));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView hint = new TextView(this);
        hint.setText("填一次就存在 Keystore 加密存储里，之后不用再填。\n"
                + "去 platform.deepseek.com/api_keys 生成。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(0xFF888888);
        hint.setPadding(0, 0, 0, dp(8));
        box.addView(hint);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog d = new AlertDialog.Builder(this, R.style.DshDialog)
                .setTitle("身份资料 · 填写 API Key")
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("保存并继续", null)
                .setNegativeButton("稍后再说", null)
                .create();
        d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override public void onShow(android.content.DialogInterface di) {
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String k = e.getText().toString().trim();
                        if (k.isEmpty()) {
                            android.widget.Toast.makeText(StartupActivity.this, "先粘一个 key",
                                    android.widget.Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Secret.put(Prefs.get(StartupActivity.this), k);
                        d.dismiss();
                        enterMain();
                    }
                });
                d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        d.dismiss();
                        enterMain();
                    }
                });
            }
        });
        d.show();
    }

    /** 进主界面；只进一次（动画可能多次触发 onDone）。 */
    private void enterMain() {
        if (wentToMain) return;
        wentToMain = true;
        try { setRequestedOrientation(
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); } catch (Throwable ignored) {}
        try {
            // 关键：动画已经把引导做完了，置 onboarded 之后 MainActivity 不会再跳环境页
            Prefs.get(this).edit()
                    .putBoolean("onboarded", true)
                    .putBoolean("startup_done", true)
                    .apply();
            startActivity(new Intent(this, MainActivity.class));
        } catch (Throwable ignored) {}
        finish();
    }

    @Override
    public void onBackPressed() {
        // 启动动画不响应返回：否则会退到空白桌面，看起来像崩了
        enterMain();
    }

    @Override
    protected void onDestroy() {
        try {
            if (web != null) {
                web.setVisibility(View.GONE);
                web.destroy();
                web = null;
            }
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

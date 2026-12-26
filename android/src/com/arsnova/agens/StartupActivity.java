package com.arsnova.agens;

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
    private volatile boolean keyDialogOpen = false;
    private volatile boolean animationDone = false;
    private boolean needGrant = false;
    private boolean needKey = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 已经放过一次动画（不管是正常结束还是中途被系统杀掉重建），就不再重放。
        // 这是「回弹回一开始」的终点：宁可少放，不许重放。
        int pid = android.os.Process.myPid();
        int lastPid = Prefs.get(this).getInt("startup_pid", -1);
        if (lastPid != pid) {
            // 新进程 = 新的一轮展示，允许放动画
            Prefs.get(this).edit().putInt("startup_pid", pid)
                    .putBoolean("startup_played", false).apply();
        }
        if (Prefs.get(this).getBoolean("startup_played", false)) {
            android.util.Log.i("ARNSTART", "本进程已放过动画（pid=" + pid + "），直接进主界面");
            enterMain();
            return;
        }
        Prefs.get(this).edit().putBoolean("startup_played", true).apply();

        // 被系统重建（savedInstanceState != null）时不重放动画：
        // 去了一次环境准备页再回来，原本会从黑幕重头放一遍——用户看到的就是
        // 「回到最开始的页面，后面的动画全没了」。这种情况直接进主界面。
        if (savedInstanceState != null) {
            android.util.Log.i("ARNSTART", "被重建，跳过动画直接进主界面");
            enterMain();
            return;
        }

        // 只在这一轮「从没打开过 / 被系统杀掉后重开」时放动画。
        // 从后台回来时主界面还活着，直接回去，不重放。
        if (MainActivity.isAlive()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }

        // 手机竖着拿：动画走竖屏版式（index.html 里有 orientation: portrait 的重排）。
        try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); }
        catch (Throwable ignored) {}

        // 调试入口：--ez showkey true 强制显示配 key 那一屏（不删 key，只为验收界面）
        // 2026-12-27（Low）：调试入口和 MainActivity 的调试入口一样要带外部指令令牌（或设置里开「允许无令牌外部调用」）
        if (getIntent() != null && getIntent().getBooleanExtra("showkey", false)
                && MainActivity.extAllowed(this, getIntent())) {
            android.util.Log.i("ARNSTART", "调试：强制显示配 key 屏");
            askKey();
            return;
        }

        // 全屏沉浸：启动动画本身就该占满整块屏
        // 状态栏透明 + 内容延伸：第一幕纯黑就整屏黑，后面的纸色幕就整屏纸。
        // 之前写死纸色，黑幕那一幕顶部会留一条白。
        // 黑幕阶段整屏黑（含状态栏）；第一幕开始时由桥的 setBar("paper") 转纸色
        // 播动画期间真正全屏：状态栏整个隐藏，黑幕就是整块黑，
        // 不用再跟各家 ROM 的状态栏着色规则较劲。进主界面前恢复。
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(0xFFF4F3F1);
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
        // 2026-12-27（Low）：启动页只需要读同目录的本地资源 —— 关掉跨文件/跨源访问（与隐藏浏览器同一套边界）
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        web.setBackgroundColor(0xFFF4F3F1);
        web.setVerticalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap favicon) {
                // 必须在 splash.js 执行前写入：脚本一跑就快照了配置
                // 启动动画已经完全静音：这里只写设备身份，不再注入任何音频。
                String js = "window.__AN_DEVICE__={identity:" + jsStr(deviceName())
                        + ",identityId:" + jsStr(deviceId()) + "};";
                v.evaluateJavascript(js, null);
            }

            @Override public void onPageFinished(WebView v, String url) {
                // 带上标题和 innerHTML 长度：能区分"加载了别的页面"和"加载了我们这页但脚本没跑"
                v.evaluateJavascript(
                        "(function(){return 'title='+document.title"
                        + "+' len='+document.documentElement.innerHTML.length"
                        + "+' cfg='+(typeof window.__AN_STARTUP__)"
                        + "+' scripts='+document.scripts.length;})()",
                        new android.webkit.ValueCallback<String>() {
                            @Override public void onReceiveValue(String val) {
                                android.util.Log.i("ARNSTART", "onPageFinished: " + val);
                            }
                        });
            }
            @Override public void onReceivedError(WebView v, int code, String desc, String url) {
                android.util.Log.e("ARNSTART", "加载失败 " + code + " " + desc + " " + url);
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidStartup");

        setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 强制放完：边缘内划不再等于"退出动画"
        blockEdgeBackGesture();

        // 页面里的 console.error / 未捕获异常都打到 logcat，否则一片黑只能瞎猜
        web.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                android.util.Log.i("ARNSTART", "console[" + m.messageLevel() + "] "
                        + m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                return true;
            }
        });

        java.io.File local = ensureLocalCopy();
        String pageUrl = "file://" + new java.io.File(local, "index.html").getAbsolutePath();
        android.util.Log.i("ARNSTART", "加载 " + pageUrl + "（存在=" + new java.io.File(local, "index.html").isFile() + "）");
        web.loadUrl(pageUrl);

        // 探一次 DOM：一眼看出"页面根本没渲染"还是"动画停住了"
        probeStartup(4000, 0);
    }

    /**
     * 探针。返回键被拦着，所以"脚本压根没跑起来"必须自己兜底，
     * 否则会永远停在这一屏。
     *
     * 注意不要写成"45/90 秒还没进主界面就放行"那种全局计时：动画本来就会
     * 停在两幕上等用户点按钮（授权页可能开好几分钟），那样的计时会把正常的
     * 等待直接砍掉。判据只认一件事：splash.js 到底有没有执行（__AN_STARTUP_API__）。
     */
    private void probeStartup(long delayMs, final int attempt) {
        web.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    web.evaluateJavascript(
                            "(function(){"
                            + "var n=document.querySelectorAll('*').length;"
                            + "var lock=document.documentElement.className;"
                            + "var api=!!window.__AN_STARTUP_API__;"
                            + "return 'nodes='+n+' lock='+lock+' api='+api;"
                            + "})()",
                            new android.webkit.ValueCallback<String>() {
                                @Override public void onReceiveValue(String v) {
                                    android.util.Log.i("ARNSTART", "探针: " + v);
                                    boolean alive = v != null && v.indexOf("api=true") >= 0;
                                    if (alive) return;
                                    if (attempt < 2) {
                                        // 冷启动慢的机器再给一次机会
                                        probeStartup(4000, attempt + 1);
                                        return;
                                    }
                                    android.util.Log.w("ARNSTART",
                                            "启动脚本没跑起来，返回又被拦着 —— 兜底进主界面: " + v);
                                    if (!wentToMain) enterMain();
                                }
                            });
                } catch (Throwable ignored) {}
            }
        }, delayMs);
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
        // 关键：用 zip 的长度当版本号。只认 .ok 会让后续更新永远进不来（踩过）。
        long stamp = 0;
        try {
            android.content.res.AssetFileDescriptor fd = getAssets().openFd("startup.zip");
            stamp = fd.getLength();
            fd.close();
        } catch (Throwable ignored) {}
        // 只用 zip 长度当版本号会撞车：内容变了但长度一样时，更新永远进不来（踩过）。
        // 加上 versionCode，每次发版都必然刷新。
        int vc = 0;
        try {
            vc = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Throwable ignored) {}
        String want = "v" + vc + "-" + stamp;
        String have = "";
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(mark)));
            have = r.readLine();
            r.close();
        } catch (Throwable ignored) {}
        if (mark.isFile() && new java.io.File(dir, "index.html").isFile() && want.equals(have)) {
            return dir;
        }
        android.util.Log.i("ARNSTART", "重新解压启动资源（" + have + " -> " + want + "）");
        // 整包换内容时必须先清空：上一版解出来的东西（比如已删除的音频素材）
        // 不会被新 zip 覆盖，会一直躺在 files/startup 里。
        wipe(dir);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try {
            java.io.InputStream in = getAssets().open("startup.zip");
            java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in);
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[8192];
            int count = 0;
            while ((e = z.getNextEntry()) != null) {
                if (!Zipx.safe(dir, e.getName())) continue;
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
            android.util.Log.i("ARNSTART", "已解出 " + count + " 个启动动画文件");
            java.io.FileOutputStream m = new java.io.FileOutputStream(mark);
            m.write(want.getBytes());
            m.close();
        } catch (Throwable t) {
            android.util.Log.e("ARNSTART", "解压 startup.zip 失败: " + t);
        }
        return dir;
    }


    /** 递归删除（解压前清空旧资源用）。 */
    private static void wipe(java.io.File f) {
        try {
            if (f == null) return;
            java.io.File[] kids = f.listFiles();
            if (kids != null) {
                for (java.io.File k : kids) wipe(k);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {}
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
        /** 第一幕：用户点了「授予访问权限」→ 打开环境设置。 */
        @JavascriptInterface
        public void onGrant() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        startActivityForResult(new Intent(StartupActivity.this, DossierActivity.class), REQ_ENV);
                    } catch (Throwable t) {
                        android.util.Log.w("ARNSTART", "打不开环境页: " + t);
                    }
                }
            });
        }

        /** 第二幕：用户点了「确认身份」→ 填 API key。 */
        @JavascriptInterface
        public void onIdentity() {
            runOnUiThread(new Runnable() {
                @Override public void run() { askKey(); }
            });
        }

        /** 状态栏跟随当前幕（'black' | 'paper'）。 */
        @JavascriptInterface
        public void setBar(final String mode) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    boolean black = "black".equals(mode);
                    getWindow().setStatusBarColor(black ? 0xFF000000 : 0xFFF4F3F1);
                    getWindow().getDecorView().setSystemUiVisibility(
                            black ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                }
            });
        }

        /** 终幕结束 → 主界面。 */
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
            android.util.Log.w("ARNSTART", "打不开第 " + i + " 项: " + t);
        }
    }




    private static String jsStr(String v) {
        if (v == null) return "''";
        return "'" + v.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** 真实设备名：厂商 + 型号（例如 HUAWEI ADA-AL10U）。 */
    private String deviceName() {
        try {
            String manu = android.os.Build.MANUFACTURER == null ? "" : android.os.Build.MANUFACTURER;
            String model = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
            manu = manu.substring(0, 1).toUpperCase() + manu.substring(1).toLowerCase();
            if (model.toUpperCase().startsWith(manu.toUpperCase())) return model.toUpperCase();
            return (manu + " " + model).toUpperCase();
        } catch (Throwable t) {
            return "ANDROID";
        }
    }

    /**
     * 设备编号。
     *
     * 优先真序列号（多数机型普通 App 拿不到，会抛异常）；
     * 拿不到就用 ANDROID_ID 的前 8 位——它对本机是稳定且唯一的，
     * 又不至于把完整标识摊在启动画面上。
     */
    private String deviceId() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) {
                String sn = android.os.Build.SERIAL;
                if (sn != null && !sn.isEmpty()) return sn.toUpperCase();
            } else {
                String sn = android.os.Build.getSerial();
                if (sn != null && !sn.isEmpty() && !"unknown".equalsIgnoreCase(sn)) {
                    return sn.toUpperCase();
                }
            }
        } catch (Throwable ignored) { /* 没有权限就用下面的 */ }
        try {
            String id = android.provider.Settings.Secure.getString(
                    getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
            if (id != null && id.length() >= 8) return id.substring(0, 8).toUpperCase();
        } catch (Throwable ignored) {}
        return "ANDROID";
    }


    /** 填 key 结束，放行等待中的动画。 */
    private void resumeSplash() {
        try {
            if (web != null) {
                web.evaluateJavascript("window.__anPaused=false;", null);
            }
        } catch (Throwable ignored) {}
    }


    // 音频注入方法已删除：启动动画不出声（素材、base64 注入、WebAudio、TTS 全部移除）。


    // 注意：这里刻意**不**放行动画。
    // onResume 会被键盘、通知栏、分屏、亮屏触发，任何一次都可能让动画在
    // 对话框/授权页背后继续跑——那就是"弹回授权页""自动过"的来源。
    // 放行只由两个明确事件触发：环境页返回（onActivityResult）与填 key 结束。


    private static final int REQ_ENV = 1001;

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ENV) {
            android.util.Log.i("ARNSTART", "环境页返回，放行动画");
            resumeSplash();
        }
    }

    /** 填 API Key。用 App 自己的对话框样式，保持和主界面一致。 */
    /** 填 API Key —— 档案板样式：暖白底、等宽英文副标、细线输入框、橙边确认。 */
    private void askKey() {
        // 首启屏跑在 MainActivity 之前，包还没装载 —— 先装一次，
        // 否则桥是空的，配 key 的界面根本出不来（真·首次安装就会踩到）。
        if (SetupBridge.get() == null) {
            try {
                Kernel.attach(this);
                Pkgs.installAll();
                Pkgs.loadDex(this);
            } catch (Throwable t) {
                android.util.Log.e("ARNSTART", "装包失败：" + t);
            }
        }
        SetupUi impl = SetupBridge.get();
        if (impl == null) {
            android.util.Log.e("ARNSTART", "llm 包没装载，配 key 界面不可用");
            return;
        }
        impl.showKeyScreen(this, new SetupUi.Ctx() {
            @Override public int dp(int v) { return StartupActivity.this.dp(v); }
            @Override public boolean animationDone() { return animationDone; }
            @Override public void onOpen() { keyDialogOpen = true; }
            @Override public void onClose() { keyDialogOpen = false; }
            @Override public void onDone() { enterMain(); }
            @Override public void onResumeSplash() { resumeSplash(); }
        });
    }

    /** 进主界面；只进一次（动画可能多次触发 onDone）。 */
    private void enterMain() {
        // 填 key 的对话框开着时，动画就算播完也不许跳走。
        // 这就是「对话框停留一会就直接进新会话」的根因：动画在背后跑完并调了 onDone。
        if (keyDialogOpen) {
            animationDone = true;
            android.util.Log.i("ARNSTART", "动画已结束，但填 key 对话框还开着，先不跳");
            return;
        }
        android.util.Log.i("ARNSTART", "enterMain 被调用\n" + android.util.Log.getStackTraceString(new Throwable()));
        if (wentToMain) return;
        wentToMain = true;
        try {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        } catch (Throwable ignored) {}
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

    /**
     * 启动动画是强制的：返回键和边缘返回手势都不放行。
     *
     * 之前这里是 enterMain()，所以从屏幕左/右边缘内划一下就把动画划没了
     * （手势导航下边缘内划 = 系统返回 → onBackPressed）。现在只记录、不动作；
     * 出口只有两个：动画自己播完（桥回调 onDone），或终幕之后进主界面。
     */
    @Override
    public void onBackPressed() {
        android.util.Log.i("ARNSTART", "返回被拦截：启动动画必须走完");
    }

    /**
     * 把左右两条边缘排除出系统返回手势区。
     *
     * 只忽略 onBackPressed 不够 —— 手势导航会先播放"窗口缩小"的返回动画，
     * 观感上还是"划走了"。Android Q 起提供 setSystemGestureExclusionRects，
     * 声明这一段不要当返回手势（系统对单边高度有 200dp 上限，够盖住拇指区）。
     */
    private void blockEdgeBackGesture() {
        try {
            final View decor = getWindow().getDecorView();
            decor.post(new Runnable() {
                @Override public void run() {
                    try {
                        int w = decor.getWidth();
                        int h = decor.getHeight();
                        if (w <= 0 || h <= 0) return;
                        int edge = Math.max(dp(8), Math.round(28 * getResources().getDisplayMetrics().density));
                        java.util.List<android.graphics.Rect> rects = new java.util.ArrayList<>();
                        rects.add(new android.graphics.Rect(0, 0, edge, h));        // 左边缘
                        rects.add(new android.graphics.Rect(w - edge, 0, w, h));   // 右边缘
                        decor.setSystemGestureExclusionRects(rects);
                        android.util.Log.i("ARNSTART", "已排除边缘返回手势区 " + edge + "px");
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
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

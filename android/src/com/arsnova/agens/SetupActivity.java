package com.arsnova.agens;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 环境准备（首次启动的闸门）。
 *
 * 四项能力不齐，agent 就只能当聊天机器人用：
 *   无障碍 —— 读界面 / 点按    所有文件访问 —— 读写共享存储
 *   电池白名单 —— 锁屏不被回收   通知 —— 定时任务的结果看得见
 *
 * 默认要求全开。可以「稍后再说」，但主界面会常驻一条提醒，不是偷偷放行。
 */
public class SetupActivity extends Activity {

    private LinearLayout list;
    private TextView progress;
    private TextView primary;
    private static final int REQUIRED = 7;


    /** 从启动动画进来时用档案板配色（暖白底 + 深墨字 + 橙强调），和动画同一套观感。 */
    private boolean dossier = false;
    private android.os.Handler envTicker;
    private String lastEnvSig = "";

    private int col(int resId) {
        if (!dossier) return getColor(resId);
        if (resId == R.color.bg_base) return 0xFFF4F3F1;
        if (resId == R.color.label_primary) return 0xFF1B1B1C;
        if (resId == R.color.label_secondary) return 0xFF5C5C60;
        if (resId == R.color.label_tertiary) return 0xFF9A9A9E;
        if (resId == R.color.brand) return 0xFFE46F24;
        if (resId == R.color.danger) return 0xFFC0392B;
        if (resId == R.color.accent) return 0xFFE46F24;
        if (resId == R.color.brand_fg) return 0xFFFFFFFF;
        return getColor(resId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideSystemBars();   // 和启动动画一致：这一屏（含档案板分支）都不要顶栏
        dossier = (this instanceof DossierActivity)
                || (getIntent() != null && getIntent().getBooleanExtra("dossier", false));
        if (dossier) {
            // 档案板：横屏一屏放完，不滚动
            try { setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); }
            catch (Throwable ignored) {}
            getWindow().setStatusBarColor(0xFFF4F3F1);
            getWindow().setNavigationBarColor(0xFFF4F3F1);
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                getWindow().getDecorView().setSystemUiVisibility(
                        android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
            setContentView(buildDossier());
            return;
        }
        getWindow().setStatusBarColor(col(R.color.bg_base));
        getWindow().setNavigationBarColor(col(R.color.bg_base));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(col(R.color.bg_base));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(22), dp(26), dp(22), dp(10));

        TextView title = new TextView(this);
        title.setText("环境准备");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(col(R.color.label_primary));
        head.addView(title);

        progress = new TextView(this);
        progress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        progress.setTextColor(col(R.color.label_tertiary));
        progress.setPadding(0, dp(6), 0, 0);
        head.addView(progress);

        TextView intro = new TextView(this);
        intro.setText("这几项不开，ArsNova Agens 只能当聊天窗口用——碰不到文件、点不了界面、锁屏就被回收。\n"
                + "每一项都只授予本 App，随时可以在这里或系统设置里收回。");
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        intro.setTextColor(col(R.color.label_secondary));
        intro.setLineSpacing(dp(4), 1f);
        intro.setPadding(0, dp(12), 0, 0);
        head.addView(intro);
        root.addView(head);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(6), 0, dp(10));
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(20), dp(8), dp(20), dp(18));

        primary = new TextView(this);
        primary.setGravity(Gravity.CENTER);
        primary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        primary.setPadding(dp(16), dp(14), dp(16), dp(14));
        primary.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (missing() == 0) { finishSetup(); return; }
                openFirstMissing();
            }
        });
        bottom.addView(primary);

        TextView later = new TextView(this);
        later.setText("稍后再说（主界面会一直提醒）");
        later.setGravity(Gravity.CENTER);
        later.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        later.setTextColor(col(R.color.label_tertiary));
        later.setPadding(0, dp(12), 0, 0);
        later.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishSetup(); }
        });
        bottom.addView(later);
        root.addView(bottom);

        setContentView(root);
        refresh();
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    /** 看"授权"而不是"此刻连没连上"：服务在进程重启后要过一会儿才 onServiceConnected，
     *  拿 isReady() 当门槛会误判成"没开"，把人挡在外面。 */
    private boolean a11y() { return Compat.a11yInSettings(this) || UiAgentService.isReady(); }
    private boolean files() { return Compat.allFilesGranted(this); }
    private boolean battery() { return Compat.batteryIgnored(this); }
    private boolean notif() { return Compat.notificationsOn(this); }

    private int missing() {
        int n = 0;
        if (!a11y()) n++;
        if (!files()) n++;
        if (!battery()) n++;
        if (!notif()) n++;
        if (!Screen.ready()) n++;
        if (!canInstall()) n++;
        if (!canOverlay()) n++;
        return n;
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == Screen.REQ_CONSENT) {
            String err = Screen.start(this, res, data);
            toast(err == null ? "截屏已授权" : err);
            refresh();
        }
    }


    /** 档案板版式：横屏、两列、一屏放完。 */
    private android.view.View buildDossier() {
        java.util.List<DossierSetup.Item> items = new java.util.ArrayList<>();
        items.add(new DossierSetup.Item("无障碍服务", "ACCESSIBILITY",
                "读取界面文字、按文字点击（操作其他 App 的唯一内置路径）",
                UiAgentService.isReady() || Compat.a11yInSettings(this), EnvSetup.A11Y));
        items.add(new DossierSetup.Item("所有文件访问", "ALL FILES",
                "读写共享存储：相册、下载、文档",
                Ws.hasAllFiles(this), EnvSetup.FILES));
        items.add(new DossierSetup.Item("电池优化白名单", "BATTERY EXEMPT",
                "锁屏和切后台时任务不被回收",
                KeepAlive.ignoringBatteryOptimizations(this), EnvSetup.BATTERY));
        boolean notif;
        try {
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            notif = nm != null && nm.areNotificationsEnabled();
        } catch (Throwable t) { notif = true; }
        items.add(new DossierSetup.Item("通知权限", "NOTIFICATIONS",
                "定时任务和长任务的结果发到通知栏", notif, EnvSetup.NOTIF));
        items.add(new DossierSetup.Item("截屏授权", "SCREEN CAPTURE",
                "让 agent 看见屏幕（App 重启后需重新授权）",
                Screen.ready(), EnvSetup.SCREEN));
        boolean inst;
        try {
            inst = android.os.Build.VERSION.SDK_INT < 26
                    || getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) { inst = false; }
        items.add(new DossierSetup.Item("应用内安装其他应用", "INSTALL APK",
                "agent 装自己编译的 APK", inst, EnvSetup.INSTALL));
        boolean overlay;
        try { overlay = android.provider.Settings.canDrawOverlays(this); }
        catch (Throwable t) { overlay = false; }
        items.add(new DossierSetup.Item("后台弹窗（悬浮窗）", "OVERLAY",
                "后台任务能直接弹确认框", overlay, EnvSetup.OVERLAY));
        items.add(new DossierSetup.Item("读取已安装应用目录", "APP LIST",
                "能看到本机装了哪些应用",
                EnvSetup.canListApps(this), EnvSetup.APPS));

        return DossierSetup.build(this, items, new boolean[0], null, new Runnable() {
            @Override public void run() { finish(); }
        });
    }

    /** 无障碍等开关是系统设置，改完回来未必触发 onResume（分屏、悬浮窗都可能不触发），
        所以这里按固定节奏轮询；只有状态真的变了才重建界面，不闪。 */
    private void startEnvTicker() {
        if (!dossier) return;
        stopEnvTicker();
        envTicker = new android.os.Handler(android.os.Looper.getMainLooper());
        envTicker.postDelayed(new Runnable() {
            @Override public void run() {
                String sig = envSignature();
                if (!sig.equals(lastEnvSig)) {
                    lastEnvSig = sig;
                    setContentView(buildDossier());
                }
                if (envTicker != null) envTicker.postDelayed(this, 900);
            }
        }, 900);
    }

    private void stopEnvTicker() {
        if (envTicker != null) {
            envTicker.removeCallbacksAndMessages(null);
            envTicker = null;
        }
    }

    private String envSignature() {
        try {
            return (UiAgentService.isReady() || Compat.a11yInSettings(this)) + "|"
                    + Ws.hasAllFiles(this) + "|"
                    + KeepAlive.ignoringBatteryOptimizations(this) + "|"
                    + android.provider.Settings.canDrawOverlays(this) + "|"
                    + EnvSetup.canListApps(this) + "|"
                    + (getPackageManager().canRequestPackageInstalls()) + "|"
                    + Screen.ready();
        } catch (Throwable t) {
            return "err";
        }
    }

    /** 全屏沉浸：隐藏状态栏（与启动动画的观感统一）。 */
    private void hideSystemBars() {
        try {
            android.view.Window w = getWindow();
            w.setFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController c = w.getInsetsController();
                if (c != null) {
                    c.hide(android.view.WindowInsets.Type.statusBars());
                }
            } else {
                w.getDecorView().setSystemUiVisibility(
                        android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (dossier) {
            setContentView(buildDossier());
            lastEnvSig = envSignature();
            startEnvTicker();
            return;
        }
        refresh();
    }

    private void refresh() {
        if (dossier) return;   // 档案板没有旧版控件，重新 build 即可
        int left = missing();
        progress.setText((REQUIRED - left) + " / " + REQUIRED + " 已完成");

        if (left == 0) {
            primary.setText("开始使用");
            primary.setBackgroundResource(R.drawable.bg_send);
            primary.setTextColor(col(R.color.brand_fg));
            primary.setAlpha(1f);
        } else {
            primary.setText("还差 " + left + " 项 · 点这里去开");
            primary.setBackgroundResource(R.drawable.bg_ghost);
            primary.setTextColor(col(R.color.label_tertiary));
            primary.setAlpha(1f);
        }

        list.removeAllViews();
        item("无障碍服务", "让 ArsNova Agens 读取界面文字、按文字点击。",
                "这是无 root 手机上操作其他应用的唯一内置路径。\n"
                        + "华为会要求「按住音量上+下键 2 秒」确认，那是系统防诈骗弹窗，不是我们加的。",
                a11y(), new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openAccessibility(SetupActivity.this); }
                }, "去开启");
        item("所有文件访问", "读写共享存储：相册、下载、文档。",
                "不开的话只能读写 App 自己的私有目录。",
                files(), new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openAllFiles(SetupActivity.this); }
                }, "去开启");
        item("电池优化白名单", "锁屏后任务不被系统回收。",
                "定时任务和长任务要靠它活下来。",
                battery(), new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openBattery(SetupActivity.this); }
                }, "去设置");
        item("截屏授权", "让 agent 能看见屏幕（截图后作为图片发给模型）。",
                "一次性授权；App 重启后需要再点一次（Android 的规矩）。",
                Screen.ready(), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        android.content.Intent i = Screen.consentIntent(SetupActivity.this);
                        if (i == null) { toast("这台设备不支持截屏授权"); return; }
                        try { startActivityForResult(i, Screen.REQ_CONSENT); }
                        catch (Exception e) { toast("打不开授权页：" + e.getMessage()); }
                    }
                }, Screen.ready() ? "已授权" : "去授权");
        item("通知权限", "定时任务跑完的结果发到通知栏。",
                "不开的话任务照跑，但你看不到结果。",
                notif(), new View.OnClickListener() {
                    @Override public void onClick(View v) { Compat.openNotifications(SetupActivity.this); }
                }, "去开启");

        // 华为把这两个特殊权限藏在「应用信息 → 其他权限」里，
        // 不开的话 agent 装不了 APK、后台也没法直接弹东西给你。
        item("应用内安装其他应用", "让 agent 自己装它编译出来的 APK。",
                "不开的话每次装包都要你手动点安装。",
                canInstall(), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent i = new android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) { toast("打不开设置页：" + e.getMessage()); }
                    }
                }, canInstall() ? "已允许" : "去允许");

        item("后台弹窗（悬浮窗）", "后台任务需要提示你时直接弹出来。",
                "不开的话后台只能发通知，弹不出确认框。",
                canOverlay(), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent i = new android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) { toast("打不开设置页：" + e.getMessage()); }
                    }
                }, canOverlay() ? "已允许" : "去允许");
    }

    /** 能否安装未知来源应用。 */
    private boolean canInstall() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                return getPackageManager().canRequestPackageInstalls();
            }
            return true;
        } catch (Throwable t) { return false; }
    }

    /** 能否悬浮窗/后台弹窗。 */
    private boolean canOverlay() {
        try {
            return android.provider.Settings.canDrawOverlays(this);
        } catch (Throwable t) { return false; }
    }

    private void item(String title, String sub, String why, boolean ok,
                      View.OnClickListener onGo, String goText) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        if (dossier) {
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
            gd.setColor(0xFFF4F3F1);
            gd.setCornerRadius(dp(2));
            gd.setStroke(dp(1), 0x1A000000);
            card.setBackground(gd);
        } else {
            card.setBackgroundResource(R.drawable.bg_card);
        }
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        lp.bottomMargin = dp(10);
        list.addView(card, lp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText((ok ? "✓  " : "✗  ") + title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTextColor(col(ok ? R.color.label_primary : R.color.danger));
        texts.addView(t);

        TextView s = new TextView(this);
        s.setText(sub + "\n" + why);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        s.setTextColor(col(R.color.label_tertiary));
        s.setLineSpacing(dp(3), 1f);
        s.setPadding(0, dp(4), 0, 0);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!ok) {
            TextView go = new TextView(this);
            go.setText(goText);
            go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            go.setTextColor(col(R.color.accent));
            go.setPadding(dp(10), dp(10), 0, dp(10));
            go.setOnClickListener(onGo);
            row.addView(go);
        }
        card.addView(row);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 一次只引导一项：开完回来 onResume 会刷新，再点就是下一项。 */
    private void openFirstMissing() {
        if (!a11y()) { Compat.openAccessibility(this); return; }
        if (!files()) { Compat.openAllFiles(this); return; }
        if (!battery()) { Compat.openBattery(this); return; }
        if (!notif()) { Compat.openNotifications(this); return; }
        if (!Screen.ready()) {
            android.content.Intent i = Screen.consentIntent(this);
            if (i == null) { toast("这台设备不支持截屏授权"); return; }
            try { startActivityForResult(i, Screen.REQ_CONSENT); }
            catch (Exception e) { toast("打不开授权页：" + e.getMessage()); }
        }
    }

    private void finishSetup() {
        SharedPreferences p = getSharedPreferences("arsnova", MODE_PRIVATE);
        p.edit().putBoolean("onboarded", true).apply();
        startActivity(new android.content.Intent(this, MainActivity.class));
        finish();
    }
}

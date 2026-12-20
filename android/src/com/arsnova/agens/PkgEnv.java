package com.arsnova.agens;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;

/**
 * 包：环境。
 *
 * 设置页「环境」整节以前写死在 SettingsActivity 里（约 140 行）。
 * 现在它是这个包贡献的一个小节：包的 fill() 里只描述"有哪些行、什么状态、点了干什么"，
 * 长什么样仍由宿主按 Rows 契约渲染。
 *
 * 这个包没有工具、没有服务，只贡献界面——所以不设 label，不会出现在「插件」列表里。
 */
public final class PkgEnv {

    private PkgEnv() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("env", "环境与权限");
        p.version = "1.0";
        p.sections.add(new EnvSection());
        Kernel.register(p);
    }

    static final class EnvSection implements Kernel.SettingsSection {
        public String id() { return "env"; }
        public String title() { return "环境"; }
        public int order() { return 40; }

        public void fill(final Context c, LinearLayout card, final Kernel.Rows r) {
            final SettingsActivity a = (SettingsActivity) c;

            r.status("无障碍服务",
                    UiAgentService.isReady() ? "已连接"
                            : "未连接：音量键坏了就用 adb（点这里看命令）",
                    UiAgentService.isReady(), new View.OnClickListener() {
                        @Override public void onClick(View v) { a.helpA11y(); }
                    });

            r.status("所有文件访问",
                    Compat.allFilesGranted(c) ? "已授权" : "只能读写 App 自己的工作区",
                    Compat.allFilesGranted(c), new View.OnClickListener() {
                        @Override public void onClick(View v) { Compat.openAllFiles(c); }
                    });

            r.status("电池优化白名单",
                    (Compat.batteryIgnored(c) ? "已白名单" : "锁屏久了可能被回收")
                            + " · 华为/小米还需允许「自启动」「后台运行」",
                    Compat.batteryIgnored(c), new View.OnClickListener() {
                        @Override public void onClick(View v) { Compat.openBattery(c); }
                    });

            r.status("通知权限",
                    Compat.notificationsOn(c) ? "可以发通知" : "未开启",
                    Compat.notificationsOn(c), new View.OnClickListener() {
                        @Override public void onClick(View v) { Compat.openNotifications(c); }
                    });

            boolean canApps = EnvSetup.canListApps(c);
            r.status("读取已安装应用目录",
                    canApps ? ("已可读取（" + EnvSetup.visibleApps(c) + " 个应用）")
                            : "系统限制，只能看到少数应用",
                    canApps, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            try {
                                ((Activity) c).startActivity(EnvSetup.intentFor(c, EnvSetup.APPS));
                            } catch (Exception e) { a.toastPub("打不开应用详情：" + e.getMessage()); }
                        }
                    });

            r.status("截屏授权",
                    Screen.ready() ? "已授权（重启 App 后要重新授权）" : "未授权：agent 不能看屏幕",
                    Screen.ready(), new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            android.content.Intent i = Screen.consentIntent(c);
                            if (i == null) { a.toastPub("这台设备不支持"); return; }
                            try { ((Activity) c).startActivityForResult(i, Screen.REQ_CONSENT); }
                            catch (Exception e) { a.toastPub("打不开授权页：" + e.getMessage()); }
                        }
                    });

            boolean canQuery = true;
            try {
                canQuery = c.getPackageManager().queryIntentActivities(
                        new android.content.Intent(android.content.Intent.ACTION_MAIN)
                                .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0).size() > 3;
            } catch (Throwable ignored) {}
            r.status("读取已安装应用列表",
                    canQuery ? "可以列出所有应用" : "只能看到很少几个：需要 QUERY_ALL_PACKAGES",
                    canQuery, null);

            boolean canInst = false;
            try {
                canInst = android.os.Build.VERSION.SDK_INT < 26
                        || c.getPackageManager().canRequestPackageInstalls();
            } catch (Throwable ignored) {}
            r.status("应用内安装其他应用",
                    canInst ? "已允许" : "未允许：agent 装不了自己编译的 APK",
                    canInst, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            try {
                                ((Activity) c).startActivity(new android.content.Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + c.getPackageName())));
                            } catch (Exception e) { a.toastPub("打不开设置页：" + e.getMessage()); }
                        }
                    });

            boolean canOver = false;
            try { canOver = Settings.canDrawOverlays(c); } catch (Throwable ignored) {}
            r.status("后台弹窗（悬浮窗）",
                    canOver ? "已允许" : "未允许：后台只能发通知，弹不出确认框",
                    canOver, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            try {
                                ((Activity) c).startActivity(new android.content.Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + c.getPackageName())));
                            } catch (Exception e) { a.toastPub("打不开设置页：" + e.getMessage()); }
                        }
                    });

            r.divider();
            r.divider();
            final String token = MainActivity.extToken(c);
            r.row("外部指令令牌",
                    "adb / 其他 App 投递 prompt 时必须带这个：" + token + "（点复制）",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            String t = MainActivity.extToken(c);
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    c.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("token", t));
                            }
                            a.toastPub("令牌已复制");
                        }
                    });

            final boolean extOpen = Prefs.get(c).getBoolean("ext_prompt_open", false);
            r.status("外部指令需要令牌",
                    extOpen ? "已关闭校验：任何 App 都能驱动 agent（不安全）"
                            : "已开启校验：无令牌的外部指令会被拒绝",
                    !extOpen, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            boolean now = Prefs.get(c).getBoolean("ext_prompt_open", false);
                            Prefs.get(c).edit().putBoolean("ext_prompt_open", !now).apply();
                            a.toastPub(now ? "已开启令牌校验" : "已关闭令牌校验（自动化用，注意风险）");
                            a.rebuildUi();
                        }
                    });

            r.row("诊断信息（最近调用/失败）",
                    "看最近 30 条工具调用记录，排查\"为什么没生效\"",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { a.showDiagPub(); }
                    });

            r.row("导出数据（换包名/换机用）",
                    "把会话、插件和非敏感偏好写到工作区的 .migrate 目录（不含 API key / 令牌 / API 地址）",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            a.toastPub(Migrate.export(c));
                        }
                    });

            r.row("Android shell（adb）", AdbCli.status(c),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { a.adbDialogPub(); }
                    });

            r.row("自启动 / 后台管理", "各家 ROM 不一样，点开自己确认",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { Compat.openAutostart(c); }
                    });
        }
    }
}

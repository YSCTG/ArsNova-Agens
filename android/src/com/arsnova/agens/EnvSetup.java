package com.arsnova.agens;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

/**
 * 授权项的跳转表。
 *
 * 7 个动作各自对应一个系统页面。单独拎出来是因为「档案板」版式与旧版
 * 环境页都要用同一套跳转，放在任何一边都会让另一边依赖 UI。
 */
public final class EnvSetup {

    public static final int A11Y = 0;
    public static final int FILES = 1;
    public static final int BATTERY = 2;
    public static final int NOTIF = 3;
    public static final int SCREEN = 4;
    public static final int INSTALL = 5;
    public static final int OVERLAY = 6;
    public static final int APPS = 7;

    /** 能看到的已安装应用数量。加 QUERY_ALL_PACKAGES 之前这个数字只有个位数。 */
    public static int visibleApps(Context c) {
        try {
            return c.getPackageManager().getInstalledPackages(0).size();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 目录读得到没有：20 个包是个宽松阈值，正常手机装几百个 app。 */
    public static boolean canListApps(Context c) {
        return visibleApps(c) >= 20;
    }

    private EnvSetup() {}

    public static Intent intentFor(Context c, int action) {
        Intent i;
        switch (action) {
            case APPS:
                // 这个权限是安装时授予的，没有可申请的页面；跳到应用详情让用户核对
                return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + c.getPackageName()));
            case A11Y:
                return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            case FILES:
                return new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + c.getPackageName()));
            case BATTERY:
                i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + c.getPackageName()));
                return i;
            case NOTIF:
                return new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
            case SCREEN:
                Intent consent = Screen.consentIntent(c);
                return consent != null ? consent
                        : new Intent(Settings.ACTION_SETTINGS);
            case INSTALL:
                return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + c.getPackageName()));
            case OVERLAY:
                return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + c.getPackageName()));
            default:
                return new Intent(Settings.ACTION_SETTINGS);
        }
    }
}

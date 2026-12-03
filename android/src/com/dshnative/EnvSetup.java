package com.dshnative;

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
final class EnvSetup {

    static final int A11Y = 0;
    static final int FILES = 1;
    static final int BATTERY = 2;
    static final int NOTIF = 3;
    static final int SCREEN = 4;
    static final int INSTALL = 5;
    static final int OVERLAY = 6;

    private EnvSetup() {}

    static Intent intentFor(Context c, int action) {
        Intent i;
        switch (action) {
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

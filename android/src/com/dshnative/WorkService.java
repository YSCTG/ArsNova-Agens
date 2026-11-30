package com.dshnative;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 「正在干活」前台服务 —— 弥补"安卓版长任务会被系统挂起"这条差距。
 *
 * 为什么需要：App 退到后台后，Android 会冻结进程，正在跑的 agent 轮次就断了。
 * 前台服务（带一条常驻通知）是系统允许的合法做法：进程优先级提高，不会被回收。
 *
 * 用引用计数：多个任务同时跑时，最后一个结束才停服务。
 */
public final class WorkService extends Service {

    /**
     * 持锁：锁屏后系统会把 CPU 和 WiFi 降频/挂起，流式请求就会被掐成
     * "Software caused connection abort"。前台服务只保证进程不被杀，
     * **不保证网络和 CPU 继续跑**——所以这里显式持两把锁。
     */
    private android.os.PowerManager.WakeLock wake;
    private android.net.wifi.WifiManager.WifiLock wifi;


    private static final String CHANNEL = "dsh_work";
    private static final int NOTIF_ID = 41;

    private static int refs = 0;

    public static synchronized void begin(Context c) {
        refs++;
        Intent i = new Intent(c, WorkService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
            android.util.Log.i("DSHWork", "begin refs=" + refs);
        } catch (Throwable t) {
            // 不复用吞异常：至少留一条日志，否则查不出为什么服务没起来
            android.util.Log.w("DSHWork", "begin 失败: " + t);
        }
    }

    public static synchronized void end(Context c) {
        refs = Math.max(0, refs - 1);
        if (refs == 0) {
            try {
                c.stopService(new Intent(c, WorkService.class));
            } catch (Throwable ignored) {}
        }
    }

    public static synchronized int running() {
        return refs;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "运行中", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        acquireLocks();
        b.setContentTitle("DSH 正在工作")
                .setContentText("任务跑完会自动消失")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(true);
        try {
            startForeground(NOTIF_ID, b.build());
            android.util.Log.i("DSHWork", "startForeground ok");
        } catch (Throwable t) {
            android.util.Log.w("DSHWork", "startForeground 失败: " + t);
        }
    }

    private void acquireLocks() {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "dsh:run");
                wake.setReferenceCounted(false);
                wake.acquire(30 * 60 * 1000L);      // 上限 30 分钟，防忘记释放
            }
        } catch (Throwable t) {
            android.util.Log.w("DSHWork", "wake lock 失败: " + t);
        }
        try {
            android.net.wifi.WifiManager wm =
                    (android.net.wifi.WifiManager) getApplicationContext()
                            .getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                wifi = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "dsh:net");
                wifi.setReferenceCounted(false);
                wifi.acquire();
            }
        } catch (Throwable t) {
            android.util.Log.w("DSHWork", "wifi lock 失败: " + t);
        }
        android.util.Log.i("DSHWork", "已持锁（CPU + WiFi）");
    }

    private void releaseLocks() {
        try {
            if (wake != null && wake.isHeld()) wake.release();
        } catch (Throwable ignored) {}
        try {
            if (wifi != null && wifi.isHeld()) wifi.release();
        } catch (Throwable ignored) {}
        wake = null;
        wifi = null;
        android.util.Log.i("DSHWork", "已释放锁");
    }

    @Override
    public void onDestroy() {
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

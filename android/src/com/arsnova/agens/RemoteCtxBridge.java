package com.arsnova.agens;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 主进程这一侧的 IPC：把"取工具清单"和"调一个工具"发到 `:plugin` 进程，等它回话。
 *
 * 同步等待是刻意的：工具调用本来就是同步语义，agent 那侧拿不到结果没法继续。
 * 超时保护在 20 秒——插件卡死不能把整个对话拖住。
 */
public final class RemoteCtxBridge {

    private RemoteCtxBridge() {}

    /** 取托管包的工具清单（JSON 数组字符串）；失败返回 null。 */
    public static String list(Context c, String dexName, String cls) {
        Bundle out = send(c, PluginHostService.MSG_PKG_LIST, dexName, cls, null, null, null);
        return out == null ? null : out.getString(PluginHostService.K_LIST);
    }

    /** 调一个托管工具；失败返回 null。sid = 发起调用的会话 id（透传给插件包的 ctx.sessionId()）。 */
    public static String call(Context c, String dexName, String cls, String tool, String argsJson, String sid) {
        Bundle out = send(c, PluginHostService.MSG_PKG_CALL, dexName, cls, tool, argsJson, sid);
        if (out == null) return null;
        String err = out.getString(PluginHostService.K_ERR);
        if (err != null) return "错误（独立进程）：" + err;
        return out.getString(PluginHostService.K_RESULT);
    }

    private static Bundle send(Context c, int what, String dexName, String cls,
                               String tool, String argsJson, String sid) {
        final CountDownLatch done = new CountDownLatch(1);
        final Bundle[] box = new Bundle[1];
        final Intent it = new Intent(c, PluginHostService.class);
        final Context app = c.getApplicationContext();
        final ServiceConnection[] holder = new ServiceConnection[1];
        final ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                HostedPkg.trace("bind 成功");
                Messenger svc = new Messenger(binder);
                // 回调必须挂在主线程的 Looper 上：调用方是后台线程（没有 Looper），
                // 直接 new Handler() 会抛"不在 Looper 线程"。
                Messenger reply = new Messenger(new Handler(android.os.Looper.getMainLooper(),
                        new Handler.Callback() {
                    @Override public boolean handleMessage(Message msg) {
                        HostedPkg.trace("收到回包 what=" + msg.what);
                        box[0] = msg.getData();
                        try { if (holder[0] != null) app.unbindService(holder[0]); } catch (Throwable ignored) {}
                        done.countDown();
                        return true;
                    }
                }));
                Bundle data = new Bundle();
                data.putString(PluginHostService.K_DEX, dexName);
                data.putString(PluginHostService.K_CLASS, cls);
                if (tool != null) data.putString(PluginHostService.K_TOOL, tool);
                if (argsJson != null) data.putString(PluginHostService.K_ARGS, argsJson);
                if (sid != null && !sid.isEmpty()) data.putString(PluginHostService.K_SID, sid);
                Message m = Message.obtain(null, what);
                m.setData(data);
                m.replyTo = reply;
                try {
                    svc.send(m);
                } catch (RemoteException e) {
                    done.countDown();
                }
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                HostedPkg.trace("服务断开");
                done.countDown();
            }
        };
        holder[0] = conn;
        try {
            app.bindService(it, conn, Context.BIND_AUTO_CREATE);
            if (!done.await(20, TimeUnit.SECONDS)) {
                try { if (holder[0] != null) app.unbindService(holder[0]); } catch (Throwable ignored) {}
                HostedPkg.trace("IPC 超时 " + dexName);
                return null;
            }
        } catch (Throwable e) {
            HostedPkg.trace("IPC 抛异常：" + e);
            return null;
        }
        return box[0];
    }
}

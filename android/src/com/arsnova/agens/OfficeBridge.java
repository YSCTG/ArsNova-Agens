package com.arsnova.agens;

import android.content.Context;

/**
 * 文档引擎的桥。
 *
 * 实现（OfficeImpl + 三个 Rich 写手，约 3800 行）在 office 包里，
 * 宿主只留这个门面 —— 和 LlmBridge / DshBridge 同一个模式：
 * 包看得见宿主，宿主看不见包里的类，所以必须经由接口。
 */
public final class OfficeBridge {

    public interface Impl {
        String write(Context c, String format, String path, String specJson);
    }

    private static volatile Impl impl;

    private OfficeBridge() {}

    public static void set(Impl i) { impl = i; }
    public static Impl get() { return impl; }
    public static boolean ready() { return impl != null; }

    public static String write(Context c, String format, String path, String specJson) {
        Impl i = impl;
        if (i == null) return "错误：office 包还没装上";
        return i.write(c, format, path, specJson);
    }
}

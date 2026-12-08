package com.arsnova.agens;

import android.content.Context;
import java.util.List;

/**
 * 端上自检的桥。
 *
 * 自检（SelfCheck + Tests，约 1800 行）是开发工具，已经搬进 dev 包。
 * 宿主那边只剩一个"跑一次"的入口，所以用这个接口接上 —— 和别的桥一个套路。
 */
public final class SelfCheckBridge {

    public interface Impl {
        String report(Context c);
        List<?> run(Context c);
    }

    private static volatile Impl impl;

    private SelfCheckBridge() {}

    public static void set(Impl i) { impl = i; }
    public static Impl get() { return impl; }
    public static boolean ready() { return impl != null; }

    public static String report(Context c) {
        Impl i = impl;
        return i == null ? "dev 包还没装载，自检不可用" : i.report(c);
    }
}

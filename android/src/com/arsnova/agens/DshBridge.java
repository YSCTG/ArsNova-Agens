package com.arsnova.agens;

import android.content.Context;

import java.io.File;

/**
 * DSH 安装能力的宿主侧把手。
 *
 * 每个 dex 包都有自己的一层 DexClassLoader（兄弟关系，互相看不见），
 * 所以「生态全兼容」包没法直接调「DSH 插件」包的安装代码 —— 走这个静态桥。
 * dsh 包装载时把实现挂上来；没挂上就说明那个包没装载。
 */
public final class DshBridge {

    /** 安装/卸载一个 Cordis 插件的两个动作；null = 能力包没装载。 */
    public interface Installer {
        String install(Context c, File dir);
        String remove(Context c, String id);
        /** 有没有 postinstall 脚本（只有装过才可能知道）。 */
        boolean hasPostinstall(Context c, String id);
        /** 跑一次 postinstall（同意之后才调）。 */
        String postinstall(Context c, String id);
    }

    private static volatile Installer IMPL;

    private DshBridge() {}

    public static void set(Installer i) { IMPL = i; }

    public static boolean ready() { return IMPL != null; }

    public static String install(Context c, File dir) {
        Installer i = IMPL;
        return i == null ? null : i.install(c, dir);
    }

    public static String remove(Context c, String id) {
        Installer i = IMPL;
        return i == null ? null : i.remove(c, id);
    }

    public static boolean hasPostinstall(Context c, String id) {
        Installer i = IMPL;
        return i != null && i.hasPostinstall(c, id);
    }

    public static String postinstall(Context c, String id) {
        Installer i = IMPL;
        return i == null ? null : i.postinstall(c, id);
    }
}

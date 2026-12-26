package com.arsnova.agens;

/**
 * 与 Android 无关的纯策略函数：工具动作 → 能力名、adb 路径 / 包名 / 组件名白名单。
 *
 * 抽出来是为了让 PolicyVsTest 能在纯 JVM 里直接断言（H-1：adb action=install 曾经用
 * shell 字符串拼路径可注入，且 install / import_key 仍挂在 AUTO 的 shell 能力上）。
 * 这里不放任何状态、不碰 Context。
 */
public final class ToolPolicy {

    private ToolPolicy() {}

    /**
     * 设备内 adb 工具各动作对应的能力：
     *   shell / import_key —— adb.shell（三档 CONFIRM + 后台硬拒）
     *   install            —— pkg.install（CONFIRM + 后台硬拒）
     *   uninstall          —— pkg.uninstall（CONFIRM + 后台硬拒）
     *   其余（status / connect / pair）—— shell（只建通道，不执行任意命令）
     */
    public static String adbCapability(String action) {
        String a = action == null ? "" : action.trim();
        if ("shell".equals(a) || "import_key".equals(a)) return "adb.shell";
        if ("install".equals(a)) return "pkg.install";
        if ("uninstall".equals(a)) return "pkg.uninstall";
        return "shell";
    }

    /**
     * apk 路径：必须是以 / 开头的绝对路径；拒绝控制字符与 shell 元字符（引号、$、反引号、;、|、&、&lt;、&gt;、反斜杠）。
     * 拷贝已经改成 argv 形式的 adb push（不经过 shell），这里是第二道锁：
     * 哪天有人把 install 改回拼接 shell 字符串，这些字符也会先被拦下（H-1）。
     */
    public static boolean safeAdbPath(String path) {
        if (path == null) return false;
        String p = path.trim();
        if (p.isEmpty() || p.charAt(0) != '/') return false;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            if (ch < 0x20 || ch == 0x7f) return false;
            if ("\"'`$;|&<>\\".indexOf(ch) >= 0) return false;
        }
        return true;
    }

    /** 安卓包名：com.example.app（至少两段，每段字母开头，只含字母数字下划线）。 */
    public static boolean safePackage(String pkg) {
        return pkg != null && pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    }

    /** 组件全名（包名 + 入口类）：允许内部类的 $。 */
    public static boolean safeComponent(String name) {
        return name != null && name.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_$]+)+");
    }
}

package com.arsnova.agens;

/**
 * 迁移（.migrate）的偏好白名单与同意键判定 —— 纯函数，不依赖 Android（PolicyVsTest 直接断言）。
 *
 * 2026-12-26（安全 Medium）：.migrate 在共享存储里，别的 App / 文件管理器都能改写。
 * 以前 prefs.json 走黑名单（isSensitiveKey），漏掉了 exec_ok_*（.anp 脚本同意哈希）、mode、
 * plug_on_* / plugin_on_* / plugin_cfg_* / uiplug_key_* / market_ok_* —— 伪造一份 .migrate
 * 再让用户点「导入」，就能预授权 .anp 钩子并切到 ArsNova Mode 以 sh -c 执行命令。
 * 现在改成白名单 + 迁移后重置同意：
 *   · 只导入 / 导出明确无害的体验键（importableKey）；
 *   · 迁移后清掉同意 / 信任键（consentKey），导入的插件默认停用、强制 lab 作用域。
 */
public final class MigratePolicy {

    private MigratePolicy() {}

    /** 可随迁移导入 / 导出的偏好：只列明确无害的体验键。凭据、地址、模式、开关、同意记录一律不在内。 */
    public static boolean importableKey(String k) {
        if (k == null) return false;
        switch (k) {
            case "reasoning_effort":
            case "max_turns":
            case "jury_models":
                return true;
            default:
                return false;
        }
    }

    /**
     * 白名单键的值清洗（自审：伪造的 JSON 可以写错类型 —— reasoning_effort=1 会让启动时
     * SharedPreferences.getString 抛 ClassCastException 崩溃循环；max_turns 过大能废掉轮次上限）。
     * 只返回明确安全的类型与取值；返回 null 表示丢弃该键。
     */
    public static Object sanitizeValue(String k, Object v) {
        if (k == null || v == null) return null;
        switch (k) {
            case "reasoning_effort":
                if (v instanceof String) {
                    String s = ((String) v).trim().toLowerCase(java.util.Locale.US);
                    for (String ok : new String[]{"none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra"}) {
                        if (ok.equals(s)) return ok;
                    }
                }
                return null;
            case "max_turns":
                if (v instanceof Integer || v instanceof Long) {
                    long n = ((Number) v).longValue();
                    return (int) Math.max(20, Math.min(400, n));
                }
                return null;
            case "jury_models":
                if (v instanceof String) {
                    String s = (String) v;
                    return s.length() <= 500 ? s : null;
                }
                return null;
            default:
                return null;
        }
    }

    /** 同意 / 信任类偏好（迁移后一律清掉：插件 / 市场钩子 / 界面插件都要重新同意）。 */
    public static boolean consentKey(String k) {
        if (k == null) return false;
        String s = k.toLowerCase(java.util.Locale.US);
        return s.startsWith("exec_ok_") || s.startsWith("market_ok_") || s.startsWith("uiplug_key_");
    }

    /** 插件「启用 / 配置 / 作用域」类偏好：迁移绝不带入；导入的插件显式写 false + scope=lab。 */
    public static boolean pluginStateKey(String k) {
        if (k == null) return false;
        String s = k.toLowerCase(java.util.Locale.US);
        return s.startsWith("plug_on_") || s.startsWith("plugin_on_") || s.startsWith("plugin_cfg_")
                || s.startsWith("plug_scope_") || s.startsWith("pkg_on_") || s.startsWith("pkg_conf_");
    }
}

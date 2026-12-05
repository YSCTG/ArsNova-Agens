package com.dshnative;

import android.content.Context;

/**
 * 服务包：外观。
 *
 * 主题色是包配置，不是硬编码常量。默认值就是设计系统 v2「技术图纸」那套：
 * 纸 #F4F3F1 · 墨 #1B1B1C · 橙 #E46F24。
 */
final class PkgAppearance {

    private PkgAppearance() {}

    static void install(Context c) {
        Kernel.Pkg p = new Kernel.Pkg("appearance", "界面外观");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.config.add(new Kernel.Conf("title", "string", "应用显示名", "DSH Native"));
        p.config.add(new Kernel.Conf("accent", "string", "强调色（#RRGGBB）", "#E46F24"));
        p.config.add(new Kernel.Conf("theme", "string", "主题：light 或 dark", "light"));
        p.services.add(new Kernel.Service("ui", new Impl(c)));
        Kernel.register(p);
    }

    /** 深色主题的一套值（强调色仍是品牌橙）。 */
    private static final int D_PAPER = 0xFF141416, D_CARD = 0xFF1C1C1E,
            D_INK = 0xFFECECEC, D_INK2 = 0xFFA0A0A4, D_INK3 = 0xFF8A8A8E,
            D_CAP = 0xFF6E6E72, D_LINE = 0xFF2A2A2E;

    static boolean isDark(Context c) {
        return "dark".equalsIgnoreCase(Kernel.conf(c, "appearance", "theme"));
    }

    static final class Impl implements Ui {
        private final Context app;
        Impl(Context c) { this.app = c.getApplicationContext(); }

        /** 每次都读配置：构造时缓存过一次，结果改设置不生效（踩过）。 */
        private boolean dark() {
            // 深色是 beta：正文颜色没跟上，强行开启会变成深底深字（看不清）。
            // 所以在修好之前，只有验收用的临时开关能触发它，设置里的开关不生效。
            return "dark".equals(MainActivity.FORCE_THEME);
        }

        public String title() {
            String t = Kernel.conf(app, "appearance", "title");
            return t == null || t.trim().isEmpty() ? "DSH Native" : t.trim();
        }
        public int paper() { return dark() ? D_PAPER : 0xFFF4F3F1; }
        public int ink() { return dark() ? D_INK : 0xFF1B1B1C; }
        public int accent() { return color(Kernel.conf(app, "appearance", "accent"), 0xFFE46F24); }
        public int line() { return dark() ? D_LINE : 0xFFE2E0DC; }
        public int muted() { return 0xFF8A8886; }
        public int card() { return dark() ? D_CARD : 0xFFFFFFFF; }
        public int radiusDp() { return 6; }
        public int gapDp() { return 8; }
        public int textSp() { return 15; }
        public int labelPrimary() { return dark() ? D_INK : 0xFF1B1B1C; }
        public int labelSecondary() { return dark() ? D_INK2 : 0xFF5C5C60; }
        public int labelTertiary() { return dark() ? D_INK3 : 0xFF8A8A8E; }
        public int labelCaption() { return dark() ? D_CAP : 0xFFA9A9AD; }

        private static int color(String hex, int def) {
            if (hex == null) return def;
            String h = hex.trim();
            if (h.startsWith("#")) h = h.substring(1);
            if (h.length() != 6) return def;
            try { return (int) (0xFF000000L | Long.parseLong(h, 16)); }
            catch (Exception e) { return def; }
        }
    }

    /** 颜色资源 → 外观服务的映射。没映射到的资源仍然走 getColor。 */
    static int colorOf(Context c, int resId, int fallback) {
        Ui u = of(c);
        String n = c.getResources().getResourceEntryName(resId);
        if (n == null) return fallback;
        switch (n) {
            case "label_primary":   return u.labelPrimary();
            case "label_secondary": return u.labelSecondary();
            case "label_tertiary":  return u.labelTertiary();
            case "label_caption":   return u.labelCaption();
            case "bg_base":         return u.paper();
            case "bg_layer":        return u.card();
            case "bg_subtle":       return u.card();
            case "bg_bubble":       return u.card();
            case "border_l1":
            case "border_l2":       return u.line();
            default:                return fallback;
        }
    }

    /** 取界面外观；包关掉时用代码里的默认值，界面不会崩。 */
    static Ui of(Context c) {
        Object s = Kernel.service(c, "ui");
        return s instanceof Ui ? (Ui) s : new Fallback();
    }

    static final class Fallback implements Ui {
        public String title() { return "DSH Native"; }
        public int paper() { return 0xFFF4F3F1; }
        public int ink() { return 0xFF1B1B1C; }
        public int accent() { return 0xFFE46F24; }
        public int line() { return 0xFFE2E0DC; }
        public int muted() { return 0xFF8A8886; }
        public int card() { return 0xFFFFFFFF; }
        public int radiusDp() { return 6; }
        public int gapDp() { return 8; }
        public int textSp() { return 15; }
        public int labelPrimary() { return 0xFF1B1B1C; }
        public int labelSecondary() { return 0xFF5C5C60; }
        public int labelTertiary() { return 0xFF8A8A8E; }
        public int labelCaption() { return 0xFFA9A9AD; }
    }
}

package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：外观。
 *
 * 主题色是包配置，不是硬编码常量。默认值就是设计系统 v2「技术图纸」那套：
 * 纸 #F4F3F1 · 墨 #1B1B1C · 橙 #E46F24。
 */
public final class PkgAppearance {

    private PkgAppearance() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("appearance", "界面外观");
        p.label = "界面外观";
        p.hint = "标题与强调色（关掉用内置默认）";
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.config.add(new Kernel.Conf("title", "string", "应用显示名", "ArsNova Agens"));
        p.config.add(new Kernel.Conf("accent", "string", "强调色（#RRGGBB）", "#E46F24"));
        p.services.add(new Kernel.Service("ui", new Impl(c)));
        Kernel.register(p);
    }
    private static final int D_PAPER = 0xFF141416, D_CARD = 0xFF1C1C1E,
            D_INK = 0xFFECECEC, D_INK2 = 0xFFA0A0A4, D_INK3 = 0xFF8A8A8E,
            D_CAP = 0xFF6E6E72, D_LINE = 0xFF2A2A2E;

    static final class Impl implements Ui {
        private final Context app;
        Impl(Context c) { this.app = c.getApplicationContext(); }

        public String title() {
            String t = Kernel.conf(app, "appearance", "title");
            return t == null || t.trim().isEmpty() ? "ArsNova Agens" : t.trim();
        }
        public int paper() { return 0xFFF4F3F1; }
        public int ink() { return 0xFF1B1B1C; }
        public int accent() { return color(Kernel.conf(app, "appearance", "accent"), 0xFFE46F24); }
        public int line() { return 0xFFE2E0DC; }
        public int muted() { return 0xFF8A8886; }
        public int card() { return 0xFFF4F3F1; }   // 卡片=纸：不铺白底
        public int radiusDp() { return 6; }
        public int gapDp() { return 8; }
        public int textSp() { return 15; }
        public int bubbleRadiusDp() { return 2; }
        public int bubblePadXDp() { return 14; }
        public int bubblePadYDp() { return 10; }
        public int labelPrimary() { return 0xFF1B1B1C; }
        public int labelSecondary() { return 0xFF5C5C60; }
        public int labelTertiary() { return 0xFF8A8A8E; }
        public int labelCaption() { return 0xFFA9A9AD; }
    public String rowAffordance() { return "\u203A"; }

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
    public static int colorOf(Context c, int resId, int fallback) {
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
    public static Ui of(Context c) {
        Object s = Kernel.service(c, "ui");
        return s instanceof Ui ? (Ui) s : new Fallback();
    }

    static final class Fallback implements Ui {
        public String title() { return "ArsNova Agens"; }
        public int paper() { return 0xFFF4F3F1; }
        public int ink() { return 0xFF1B1B1C; }
        public int accent() { return 0xFFE46F24; }
        public int line() { return 0xFFE2E0DC; }
        public int muted() { return 0xFF8A8886; }
        public int card() { return 0xFFF4F3F1; }   // 卡片=纸：不铺白底
        public int radiusDp() { return 6; }
        public int gapDp() { return 8; }
        public int textSp() { return 15; }
        public int labelPrimary() { return 0xFF1B1B1C; }
        public int labelSecondary() { return 0xFF5C5C60; }
        public int labelTertiary() { return 0xFF8A8A8E; }
        public int labelCaption() { return 0xFFA9A9AD; }
    public String rowAffordance() { return "\u203A"; }
        public int bubbleRadiusDp() { return 2; }
        public int bubblePadXDp() { return 14; }
        public int bubblePadYDp() { return 10; }
    }
}

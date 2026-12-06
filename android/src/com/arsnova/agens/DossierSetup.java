package com.arsnova.agens;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 环境准备页的「档案板」版式（横屏，一屏放完，不滚动）。
 *
 * 和启动动画共用同一套视觉语言：
 *   暖白底 #F4F3F1 · 深墨字 #1B1B1C · 橙色强调 #E46F24
 *   中文主字 + 英文等宽副标 · 细横线 · 左上角品牌块 · 右下角 POWERED BY
 *
 * 左栏是品牌与进度，右栏是 7 项授权（两列网格）。这样横屏一屏就能看全，
 * 不用滚动——滚动条出现在一个档案式界面上会立刻破坏观感。
 */
public final class DossierSetup {

    public static final int PAPER = 0xFFF4F3F1;
    public static final int CARD = 0xFFF4F3F1;
    public static final int INK = 0xFF1B1B1C;
    public static final int INK_SOFT = 0xFF5C5C60;
    public static final int MUTED = 0xFF9A9A9E;
    public static final int ACCENT = 0xFFE46F24;
    public static final int DANGER = 0xFFC0392B;
    public static final int HAIR = 0x1F000000;

    /** 一项授权。 */
    static final class Item {
        final String zh;
        final String en;
        final String desc;
        final boolean ok;
        final int action;

        Item(String zh, String en, String desc, boolean ok, int action) {
            this.zh = zh;
            this.en = en;
            this.desc = desc;
            this.ok = ok;
            this.action = action;
        }
    }

    private DossierSetup() {}

    /** 竖屏：单栏、紧凑行，七项一屏放完。 */
    private static View buildPortrait(Context c, java.util.List<Item> items, final Runnable onDone) {
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        root.setPadding(dp(c, 24), dp(c, 26), dp(c, 24), dp(c, 18));

        TextView b1 = text(c, "ARSNOVA", 15, INK, false);
        b1.setTypeface(Typeface.DEFAULT_BOLD);
        b1.setIncludeFontPadding(false);
        TextView b2 = text(c, "EVERYTHING IS A PLUGIN", 7.5f, INK, false);
        b2.setTypeface(Typeface.DEFAULT_BOLD);
        b2.setIncludeFontPadding(false);
        TextView b3 = text(c, "AGENS", 14, INK, false);
        b3.setIncludeFontPadding(false);
        root.addView(b1);
        root.addView(b2);
        root.addView(b3);

        TextView rev = text(c, "REV 0.1.0 · ENVIRONMENT", 7.5f, MUTED, true);
        rev.setPadding(0, dp(c, 8), 0, 0);
        root.addView(rev);

        View bar = new View(c);
        bar.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(c, 40), Math.max(2, dp(c, 2)));
        barLp.topMargin = dp(c, 5);
        bar.setLayoutParams(barLp);
        root.addView(bar);

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(c, 16), 0, 0);
        TextView title = text(c, "环境准备", 20, INK, false);
        title.setLetterSpacing(0.1f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);
        TextView progress = text(c, "", 8.5f, MUTED, true);
        head.addView(progress);
        root.addView(head);

        View rule = new View(c);
        rule.setBackgroundColor(HAIR);
        root.addView(rule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.8f))));

        int missing = 0;
        for (int i = 0; i < items.size(); i++) {
            final Item it = items.get(i);
            if (!it.ok) missing++;

            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(c, 2), dp(c, 9), dp(c, 2), dp(c, 9));

            TextView mark = text(c, it.ok ? "✓" : "✗", 10, it.ok ? INK : DANGER, false);
            mark.setPadding(0, 0, dp(c, 7), 0);
            row.addView(mark);

            LinearLayout mid = new LinearLayout(c);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            mid.addView(text(c, it.zh, 12.5f, INK, false));
            TextView d = text(c, it.desc, 9, MUTED, false);
            d.setPadding(0, dp(c, 2), 0, 0);
            mid.addView(d);
            row.addView(mid);

            row.addView(text(c, it.ok ? "READY" : "GRANT", 8, it.ok ? MUTED : ACCENT, true));

            if (!it.ok) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent i2 = EnvSetup.intentFor(v.getContext(), it.action);
                            if (it.action == EnvSetup.SCREEN) {
                                ((android.app.Activity) v.getContext())
                                        .startActivityForResult(i2, Screen.REQ_CONSENT);
                            } else {
                                v.getContext().startActivity(i2);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }
            root.addView(row);
            View h = new View(c);
            h.setBackgroundColor(HAIR);
            root.addView(h, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f))));
        }

        progress.setText(missing > 0
                ? (items.size() - missing) + " / " + items.size() + " · AWAITING " + missing
                : items.size() + " / " + items.size() + " · READY");

        View spacer = new View(c);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(spacer);

        LinearLayout foot = new LinearLayout(c);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView powered = text(c, "POWERED BY ARSNOVA", 7.5f, MUTED, true);
        powered.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(powered);

        TextView btn = text(c, missing == 0 ? "继续  CONTINUE" : "已准备完毕  DONE", 10, INK, true);
        btn.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(c, 1), INK);
        btn.setBackground(gd);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (onDone != null) onDone.run(); }
        });
        foot.addView(btn);
        root.addView(foot);

        return root;
    }



    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static TextView text(Context c, String s, float sp, int color, boolean mono) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (mono) {
            t.setTypeface(Typeface.MONOSPACE);
            t.setLetterSpacing(0.16f);
        }
        return t;
    }

    /** 细横线。 */
    private static View hair(Context c) {
        View v = new View(c);
        v.setBackgroundColor(HAIR);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f))));
        return v;
    }

    /**
     * 整页。返回的根视图已经按横屏排好：左栏 34%，右栏 66%。
     */
    public static View build(final android.app.Activity act, java.util.List<Item> items,
                      final boolean[] ready, final Runnable onItem, final Runnable onDone) {
        final Context c = act;
        if (c.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
            return buildPortrait(c, items, onDone);
        }
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(PAPER);
        root.setPadding(dp(c, 26), dp(c, 20), dp(c, 26), dp(c, 16));

        /* ── 左栏：品牌 + 标题 + 进度 ───────────────────────────────── */
        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 34f));

        TextView b1 = text(c, "ARSNOVA", 20, INK, false);
        b1.setTypeface(Typeface.DEFAULT_BOLD);
        b1.setIncludeFontPadding(false);
        TextView b2 = text(c, "EVERYTHING IS A PLUGIN", 9.5f, INK, false);
        b2.setTypeface(Typeface.DEFAULT_BOLD);
        b2.setIncludeFontPadding(false);
        b2.setPadding(0, dp(c, 2), 0, 0);
        TextView b3 = text(c, "AGENS", 19, INK, false);
        b3.setIncludeFontPadding(false);
        left.addView(b1);
        left.addView(b2);
        left.addView(b3);

        TextView meta = text(c, "REV 0.1.0 · ENVIRONMENT", 8.5f, MUTED, true);
        meta.setPadding(0, dp(c, 18), 0, 0);
        left.addView(meta);

        View bar = new View(c);
        bar.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                dp(c, 54), Math.max(2, dp(c, 2.4f)));
        barLp.topMargin = dp(c, 7);
        bar.setLayoutParams(barLp);
        left.addView(bar);

        TextView title = text(c, "环境准备", 26, INK, false);
        title.setLetterSpacing(0.12f);
        title.setPadding(0, dp(c, 26), 0, 0);
        left.addView(title);

        TextView titleEn = text(c, "ENVIRONMENT AUTHORIZATION", 9.5f, INK_SOFT, true);
        titleEn.setPadding(0, dp(c, 6), 0, 0);
        left.addView(titleEn);

        TextView progress = text(c, "", 9.5f, MUTED, true);
        progress.setPadding(0, dp(c, 16), 0, 0);
        left.addView(progress);

        // 底部：步骤读数（对齐动画左下角）
        TextView step = text(c, "[ 01 / 01 ] AUTHORIZATION", 8.5f, MUTED, true);
        LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stepLp.weight = 1;
        stepLp.gravity = Gravity.BOTTOM;
        step.setLayoutParams(stepLp);
        left.addView(step);

        root.addView(left);

        /* ── 右栏：7 项两列网格 ────────────────────────────────────── */
        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 66f);
        rightLp.leftMargin = dp(c, 30);
        right.setLayoutParams(rightLp);

        LinearLayout grid = new LinearLayout(c);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout colA = new LinearLayout(c);
        colA.setOrientation(LinearLayout.VERTICAL);
        LinearLayout colB = new LinearLayout(c);
        colB.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLpA = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLpA.rightMargin = dp(c, 26);
        colA.setLayoutParams(colLpA);
        colB.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        grid.addView(colA);
        grid.addView(colB);
        right.addView(grid);

        int half = (items.size() + 1) / 2;
        int missing = 0;
        for (int i = 0; i < items.size(); i++) {
            final Item it = items.get(i);
            if (!it.ok) missing++;

            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(c, 2), dp(c, 7), dp(c, 2), dp(c, 7));

            LinearLayout head = new LinearLayout(c);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            TextView mark = text(c, it.ok ? "✓" : "✗", 11, it.ok ? INK : DANGER, false);
            mark.setPadding(0, 0, dp(c, 8), 0);
            head.addView(mark);

            TextView name = text(c, it.zh, 12, it.ok ? INK : INK, false);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(name);

            TextView go = text(c, it.ok ? "READY" : "GRANT", 8.5f,
                    it.ok ? MUTED : ACCENT, true);
            head.addView(go);

            row.addView(head);

            TextView desc = text(c, it.desc, 9.5f, MUTED, false);
            desc.setPadding(dp(c, 19), dp(c, 2), 0, 0);
            row.addView(desc);

            if (!it.ok) {
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            android.content.Intent i2 = EnvSetup.intentFor(act, it.action);
                            if (it.action == EnvSetup.SCREEN) {
                                // 截屏授权必须走 forResult：MediaProjection 的凭据在 result 里，
                                // 用 startActivity 打开等于点了没反应（用户说的"假的"就是这个）
                                act.startActivityForResult(i2, Screen.REQ_CONSENT);
                            } else {
                                act.startActivity(i2);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            }

            if (i > 0) (i < half ? colA : colB).addView(hair(c));
            (i < half ? colA : colB).addView(row);
        }

        progress.setText(missing > 0
                ? (items.size() - missing) + " / " + items.size() + " READY · AWAITING " + missing
                : items.size() + " / " + items.size() + " READY · ALL GRANTED");

        // 右栏底部：继续按钮 + 页脚
        LinearLayout foot = new LinearLayout(c);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footLp.weight = 1;
        footLp.gravity = Gravity.BOTTOM;
        foot.setLayoutParams(footLp);

        TextView powered = text(c, "POWERED BY ARSNOVA", 8.5f, INK, true);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pLp.gravity = Gravity.BOTTOM;
        powered.setLayoutParams(pLp);
        foot.addView(powered);

        // 永远可点：不逼用户把七项全开，缺的项以后可以随时回来补
        TextView btn = text(c, missing == 0 ? "继续  CONTINUE" : "已准备完毕  DONE",
                10.5f, INK, true);
        btn.setPadding(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(c, 1), INK);
        btn.setBackground(gd);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (onDone != null) onDone.run(); }
        });
        foot.addView(btn);

        right.addView(foot);
        root.addView(right);

        return root;
    }
}

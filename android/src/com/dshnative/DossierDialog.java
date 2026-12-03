package com.dshnative;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 档案板弹窗。
 *
 * 为什么不用 AlertDialog：它的按钮颜色、圆角、内边距全由平台主题决定，
 * 在国产 ROM（华为 EMUI 等）上 `colorAccent` / `buttonBar*ButtonStyle` 会被覆盖，
 * 改不动——已实测三种写法全部无效。
 *
 * 所以统一改用自建 Dialog：标题 + 等宽副标 + 内容 + 描边按钮，
 * 与启动动画、环境准备、填 key、搜索页同一套语法。
 *
 * 用法：
 * <pre>
 *   DossierDialog.build(ctx, "删除会话", "DELETE SESSION", body, "取消", "删除")
 *       .onNegative(null)      // 取消
 *       .onPositive(...)       // 确认（橙色描边）
 *       .show();
 * </pre>
 */
final class DossierDialog {

    static final int PAPER = 0xFFF4F3F1;
    static final int INK = 0xFF1B1B1C;
    static final int MUTED = 0xFF8A8A8E;
    static final int CAPTION = 0xFFA9A9AD;
    static final int ACCENT = 0xFFE46F24;

    private final Dialog dialog;
    private final LinearLayout page;
    private final LinearLayout bodyBox;
    private Runnable onPositive;
    private Runnable onNegative;

    private DossierDialog(Context c) {
        dialog = new Dialog(c, android.R.style.Theme_DeviceDefault_NoActionBar);
        android.view.Window w = dialog.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(PAPER);
        page.setPadding(dp(c, 24), dp(c, 30), dp(c, 24), dp(c, 20));

        bodyBox = new LinearLayout(c);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
    }

    static DossierDialog build(Context c, String zh, String en, View body,
                               String negativeLabel, String positiveLabel) {
        DossierDialog d = new DossierDialog(c);

        TextView t = new TextView(c);
        t.setText(zh);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 19);
        t.setLetterSpacing(0.1f);
        t.setTextColor(INK);
        d.page.addView(t);

        if (en != null && !en.isEmpty()) {
            TextView e = new TextView(c);
            e.setText(en.toUpperCase(java.util.Locale.US));
            e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 8);
            e.setTypeface(android.graphics.Typeface.MONOSPACE);
            e.setLetterSpacing(0.26f);
            e.setTextColor(CAPTION);
            e.setPadding(0, dp(c, 4), 0, dp(c, 12));
            d.page.addView(e);
        }

        if (body != null) {
            d.bodyBox.addView(body, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        d.page.addView(d.bodyBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout foot = new LinearLayout(c);
        foot.setGravity(Gravity.END);
        foot.setPadding(0, dp(c, 14), 0, 0);

        if (negativeLabel != null) {
            foot.addView(d.button(c, negativeLabel, false, true));
        }
        if (positiveLabel != null) {
            foot.addView(d.button(c, positiveLabel, true, false));
        }
        d.page.addView(foot);

        d.dialog.setContentView(d.page);
        return d;
    }

    /** 描边文字按钮：primary 用橙色，secondary 用深墨。 */
    private TextView button(Context c, String label, final boolean primary, boolean cancel) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setTypeface(android.graphics.Typeface.MONOSPACE);
        b.setLetterSpacing(0.16f);
        b.setTextColor(primary ? ACCENT : INK);
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));

        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(c, 1), primary ? ACCENT : 0x66000000);
        b.setBackground(gd);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 10);
        b.setLayoutParams(lp);

        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                Runnable r = primary ? onPositive : onNegative;
                if (r != null) r.run();
            }
        });
        return b;
    }

    DossierDialog onPositive(Runnable r) { this.onPositive = r; return this; }

    DossierDialog onNegative(Runnable r) { this.onNegative = r; return this; }

    void show() { dialog.show(); }

    Dialog raw() { return dialog; }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}

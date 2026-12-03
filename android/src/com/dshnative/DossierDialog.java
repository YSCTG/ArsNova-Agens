package com.dshnative;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 档案板覆盖层（原 DossierDialog）。
 *
 * 为什么不再用 Dialog 窗口：系统（尤其 EMUI）会给 Dialog 加一圈白色装饰边，
 * 我们的纸面无论怎么设背景，外面都会露出那圈白。改成直接盖在 Activity 根容器上：
 *
 *   decorView
 *     + 遮罩(#73000000) + 纸面卡片(86% 宽 / 发丝描边 / 淡入上浮)
 */
final class DossierDialog {

    static final int PAPER = 0xFFF4F3F1;
    static final int INK = 0xFF1B1B1C;
    static final int CAPTION = 0xFFA9A9AD;
    static final int ACCENT = 0xFFE46F24;

    private final Activity act;
    private final FrameLayout veil;
    private final LinearLayout card;
    private final LinearLayout bodyBox;
    private LinearLayout foot;
    private Runnable onPositive;
    private Runnable onDismissCb;
    private boolean cancelable = true;
    private Runnable onNegative;

    private DossierDialog(Activity a) {
        act = a;

        veil = new FrameLayout(a);
        veil.setBackgroundColor(0x73000000);
        veil.setAlpha(0f);
        veil.setClickable(true);
        veil.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (cancelable) dismiss();
            }
        });

        card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 24), dp(a, 26), dp(a, 24), dp(a, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PAPER);
        bg.setCornerRadius(dp(a, 2));
        bg.setStroke(Math.max(1, dp(a, 0.8f)), 0x1F000000);
        card.setBackground(bg);
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { /* 吞掉点击 */ }
        });

        bodyBox = new LinearLayout(a);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
    }

    static DossierDialog build(Context c, String zh, String en, View body,
                               String negativeLabel, String positiveLabel) {
        Activity a = (Activity) c;
        DossierDialog d = new DossierDialog(a);

        if (zh != null && !zh.isEmpty()) {
            TextView t = new TextView(a);
            t.setText(zh);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
            t.setLetterSpacing(0.1f);
            t.setTextColor(INK);
            d.card.addView(t);
        }
        if (en != null && !en.isEmpty()) {
            TextView e = new TextView(a);
            e.setText(en.toUpperCase(java.util.Locale.US));
            e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
            e.setTypeface(android.graphics.Typeface.MONOSPACE);
            e.setLetterSpacing(0.26f);
            e.setTextColor(CAPTION);
            e.setPadding(0, dp(a, 4), 0, dp(a, 10));
            d.card.addView(e);
        }

        // 橙色短线：和分区标题同一条语法，让卡片有"档案抬头"的层级
        View rule = new View(a);
        rule.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(a, 26), Math.max(2, dp(a, 1.8f)));
        rlp.topMargin = dp(a, 10);
        rlp.bottomMargin = dp(a, 12);
        d.card.addView(rule, rlp);

        if (body != null) {
            d.bodyBox.addView(body, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        d.card.addView(d.bodyBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout foot = new LinearLayout(a);
        foot.setGravity(Gravity.END);
        foot.setPadding(0, dp(a, 14), 0, 0);
        if (negativeLabel != null) foot.addView(d.button(a, negativeLabel, false));
        if (positiveLabel != null) foot.addView(d.button(a, positiveLabel, true));
        if (foot.getChildCount() > 0) d.card.addView(foot);
        d.foot = foot;

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                (int) (a.getResources().getDisplayMetrics().widthPixels * 0.80f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        d.veil.addView(d.card, clp);
        return d;
    }

    private TextView button(Context c, String label, final boolean primary) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setTypeface(android.graphics.Typeface.MONOSPACE);
        b.setLetterSpacing(0.16f);
        b.setTextColor(primary ? ACCENT : INK);
        b.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(c, 1), primary ? ACCENT : 0x66000000);
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 10);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismiss();
                Runnable r = primary ? onPositive : onNegative;
                if (r != null) r.run();
            }
        });
        return b;
    }

    /** 第三个按钮（放在取消之前）。用于「连项目一起删 / 只删 APK / 取消」这类三段选择。 */
    DossierDialog withNeutral(String label, final Runnable r) {
        if (foot == null) return this;
        TextView b = button(act, label, false);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dismiss();
                if (r != null) r.run();
            }
        });
        foot.addView(b, 0);
        return this;
    }

    /** 关闭时回调（每次关闭都触发一次）。用于 CountDownLatch 这类"关掉就该继续"的流程。 */
    /** false = 点遮罩不关闭（下载进度这类不能误关的弹窗）。 */
    DossierDialog cancelable(boolean b) { this.cancelable = b; return this; }

    DossierDialog onDismiss(Runnable r) { this.onDismissCb = r; return this; }

    DossierDialog onPositive(Runnable r) { this.onPositive = r; return this; }

    DossierDialog onNegative(Runnable r) { this.onNegative = r; return this; }

    void show() {
        ViewGroup root = (ViewGroup) act.getWindow().getDecorView();
        // 同一实例重复 show 时先摘掉旧的，避免叠层
        if (veil.getParent() != null) ((ViewGroup) veil.getParent()).removeView(veil);
        root.addView(veil, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        card.setTranslationY(dp(act, 10));
        veil.animate().alpha(1f).setDuration(140).start();
        card.animate().translationY(0f).setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    boolean isShowing() { return veil.getParent() != null; }

    void dismiss() {
        if (veil.getParent() == null) return;
        // 关键：先让它不再吃触摸，再去淡出。
        // 之前只做淡出动画，一旦动画被打断（页面重建、快速再打开），
        // 这层 alpha=0 的遮罩会留在视图树上，透明但仍然拦截所有点击——
        // 表现就是"底部按钮点不动"。
        veil.setClickable(false);
        veil.setEnabled(false);
        card.setClickable(false);
        final ViewGroup parent = (ViewGroup) veil.getParent();
        if (parent != null) parent.removeView(veil);   // 立即摘除，不做淡出
        Runnable cb = onDismissCb;
        onDismissCb = null;                            // 只触发一次
        if (cb != null) {
            try { cb.run(); } catch (Throwable ignored) {}
        }
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}

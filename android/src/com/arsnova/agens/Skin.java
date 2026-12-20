package com.arsnova.agens;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 界面语言 v2：技术图纸（technical-drawing）式的复古未来主义。
 *
 * 设计依据（都能在界面里指出来）：
 *  · 网格：4dp 基准，所有间距是 4 的倍数；内容左右 20dp 边距，卡片内 16dp。
 *  · 线条：唯一的分隔手段。发丝线 0.7dp（#14000000），结构线 1dp（#33000000）。
 *  · 角标：卡片四角画 90° 折角，像制图的裁切标记——这是整个界面的签名元素。
 *  · 刻度：读数条左侧一排竖线，密度随数值变化（启动动画的进度条同源）。
 *  · 字：中文用系统无衬线，英文/数字一律等宽 + 宽字距，全大写。
 *  · 色：纸 #F4F3F1、墨 #1B1B1C、橙 #E46F24。橙只用于"当前/主操作/量"，绝不铺面。
 *  · 动效：120 / 160 / 200 / 260ms，减速曲线；元素入场从下往上浮 6dp。
 */
public final class Skin {

    // ---- 颜色 ----
    public static int PAPER = 0xFFF4F3F1;
    public static int PAPER_RAISED = 0xFFF4F3F1;   // 与纸同色：全界面不再有"白底"
    public static int INK = 0xFF1B1B1C;
    public static int INK_SECOND = 0xFF5C5C60;
    public static int MUTED = 0xFF8A8A8E;
    public static int CAPTION = 0xFFA9A9AD;
    public static int ACCENT = 0xFFE46F24;
    public static final int DANGER = 0xFFC0392B;

    /**
     * 用外观服务刷新这些颜色。
     *
     * 做法是"启动时把常量填成服务里的值"——调用点一行不用改，
     * 而默认值与原常量完全一致，所以观感不变。
     * 换成深色主题时，只需要服务返回另一套值。
     */
    public static void applyFrom(Ui u) {
        if (u == null) return;
        PAPER = u.paper();
        INK = u.labelPrimary();
        INK_SECOND = u.labelSecondary();
        MUTED = u.labelTertiary();
        CAPTION = u.labelCaption();
        ACCENT = u.accent();        PAPER_RAISED = u.paper();
    }

    // 下面四个是"按 Context 取"的版本：值来自外观服务，默认与上面的常量完全一致。
    // 界面代码用这些，常量只作为兜底默认值。
    /** 取聊天外壳：包在就用包的，包不在用宿主最小实现。 */
    public static ChatUi chat(Context c) {
        Object s = Kernel.service(c, "chat");
        return s instanceof ChatUi ? (ChatUi) s : new ChatDefault();
    }

    /** 资源名 → 外观值；认不出就返回传入的兜底色。 */
    public static int colorOf(Context c, int resId, int fallback) {
        try {
            Ui u = ui(c);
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
        } catch (Throwable t) {
            return fallback;
        }
    }

    /** 取界面外观：包在就用包的，包不在就用宿主默认。 */
    public static Ui ui(Context c) {
        Object s = Kernel.service(c, "ui");
        return s instanceof Ui ? (Ui) s : new UiDefault();
    }

    public static int paper(Context c) { return Skin.ui(c).paper(); }
    public static int ink(Context c) { return Skin.ui(c).labelPrimary(); }
    public static int inkSecond(Context c) { return Skin.ui(c).labelSecondary(); }
    public static int muted(Context c) { return Skin.ui(c).labelTertiary(); }
    public static int caption(Context c) { return Skin.ui(c).labelCaption(); }
    public static int accent(Context c) { return Skin.ui(c).accent(); }
    public static final int HAIR = 0x14000000;          // 发丝线
    public static final int STRUCT = 0x2E000000;        // 结构线
    public static final int HAIR_STRONG = 0x33000000;
    public static final int VEIL = 0x73000000;

    // ---- 间距（4dp 基准） ----
    public static final int S1 = 4, S2 = 8, S3 = 12, S4 = 16, S5 = 20, S6 = 24, S8 = 32;

    // ---- 动效 ----
    public static final int T_TICK = 120;
    public static final int T_FADE = 160;
    public static final int T_SLIDE = 200;
    public static final int T_REVEAL = 260;

    private Skin() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    // ===================== 绘图原语 =====================

    /**
     * 卡片背景：纸面 + 四角折角 + 发丝描边。
     * 折角长度 8dp，线宽 1dp；active 时折角与描边转橙（表示"当前项"）。
     */
    public static final class CardDrawable extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float bracket;
        private final float density;
        private boolean active;

        public CardDrawable(Context c, boolean active) {
            this.active = active;
            density = c.getResources().getDisplayMetrics().density;
            bracket = 10 * density;
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(PAPER_RAISED);   // 选中不再靠"比纸更白"的高亮，靠折角与描边
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Math.max(1f, 1f * density * 0.8f));
        }

        public void setActive(boolean a) { active = a; invalidateSelf(); }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            float inset = line.getStrokeWidth() / 2f;
            r.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            canvas.drawRoundRect(r, 2 * density, 2 * density, fill);

            // 描边：只画结构线，不用色块
            line.setColor(active ? ACCENT : STRUCT);
            line.setAlpha(active ? 120 : 46);
            canvas.drawRoundRect(r, 2 * density, 2 * density, line);

            // 四角折角
            line.setColor(active ? ACCENT : INK);
            line.setAlpha(active ? 255 : 90);
            Path p = new Path();
            float L = bracket;
            // 左上
            p.moveTo(r.left, r.top + L); p.lineTo(r.left, r.top); p.lineTo(r.left + L, r.top);
            // 右上
            p.moveTo(r.right - L, r.top); p.lineTo(r.right, r.top); p.lineTo(r.right, r.top + L);
            // 右下
            p.moveTo(r.right, r.bottom - L); p.lineTo(r.right, r.bottom); p.lineTo(r.right - L, r.bottom);
            // 左下
            p.moveTo(r.left + L, r.bottom); p.lineTo(r.left, r.bottom); p.lineTo(r.left, r.bottom - L);
            canvas.drawPath(p, line);
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); line.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fill.setColorFilter(cf); line.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** 刻度条：一排竖线，filled 之前用墨、之后用橙。用于任何"有量"的地方。 */
    public static final class TicksView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private int total = 24;
        private float ratio = 0f;

        public TicksView(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            p.setStrokeWidth(Math.max(1f, 1f * density));
        }

        public void setRatio(float v) {
            ratio = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        public void setTotal(int n) { total = Math.max(1, n); invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float gap = (float) w / total;
            int lit = Math.round(ratio * total);
            for (int i = 0; i < total; i++) {
                float x = gap * i + gap / 2f;
                boolean on = i < lit;
                p.setColor(on ? ACCENT : INK);
                p.setAlpha(on ? 255 : (i % 4 == 0 ? 70 : 34));
                float tall = h * (i % 4 == 0 ? 0.55f : 0.32f);
                canvas.drawLine(x, 0, x, tall, p);
            }
        }
    }

    /** 底色上的斜线网格（极淡），给大块空白一点"图纸"的质感。 */
    public static final class HatchView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        public HatchView(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            p.setStrokeWidth(Math.max(1f, 0.6f * density));
            p.setColor(INK);
            p.setAlpha(12);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            float step = 7 * density;
            for (float x = -h; x < w; x += step) {
                canvas.drawLine(x, h, x + h, 0, p);
            }
        }
    }


    /**
     * 方形拨杆，替代系统 Switch。
     *
     * 系统开关是 iOS 那种胶囊，放进制图风格的方角卡片里像贴错了图。
     * 这里画成"滑槽 + 方钮"：滑槽只有发丝描边，钮在右为开（橙实心），
     * 在左为关（墨 30%）。切换 120ms。
     */
    public static final class SquareSwitch extends android.widget.CompoundButton {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private float pos;

        public SquareSwitch(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setClickable(true);
            setFocusable(true);
            setWillNotDraw(false);
            paint.setStyle(Paint.Style.FILL);
            // 不要再自己 setChecked：CompoundButton.performClick() 本来就会先 toggle()，
            // 再在监听里翻一次等于翻两下——开关看起来"点了没反应"，其实是来回各一次。
        }

        private void animateTo(float target) {
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(pos, target);
            va.setDuration(T_TICK);
            va.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    pos = (float) a.getAnimatedValue();
                    invalidate();
                }
            });
            va.start();
        }

        @Override public void setChecked(boolean checked) {
            super.setChecked(checked);
            animateTo(checked ? 1f : 0f);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            pos = isChecked() ? 1f : 0f;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            setMeasuredDimension(dp(getContext(), 40), dp(getContext(), 22));
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pad = 1f * d;
            RectF slot = new RectF(pad, pad, getWidth() - pad, getHeight() - pad);

            // 滑槽：只有描边
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, 1f * d));
            paint.setColor(isChecked() ? ACCENT : INK);
            paint.setAlpha(isChecked() ? 140 : 60);
            canvas.drawRoundRect(slot, 1.5f * d, 1.5f * d, paint);

            // 钮：实心方块，随 pos 滑动
            float knob = slot.height() - 4f * d;
            float travel = slot.width() - knob - 4f * d;
            float left = slot.left + 2f * d + (pos < 0 ? 0 : pos) * travel;
            RectF knobRect = new RectF(left, slot.top + 2f * d, left + knob, slot.bottom - 2f * d);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isChecked() ? ACCENT : INK);
            paint.setAlpha(isChecked() ? 255 : 70);
            canvas.drawRect(knobRect, paint);
        }
    }

    // ===================== 组件 =====================


    /** 折角纸卡：包一层 LinearLayout 并挂上 CardDrawable。 */
    public static LinearLayout card(Context c, boolean active) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(new CardDrawable(c, active));
        return box;
    }

    /** 品牌抬头：中文大字 + 等宽英文 + 橙线 + 可选读数。 */
    public static LinearLayout header(Context c, String zh, String en, String readout) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, S5), dp(c, S5), dp(c, S5), dp(c, S2));

        TextView t = new TextView(c);
        t.setText(zh);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        t.setLetterSpacing(0.08f);
        t.setTextColor(INK);
        box.addView(t);

        if (en != null && !en.isEmpty()) {
            TextView e = new TextView(c);
            e.setText(en.toUpperCase(java.util.Locale.US));
            e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
            e.setTypeface(Typeface.MONOSPACE);
            e.setLetterSpacing(0.26f);
            e.setTextColor(CAPTION);
            e.setPadding(0, dp(c, S1), 0, 0);
            box.addView(e);
        }

        LinearLayout ruleRow = new LinearLayout(c);
        ruleRow.setOrientation(LinearLayout.HORIZONTAL);
        ruleRow.setGravity(Gravity.CENTER_VERTICAL);
        ruleRow.setPadding(0, dp(c, S3), 0, 0);

        View rule = new View(c);
        rule.setBackgroundColor(ACCENT);
        ruleRow.addView(rule, new LinearLayout.LayoutParams(dp(c, 26), Math.max(2, dp(c, 2))));

        if (readout != null && !readout.isEmpty()) {
            TextView m = mono(c, readout);
            m.setPadding(dp(c, S2), 0, 0, 0);
            ruleRow.addView(m);
        }
        box.addView(ruleRow);
        return box;
    }

    public static LinearLayout header(Context c, String zh, String en) {
        return header(c, zh, en, null);
    }

    /** 分区标题：编号 + 中文 + 等宽英文 + 橙线。 */
    public static LinearLayout section(Context c, String index, String zh, String en) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(c, 26), 0, dp(c, S2));

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        if (index != null && !index.isEmpty()) {
            TextView i = mono(c, index);
            i.setTextColor(ACCENT);
            i.setPadding(0, 0, dp(c, S2), 0);
            row.addView(i);
        }

        TextView t = new TextView(c);
        t.setText(zh);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setLetterSpacing(0.06f);
        t.setTextColor(INK_SECOND);
        row.addView(t);

        if (en != null && !en.isEmpty()) {
            TextView e = mono(c, en);
            e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
            e.setLetterSpacing(0.24f);
            e.setPadding(dp(c, S2), 0, 0, 0);
            row.addView(e);
        }
        box.addView(row);

        View r = new View(c);
        r.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 26), Math.max(2, dp(c, 2)));
        lp.topMargin = dp(c, S2);
        box.addView(r, lp);
        return box;
    }

    public static LinearLayout section(Context c, String zh, String en) {
        return section(c, null, zh, en);
    }

    public static TextView mono(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text == null ? "" : text.toUpperCase(java.util.Locale.US));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
        t.setTypeface(Typeface.MONOSPACE);
        t.setLetterSpacing(0.22f);
        t.setTextColor(CAPTION);
        return t;
    }

    public static View rule(Context c, int widthDp) {
        View v = new View(c);
        v.setBackgroundColor(ACCENT);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, widthDp), Math.max(2, dp(c, 2))));
        return v;
    }

    public static View hairline(Context c) {
        View v = new View(c);
        v.setBackgroundColor(HAIR);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f))));
        return v;
    }

    /** 虚线分隔：比实线更"制图"。 */
    public static View dashed(Context c) {
        DashView v = new DashView(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, dp(c, 1))));
        return v;
    }

    public static final class DashView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        public DashView(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            p.setColor(HAIR);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 0.7f * density));
        }
        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() / 2f;
            float dash = 3 * density, gap = 4 * density;
            for (float x = 0; x < getWidth(); x += dash + gap) {
                canvas.drawLine(x, y, Math.min(getWidth(), x + dash), y, p);
            }
        }
    }

    public static TextView button(Context c, String label, boolean primary) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setTypeface(Typeface.MONOSPACE);
        b.setLetterSpacing(0.16f);
        b.setTextColor(primary ? ACCENT : INK);
        b.setPadding(dp(c, S4), dp(c, 10), dp(c, S4), dp(c, 10));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(c, 1), primary ? ACCENT : 0x66000000);
        b.setBackground(gd);
        return b;
    }

    /** 编号行：01 + 主标题 + 右侧等宽说明。 */
    public static LinearLayout numberedRow(Context c, int index, String title, String meta) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, S1), dp(c, S3), dp(c, S1), dp(c, S3));

        TextView no = new TextView(c);
        no.setText(String.format(java.util.Locale.US, "%02d", index));
        no.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        no.setTypeface(Typeface.MONOSPACE);
        no.setTextColor(CAPTION);
        no.setPadding(0, 0, dp(c, S3), 0);
        row.addView(no);

        TextView t = new TextView(c);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(INK);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(t);

        if (meta != null && !meta.isEmpty()) {
            TextView m = mono(c, meta);
            m.setLetterSpacing(0.16f);
            row.addView(m);
        }
        return row;
    }

    public static LinearLayout empty(Context c, String text) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, S1), dp(c, S5), dp(c, S1), dp(c, S5));

        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(MUTED);
        t.setLineSpacing(dp(c, 3), 1f);
        box.addView(t);
        return box;
    }

    /** 入场动效：淡入 + 上浮 6dp。 */
    public static void enter(View v) {
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 6));
        v.animate().alpha(1f).translationY(0f).setDuration(T_FADE)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
    }
}

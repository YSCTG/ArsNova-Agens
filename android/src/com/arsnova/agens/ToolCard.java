package com.arsnova.agens;

import android.app.Activity;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * 工具卡片的渲染器。
 *
 * 以前这段是 `MainActivity` 里内联的 30 行：拼 chevron、拼动词、拼细节行。
 * 现在抽出来，并留了一个**样式覆盖点**：插件可以在 manifest 里声明
 *
 * ```json
 * "contributes": {
 *   "toolstyle": [
 *     { "id":"fs", "tool":"fs_write", "label":"写入文件", "icon":"✎", "color":"#2563eb" }
 *   ]
 * }
 * ```
 *
 * 宿主渲染时先问扩展点要样式，拿不到就用内置动词表。
 * 这样"卡片长什么样"是可替换的，同时**布局结构仍由 App 掌握**——
 * 插件能改的是文案、图标、颜色，不是把整行换成任意 View。
 */
public final class ToolCard {

    private ToolCard() {}

    /** 渲染出来的一行，宿主拿这两个 TextView 继续更新（"正在…"→"…了"）。 */
    public static final class Built {
        public final LinearLayout row;
        public final TextView name;
        public final TextView detail;

        Built(LinearLayout row, TextView name, TextView detail) {
            this.row = row;
            this.name = name;
            this.detail = detail;
        }
    }

    /**
     * 造一行工具卡片。
     *
     * @param verb 内置动词（`正在运行命令` / `运行命令`）
     * @param done 是否已完成
     */
    public static Built build(Activity a, String tool, String verb, String detail, boolean done) {
        JSONObject style = Ext.toolStyle(tool);

        String label = style == null ? verb : style.optString("label", verb);
        String icon = style == null ? "" : style.optString("icon", "");
        if (!icon.isEmpty()) label = icon + " " + label;

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, dp(a, 3), dp(a, 6), dp(a, 3));

        // 状态竖线：运行中橙、结束后墨 20%。读作"日志左侧的状态栏"。
        android.view.View tick = new android.view.View(a);
        tick.setBackgroundColor(done ? 0x33000000 : 0xFFE46F24);
        LinearLayout.LayoutParams tickLp = new LinearLayout.LayoutParams(
                Math.max(2, dp(a, 2)), dp(a, 16));
        tickLp.rightMargin = dp(a, 10);
        card.addView(tick, tickLp);

        TextView nm = new TextView(a);
        boolean hasDetail = detail != null && !detail.trim().isEmpty();
        nm.setText((done ? "› " : "▾ ") + label + (hasDetail ? " ·" : ""));
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        nm.setTypeface(android.graphics.Typeface.MONOSPACE);
        nm.setLetterSpacing(0.04f);
        nm.setTextColor(colorFor(a, style, done));
        card.addView(nm);

        TextView dt = new TextView(a);
        dt.setText(detail == null ? "" : detail);
        dt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        dt.setTypeface(android.graphics.Typeface.MONOSPACE);
        dt.setTextColor(a.getColor(R.color.label_tertiary));
        dt.setSingleLine(true);
        dt.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dlp.leftMargin = dp(a, 10);
        card.addView(dt, dlp);

        // 点一下展开/收起：详情行平时是单行省略，展开后最多 8 行
        if (hasDetail) {
            card.setOnClickListener(new android.view.View.OnClickListener() {
                private boolean open;
                @Override public void onClick(android.view.View v) {
                    open = !open;
                    dt.setSingleLine(!open);
                    dt.setMaxLines(open ? 8 : 1);
                    dt.setEllipsize(open ? null : android.text.TextUtils.TruncateAt.MIDDLE);
                    // 展开态给一道橙色描边 + 轻微放大，像"取出档案"
                    try {
                        android.graphics.drawable.GradientDrawable gd =
                                new android.graphics.drawable.GradientDrawable();
                        gd.setColor(0xFFFBFAF8);
                        gd.setCornerRadius(2);
                        gd.setStroke(open ? 2 : 1,
                                open ? 0xFFE46F24 : 0x1A000000);
                        card.setBackground(gd);
                        card.animate().scaleX(open ? 1.01f : 1f)
                                .scaleY(open ? 1.01f : 1f).setDuration(120).start();
                    } catch (Throwable ignored) {}
                }
            });
            card.setClickable(true);
        }

        return new Built(card, nm, dt);
    }

    /** 插件给了颜色就用它，否则沿用内置的两档灰。 */
    private static int colorFor(Activity a, JSONObject style, boolean done) {
        if (style != null) {
            String hex = style.optString("color", "");
            if (hex != null && hex.startsWith("#") && (hex.length() == 7 || hex.length() == 9)) {
                try {
                    return (int) Long.parseLong(hex.substring(1), 16) | (hex.length() == 7 ? 0xFF000000 : 0);
                } catch (Throwable ignored) {}
            }
        }
        return a.getColor(done ? R.color.label_secondary : R.color.label_primary);
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}

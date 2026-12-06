package com.arsnova.agens;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 隔离进程里的插件只能"描述"界面，不能"画"界面。
 *
 * 原因很硬：View 不是 Parcelable，跨进程传不过去。
 * 所以隔离插件的契约是返回一段 JSON（组件树），宿主用自己的原生控件把它画出来。
 *
 * 支持的组件（够用就好，按需再加）：
 *
 *   {"type":"heading","text":"…"}
 *   {"type":"text","text":"…","muted":true}
 *   {"type":"card","title":"…","body":"…","accent":"#E46F24"}
 *   {"type":"list","items":["a","b"]}
 *   {"type":"divider"}
 *
 * 这换来的是：插件进程崩了、乱写文件、起进程，都伤不到主进程。
 */
public final class PageSpec {

    private PageSpec() {}

    public static View render(Context c, JSONObject page) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(c, 18);
        box.setPadding(pad, pad, pad, pad);
        box.setBackgroundColor(0xFFF4F3F1);

        JSONArray comps = page == null ? null : page.optJSONArray("components");
        if (comps == null) {
            box.addView(text(c, "（插件没有给出内容）", 13, 0xFF8A8886, false));
            return box;
        }
        for (int i = 0; i < comps.length(); i++) {
            JSONObject o = comps.optJSONObject(i);
            if (o == null) continue;
            String type = o.optString("type", "");
            if ("heading".equals(type)) {
                box.addView(text(c, o.optString("text", ""), 18, 0xFF1B1B1C, true));
            } else if ("text".equals(type)) {
                box.addView(text(c, o.optString("text", ""),
                        o.optInt("size", 14),
                        o.optBoolean("muted", false) ? 0xFF8A8886 : 0xFF1B1B1C, false));
            } else if ("divider".equals(type)) {
                View line = new View(c);
                line.setBackgroundColor(0xFFE2E0DC);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
                lp.topMargin = dp(c, 10);
                lp.bottomMargin = dp(c, 10);
                box.addView(line, lp);
            } else if ("list".equals(type)) {
                JSONArray items = o.optJSONArray("items");
                if (items != null) for (int j = 0; j < items.length(); j++) {
                    box.addView(text(c, "·  " + items.optString(j, ""), 14, 0xFF1B1B1C, false));
                }
            } else if ("card".equals(type)) {
                LinearLayout card = new LinearLayout(c);
                card.setOrientation(LinearLayout.VERTICAL);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xFFF4F3F1);   // 卡片=纸
                bg.setCornerRadius(dp(c, 8));
                bg.setStroke(Math.max(1, dp(c, 1)), 0xFFE2E0DC);
                card.setBackground(bg);
                int cp = dp(c, 14);
                card.setPadding(cp, cp, cp, cp);
                String title = o.optString("title", "");
                if (!title.isEmpty()) {
                    card.addView(text(c, title, 16, color(o.optString("accent", "#E46F24"), 0xFFE46F24), true));
                }
                String body = o.optString("body", "");
                if (!body.isEmpty()) {
                    TextView b = text(c, body, 13, 0xFF1B1B1C, false);
                    b.setPadding(0, dp(c, 6), 0, 0);
                    card.addView(b);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(c, 8);
                box.addView(card, lp);
            }
        }
        return box;
    }

    private static TextView text(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        int p = dp(c, 4);
        t.setPadding(0, p, 0, p);
        t.setGravity(Gravity.START);
        return t;
    }

    private static int color(String hex, int def) {
        if (hex == null) return def;
        String h = hex.trim();
        if (h.startsWith("#")) h = h.substring(1);
        if (h.length() != 6) return def;
        try { return (int) (0xFF000000L | Long.parseLong(h, 16)); }
        catch (Exception e) { return def; }
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }
}

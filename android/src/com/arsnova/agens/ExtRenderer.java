package com.arsnova.agens;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.ViewGroup;

import org.json.JSONObject;

import java.util.List;

/**
 * 贡献的渲染器：把"扩展点里的贡献"画成界面。
 *
 * 为什么单独一个类：宿主页面（侧栏、设置页）的**行样式不一样**
 * （侧栏是无卡片的行，设置页是卡片内带分隔线的行），如果把渲染循环
 * 各写一遍，两边就会慢慢长歪。这里只保留"遍历 + 定点调用宿主给的行工厂"，
 * 行长什么样由宿主决定。
 *
 * 约定：
 *   - 标签：内置贡献原样显示；插件贡献加 ◈ 前缀，副标题回退到插件 id
 *   - 点击：贡献自带的 Action 负责具体行为；没有 Action 的行不可点
 */
public final class ExtRenderer {

    private ExtRenderer() {}

    /**
     * 宿主提供的行工厂：**由工厂把行加进 parent**。
     *
     * 早先的版本是"工厂返回 View、渲染器负责 addView"，但设置页的行是
     * actionRow 内部自己加进去的，于是只能返回 null 当哑巴值——那种约定
     * 谁看谁糊涂。改成工厂负责挂载之后，两种行样式都自然。
     */
    public interface RowFactory {
        void make(LinearLayout parent, String label, String subtitle,
                  View.OnClickListener onClick);
    }

    /**
     * 把某个扩展点的贡献渲染进 parent。
     *
     * @param divider 是否在行之间插分隔线（设置页卡片用；侧栏不用）
     * @return 渲染了几行（0 表示这个扩展点还没有贡献）
     */
    public static int render(Context c, LinearLayout parent, String point,
                             RowFactory row, boolean divider) {
        List<Ext.Contribution> list = Ext.list(point);
        boolean first = true;
        for (final Ext.Contribution ec : list) {
            if (!first && divider) addDivider(c, parent);
            first = false;

            String label = displayLabel(ec);
            String sub = displaySubtitle(ec);
            View.OnClickListener click = ec.action == null ? null : new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ec.action.run(c, ec.data);
                }
            };
            int before = parent.getChildCount();
            row.make(parent, label, sub, click);
            // 渲染层统一收口：不管哪个页面、哪个插件贡献的行，都套同一套档案板皮肤
            if (parent.getChildCount() > before) {
                skinRow(parent.getChildAt(parent.getChildCount() - 1));
            }
        }
        return list.size();
    }


    /**
     * 档案板行皮肤。
     *
     * 以前每行长什么样由各页面自己决定（设置页一套、侧栏一套、成果物又一套），
     * 所以"统一风格"只能一处一处改。现在统一在这里收口：
     *   · 主标题：14sp，正常字重，深墨色
     *   · 副标题/时间：等宽 9.5sp，字距 0.1，caption 灰
     *   · 行内边距放宽，让发丝线之间有呼吸
     */
    public static void skinRow(View row) {
        if (row == null) return;
        try {
            java.util.List<TextView> texts = new java.util.ArrayList<>();
            collectTexts(row, texts, 0);
            if (!texts.isEmpty()) {
                TextView title = texts.get(0);
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
                title.setLetterSpacing(0.02f);
                // 颜色也收口：手写的行（如「定时任务」）默认是浅灰，
                // 不统一的话看着比插件贡献的行"小一号、淡一层"。
                try {
                    title.setTextColor(row.getContext().getColor(R.color.label_primary));
                } catch (Throwable ignored) {}
            }
            for (int i = 1; i < texts.size(); i++) {
                TextView sub = texts.get(i);
                sub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f);
                sub.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.NORMAL);
                sub.setLetterSpacing(0.1f);
            }
        } catch (Throwable ignored) {}
    }

    private static void collectTexts(View v, java.util.List<TextView> out, int depth) {
        if (v == null || depth > 4 || out.size() >= 4) return;
        if (v instanceof TextView) out.add((TextView) v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectTexts(g.getChildAt(i), out, depth + 1);
        }
    }

    /**
     * 档案板分区标题：中文主字 + 等宽英文副标 + 一道橙色短线。
     * 设置页、侧栏、面板都该用它，而不是各自写一遍大字。
     */
    public static void section(Context c, LinearLayout parent, String zh, String en) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, (int) (18 * c.getResources().getDisplayMetrics().density),
                0, (int) (4 * c.getResources().getDisplayMetrics().density));

        TextView t = new TextView(c);
        t.setText(zh);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
        t.setLetterSpacing(0.16f);
        t.setTextColor(c.getColor(R.color.label_tertiary));
        box.addView(t);

        if (en != null && !en.isEmpty()) {
            TextView e = new TextView(c);
            e.setText(en);
            e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 7.5f);
            e.setTypeface(android.graphics.Typeface.MONOSPACE);
            e.setLetterSpacing(0.26f);
            e.setTextColor(c.getColor(R.color.label_caption));
            e.setPadding(0, (int) (1 * c.getResources().getDisplayMetrics().density), 0, 0);
            box.addView(e);
        }

        View rule = new View(c);
        rule.setBackgroundColor(c.getColor(R.color.accent));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                (int) (26 * c.getResources().getDisplayMetrics().density),
                Math.max(2, (int) (1.6f * c.getResources().getDisplayMetrics().density)));
        rp.topMargin = (int) (6 * c.getResources().getDisplayMetrics().density);
        box.addView(rule, rp);

        parent.addView(box);
    }

    /** 内置贡献用原文；插件贡献带 ◈ 标记，一眼能看出是外来的。 */
    public static String displayLabel(Ext.Contribution ec) {
        return "builtin".equals(ec.pluginId) ? ec.label : ("◈  " + ec.label);
    }

    /** 副标题优先用声明的；插件贡献没写就回退到插件 id。 */
    public static String displaySubtitle(Ext.Contribution ec) {
        if (ec.subtitle != null && !ec.subtitle.isEmpty()) return ec.subtitle;
        return "builtin".equals(ec.pluginId) ? null : ec.pluginId;
    }

    private static void addDivider(Context c, LinearLayout parent) {
        View line = new View(c);
        line.setBackgroundColor(c.getColor(R.color.border_l1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) (0.5f
                * c.getResources().getDisplayMetrics().density)));
        parent.addView(line, lp);
    }

    // ---------------- 宿主动作分发 ----------------

    /** 宿主实现这个接口，声明式贡献就能调用页面里的功能（搜索会话、打开工作区…）。 */
    public interface HostActions {
        void onHostAction(String name, JSONObject data);
    }

    private static HostActions host;
    private static String hostOwner;

    public static void setHost(HostActions h) {
        host = h;
    }

    /**
     * 记下当前宿主的所有者名（页面类名）。
     * 页面销毁时调 {@link #releaseHost()}，把该页面注册的贡献和作用域一起清掉。
     */
    public static void setHostOwner(String owner) {
        hostOwner = owner;
    }

    /** 页面销毁：摘掉宿主回调，并释放它名下的作用域贡献。 */
    public static void releaseHost() {
        host = null;
        if (hostOwner != null) {
            Ext.releaseScope(hostOwner);
            hostOwner = null;
        }
    }

    public static void clearHost(HostActions h) {
        if (host == h) host = null;      // 只清自己设的那个，避免互相踩
    }

    /**
     * 给宿主动作型的贡献用：内置功能注册成贡献后，点击要能回到 Activity 的方法。
     * 用接口而不是把 Activity 塞进贡献，这样贡献可以只注册一次、不持有界面引用。
     */
    public static void dispatch(Context c, String name, JSONObject data) {
        HostActions h = host;
        if (h != null) {
            try {
                h.onHostAction(name, data);
                return;
            } catch (Throwable t) {
                android.util.Log.w("Ext", "宿主动作失败 " + name + ": " + t);
            }
        }
        if (c instanceof Activity) {
            android.widget.Toast.makeText(c, "当前页面不支持这个操作：" + name,
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** 从声明里取宿主动作名。 */
    public static String hostActionName(JSONObject data) {
        JSONObject action = data == null ? null : data.optJSONObject("action");
        return action == null ? "" : action.optString("name", "");
    }
}

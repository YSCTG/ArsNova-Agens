package com.arsnova.agens;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 定时任务：从设置里独立出来的页面。
 *
 * 为什么独立：定时任务不是"配置"，是每天要看的东西——放在抽屉里直达，
 * 比"设置 → 往下滚 → 定时任务"少两步。设置页里那一块也随之删除，
 * 避免同一个功能两套入口。
 *
 * 版式沿用档案板：暖白纸、等宽读数、发丝线、描边按钮。
 */
public class ScheduleActivity extends Activity {

    private static final int PAPER = 0xFFF4F3F1;
    private static final int INK = 0xFF1B1B1C;
    private static final int MUTED = 0xFF8A8A8E;
    private static final int CAPTION = 0xFFA9A9AD;
    private static final int ACCENT = 0xFFE46F24;
    private static final int HAIR = 0x14000000;

    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(PAPER);
        getWindow().setNavigationBarColor(PAPER);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        root.setPadding(dp(22), dp(24), dp(22), dp(16));

        root.addView(Skin.header(this, "定时任务", "SCHEDULED TASKS", "CRON · INTERVAL"));

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.END);
        foot.setPadding(0, dp(10), 0, 0);

        TextView addBtn = Skin.button(this, "新建  ADD", true);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askNew(); }
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.leftMargin = dp(10);
        foot.addView(addBtn, addLp);

        TextView backBtn = Skin.button(this, "返回  BACK", false);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backLp.leftMargin = dp(10);
        foot.addView(backBtn, backLp);
        root.addView(foot);

        setContentView(root);
        render();
    }

    @Override protected void onResume() { super.onResume(); render(); }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        List<Schedule.Task> all = Schedule.list(this);
        if (all.isEmpty()) {
            list.addView(Skin.empty(this, "还没有定时任务。\n新建后，到点会在后台跑，结果发到通知栏。"));
            return;
        }
        for (int i = 0; i < all.size(); i++) {
            final Schedule.Task task = all.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(13), dp(2), dp(13));

            TextView no = new TextView(this);
            no.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            no.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            no.setTypeface(Typeface.MONOSPACE);
            no.setTextColor(ACCENT);
            no.setPadding(0, 0, dp(12), 0);
            row.addView(no);

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText(task.name == null || task.name.isEmpty() ? "未命名" : task.name);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTextColor(INK);
            mid.addView(name);

            TextView meta = new TextView(this);
            String when = (task.cron != null && !task.cron.isEmpty())
                    ? task.cron : ("每 " + task.intervalMin + " 分钟");
            meta.setText(when + " · " + task.prompt);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            meta.setTypeface(Typeface.MONOSPACE);
            meta.setLetterSpacing(0.06f);
            meta.setTextColor(MUTED);
            meta.setPadding(0, dp(2), 0, 0);
            mid.addView(meta);
            row.addView(mid);

            TextView del = new TextView(this);
            del.setText("删除");
            del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            del.setTextColor(0xFFC0392B);
            del.setPadding(dp(10), dp(8), dp(10), dp(8));
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Schedule.remove(ScheduleActivity.this, task.id);
                    render();
                }
            });
            row.addView(del);

            list.addView(row);
            View hair = Skin.dashed(this);
            list.addView(hair, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(2, dp(1))));
        }
    }

    private void askNew() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        final EditText name = field(box, "名称，例如 早报");
        final EditText prompt = field(box, "要它做的事，例如 汇总今天的工作区改动");
        final EditText every = field(box, "间隔分钟，例如 60");

        DossierDialog.build(this, "新建定时任务", "NEW SCHEDULE", box, "取消", "创建")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        String n = name.getText().toString().trim();
                        String p = prompt.getText().toString().trim();
                        int min = 60;
                        try { min = Integer.parseInt(every.getText().toString().trim()); }
                        catch (Throwable ignored) {}
                        if (p.isEmpty()) return;
                        Schedule.add(ScheduleActivity.this,
                                n.isEmpty() ? "未命名" : n, p, Math.max(1, min));
                        render();
                    }
                })
                .show();
    }

    private EditText field(LinearLayout parent, String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        e.setTextColor(INK);
        e.setHintTextColor(CAPTION);
        e.setBackgroundColor(0x00000000);
        e.setPadding(0, dp(10), 0, dp(8));
        parent.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View hair = new View(this);
        hair.setBackgroundColor(0x33000000);
        parent.addView(hair, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return e;
    }

    private TextView btn(String label, boolean primary, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        b.setTypeface(Typeface.MONOSPACE);
        b.setLetterSpacing(0.16f);
        b.setTextColor(primary ? ACCENT : INK);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0x00000000);
        gd.setStroke(dp(1), primary ? ACCENT : 0x66000000);
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(10);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

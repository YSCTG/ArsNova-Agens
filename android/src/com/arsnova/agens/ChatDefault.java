package com.arsnova.agens;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 聊天外壳的宿主最小实现。
 *
 * 只在 chat 包没装载/关掉时用：样式从简，保证界面不空、输入可用。
 * 正常情况走包里的实现（配色、气泡形状、输入坞都在那边）。
 */
public class ChatDefault implements ChatUi {

    public ChatUi.ThinkingBlock thinkingBlock(Context c, ChatUi.ThinkingCtx ctx) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView head = new TextView(c);
        head.setText("▾ 正在分析请求");
        TextView body = new TextView(c);
        body.setVisibility(View.GONE);
        box.addView(head);
        box.addView(body);
        ChatUi.ThinkingBlock out = new ChatUi.ThinkingBlock();
        out.view = box; out.head = head; out.body = body;
        return out;
    }

    public ChatUi.StatusBar statusBar(Context c, ChatUi.StatusBarCtx ctx) {
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        ChatUi.StatusBar out = new ChatUi.StatusBar();
        out.root = bar;
        out.ctx = ctx.flat("上下文 —");   bar.addView(out.ctx);
        out.hit = ctx.flat("缓存命中 —");  bar.addView(out.hit);
        out.speed = ctx.flat("— tok/s");   bar.addView(out.speed);
        out.agents = ctx.flat("");         bar.addView(out.agents);
        out.battery = ctx.flat(ctx.batteryLabel()); bar.addView(out.battery);
        out.ticks = new LinearLayout(c);
        return out;
    }

    public View errorRow(Context c, String msg, ChatUi.RowCtx ctx) {
        TextView t = new TextView(c);
        t.setText("错误 · " + msg);
        t.setTextColor(0xFFC04040);
        return t;
    }

    public View noticeRow(Context c, String text, ChatUi.RowCtx ctx) {
        TextView t = new TextView(c);
        t.setText(text);
        return t;
    }

    /** 兜底顶栏：一个标题。真正的样子在 chat 包里。 */
    public ChatUi.TopBar topBar(Context c, ChatUi.TopBarCtx ctx) {
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(ctx.dp(20), ctx.dp(14), ctx.dp(20), ctx.dp(6));
        TextView t = new TextView(c);
        t.setText("ArsNova Agens");
        t.setTextColor(Skin.ui(c).ink());
        header.addView(t);
        ChatUi.TopBar out = new ChatUi.TopBar();
        out.root = header;
        out.title = t;
        out.rev = new TextView(c);
        return out;
    }

    /** 兜底措辞：不分类，统一一个说法。 */
    public String verbOf(String tool, boolean done) { return done ? "调用了工具" : "正在调用工具"; }

    /** 兜底空状态：一行标题。真正的样子在 chat 包里。 */
    public View emptyState(Context c, ChatUi.EmptyCtx ctx) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p2 = ctx.dp(24);
        box.setPadding(p2, p2, p2, p2);
        TextView tv = new TextView(c);
        tv.setText("ArsNova Agens");
        tv.setTextColor(Skin.ui(c).ink());
        box.addView(tv);
        box.setTag("empty");
        return box;
    }

    /** 兜底卡片：名字 + 大小 + 点击打开。真正的样子在 chat 包里。 */
    public View fileCard(Context c, java.io.File f, ChatUi.FileCtx ctx) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p2 = ctx.dp(10);
        box.setPadding(p2, p2, p2, p2);
        TextView tv = new TextView(c);
        tv.setText(f == null ? "（文件）" : f.getName());
        tv.setTextColor(Skin.ui(c).ink());
        box.addView(tv);
        if (f != null) box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { }
        });
        return box;
    }

    public View userBubble(Context c, String text, String timeLabel) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.END);
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(Skin.ui(c).ink());
        tv.setBackground(new Skin.CardDrawable(c, false));
        int p = dp(c, 10);
        tv.setPadding(p, p, p, p);
        box.addView(tv);
        return box;
    }

    public AssistantBlock assistantBlock(Context c) {
        TextView tv = new TextView(c);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(Skin.ui(c).ink());
        tv.setTextIsSelectable(true);
        return new AssistantBlock(tv, tv);
    }

    public ComposerBlock composer(Context c, final Callbacks cb) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setBackground(new Skin.CardDrawable(c, false));

        EditText input = new EditText(c);
        input.setHint("说点什么…");
        input.setBackground(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        box.addView(input, lp);

        TextView tier = new TextView(c);
        tier.setText(cb.tierLabel());
        TextView meta = new TextView(c);
        meta.setText(cb.modelLabel());
        TextView send = new TextView(c);
        send.setText(cb.running() ? "■" : "↑");
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (cb.running()) cb.onStop(); else cb.onSend();
            }
        });
        box.addView(tier);
        box.addView(meta);
        box.addView(send);
        return new ComposerBlock(box, input, send, tier, meta);
    }

    protected static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}

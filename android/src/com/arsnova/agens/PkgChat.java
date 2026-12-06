package com.arsnova.agens;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 包：聊天外壳。
 *
 * 用户气泡这块以前是 MainActivity 里拼的（约 60 行），现在由这个包提供。
 * 宿主只说"来一个用户气泡，内容是这句"，怎么画由包决定——
 * 这就是"外壳也能是包"的最小形态：想换气泡样式，换这个包的实现即可。
 *
 * 助手气泡与输入条还在宿主：它们和流式回调、发送按钮状态绑得紧，
 * 拆出来需要先定义回调契约，属于下一层的事，不做在这里。
 */
public final class PkgChat {

    private PkgChat() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("chat", "聊天外观");
        p.label = "聊天外观";
        p.hint = "气泡形状与输入坞（关掉用内置简版）";
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.services.add(new Kernel.Service("chat", new Impl()));
        Kernel.register(p);
    }

    /** 取聊天外观；包关掉时用内置默认，界面不会崩。 */
    public static ChatUi of(Context c) {
        Object s = Kernel.service(c, "chat");
        return s instanceof ChatUi ? (ChatUi) s : new Impl();
    }

    static final class Impl implements ChatUi {
        public View userBubble(Context c, String text, String timeLabel) {
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            int maxW = (int) (screenW * 0.86f) - dp(c, 40);

            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);

            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);

            TextView bubble = new TextView(c);
            bubble.setText(text);
            bubble.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            bubble.setTextColor(Skin.PAPER);
            bubble.setLineSpacing(dp(c, 5), 1f);
            Ui ui = Skin.ui(c);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Skin.INK);
            bg.setCornerRadius(dp(c, ui.bubbleRadiusDp()));
            bubble.setBackground(bg);
            bubble.setPadding(dp(c, ui.bubblePadXDp()), dp(c, ui.bubblePadYDp()),
                    dp(c, ui.bubblePadXDp()), dp(c, ui.bubblePadYDp()));
            bubble.setTextIsSelectable(true);
            bubble.setMaxWidth(maxW);
            row.addView(bubble, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setTag("user");
            box.addView(row);

            // 气泡下面一行小字：时间 + 复制（和桌面版同排法）
            LinearLayout meta = new LinearLayout(c);
            meta.setOrientation(LinearLayout.HORIZONTAL);
            meta.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = dp(c, 4);

            TextView time = new TextView(c);
            time.setText(timeLabel);
            time.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            time.setTextColor(c.getColor(R.color.label_caption));
            meta.addView(time);

            TextView copy = new TextView(c);
            copy.setText("⧉");
            copy.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
            copy.setTextColor(c.getColor(R.color.label_caption));
            LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            copyLp.leftMargin = dp(c, 10);
            meta.addView(copy, copyLp);
            copy.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("text", text));
                }
            });
            box.addView(meta);
            return box;
        }

        public AssistantBlock assistantBlock(Context c) {
            android.widget.TextView tv = new android.widget.TextView(c);
            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
            tv.setTextColor(c.getColor(R.color.label_primary));
            tv.setLineSpacing(dp(c, 5), 1f);
            tv.setTextIsSelectable(true);

            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);

            // 助手回复：橙色起始线 + 等宽落款，读作"档案条目"
            LinearLayout cap = new LinearLayout(c);
            cap.setOrientation(LinearLayout.HORIZONTAL);
            cap.setGravity(Gravity.CENTER_VERTICAL);
            cap.setPadding(0, 0, 0, dp(c, 6));
            View capRule = new View(c);
            capRule.setBackgroundColor(Skin.ACCENT);
            cap.addView(capRule, new LinearLayout.LayoutParams(Math.max(2, dp(c, 2)), dp(c, 12)));
            android.widget.TextView capText = Skin.mono(c, "AGENS · OUTPUT");
            capText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 7.5f);
            capText.setPadding(dp(c, 8), 0, 0, 0);
            cap.addView(capText);
            box.addView(cap);
            box.addView(tv);
            return new AssistantBlock(box, tv);
        }

        /** 输入区：形状、排布、按钮都由包画；动作交给宿主。 */
        public ComposerBlock composer(Context c, final Callbacks cb) {
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(new Skin.CardDrawable(c, false));
            box.setPadding(dp(c, 12), dp(c, 8), dp(c, 10), dp(c, 8));

            android.widget.EditText input = new android.widget.EditText(c);
            input.setBackground(null);
            input.setHint("说点什么…");
            input.setHintTextColor(c.getColor(R.color.label_caption));
            input.setTextColor(c.getColor(R.color.label_primary));
            input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
            input.setLineSpacing(dp(c, 4), 1f);
            input.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
            input.setMaxLines(5);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
            box.addView(input);

            LinearLayout tools = new LinearLayout(c);
            tools.setOrientation(LinearLayout.HORIZONTAL);
            tools.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            toolsLp.topMargin = dp(c, 4);

            TextView plus = new TextView(c);
            plus.setText("+");
            plus.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
            plus.setTextColor(c.getColor(R.color.label_secondary));
            plus.setGravity(Gravity.CENTER);
            tools.addView(plus, new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32)));
            plus.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.onAttach(); }
            });

            TextView tier = new TextView(c);
            tier.setText(cb.tierLabel() + " ▾");
            tier.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            tier.setTextColor(c.getColor(R.color.label_tertiary));
            tier.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
            tier.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.onTier(); }
            });
            // 注意：这个胶囊创建但不放进布局。旧版就是这样——注释里写着
            // "原本显示工作区名，放在输入区容易被当成权限开关，去掉"。
            // 展示出来会改变观感，所以只保留句柄。

            View gap = new View(c);
            tools.addView(gap, new LinearLayout.LayoutParams(0, dp(c, 1), 1f));

            TextView meta = new TextView(c);
            meta.setText(cb.modelLabel() + " ▾");
            meta.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            meta.setTextColor(c.getColor(R.color.label_tertiary));
            meta.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
            meta.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { cb.onSettings(); }
            });
            LinearLayout.LayoutParams epLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            epLp.rightMargin = dp(c, 8);
            tools.addView(meta, epLp);

            TextView send = new TextView(c);
            send.setText("↑");
            send.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
            send.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            send.setGravity(Gravity.CENTER);
            send.setTextColor(0xFFFFFFFF);
            send.setBackgroundResource(R.drawable.bg_send);
            tools.addView(send, new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));
            send.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (cb.running()) cb.onStop(); else cb.onSend();
                }
            });

            box.addView(tools, toolsLp);
            return new ComposerBlock(box, input, send, tier, meta);
        }

        private static int dp(Context c, int v) {
            return (int) (v * c.getResources().getDisplayMetrics().density);
        }
    }
}

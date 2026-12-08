package com.arsnova.agens;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import java.io.File;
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


    public View errorRow(Context c, String msg, ChatUi.RowCtx ctx) {
        TextView t = new TextView(c);
        t.setText("错误 · " + msg);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(c.getColor(R.color.danger));
        t.setBackgroundResource(R.drawable.bg_card);
        t.setPadding(ctx.dp(11), ctx.dp(8), ctx.dp(11), ctx.dp(8));
        t.setTextIsSelectable(true);
        return t;
    }

    public View noticeRow(Context c, String text, ChatUi.RowCtx ctx) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextColor(c.getColor(R.color.label_caption));
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(0, ctx.dp(2), 0, ctx.dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = ctx.dp(10);
        t.setLayoutParams(lp);
        return t;
    }

    public ChatUi.ThinkingBlock thinkingBlock(Context c, ChatUi.ThinkingCtx ctx) {
        LinearLayout thinkingBlock = new LinearLayout(c);
        thinkingBlock.setOrientation(LinearLayout.VERTICAL);

        TextView head = new TextView(c);
        // 和「执行了命令」同一层级：同样的字号、颜色和留白
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        head.setTextColor(c.getColor(R.color.label_secondary));
        head.setText("▾ 正在分析请求");
        head.setPadding(0, ctx.dp(4), 0, ctx.dp(4));
        head.setTag("head");

        View rule = new View(c);
        rule.setBackgroundColor(0x00000000);   // 不再画分隔线（命令行也没有）

        TextView body = new TextView(c);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        body.setTextColor(c.getColor(R.color.label_tertiary));
        body.setLineSpacing(ctx.dp(4), 1f);
        body.setPadding(ctx.dp(2), ctx.dp(8), ctx.dp(2), ctx.dp(6));
        body.setTag("body");
        body.setVisibility(View.GONE);

        thinkingBlock.addView(head);
        thinkingBlock.addView(rule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(1)));
        thinkingBlock.addView(body);

        // 直接把监听挂在 head 上：用户点的就是这一行字。
        // 之前只挂在容器上，而 body 是 setTextIsSelectable 的（会吃掉触摸），
        // 容器经常收不到点击。
        final TextView fHead = head;
        final TextView fBody = body;
        View.OnClickListener toggle = new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean show = fBody.getVisibility() != View.VISIBLE;
                fBody.setVisibility(show ? View.VISIBLE : View.GONE);
                ctx.onToggle(show);
                // 统一成 chevron 前缀（和「执行了命令」一致），不再挂"展开/收起"字样
                String base = fHead.getText().toString();
                if (base.startsWith("▾ ") || base.startsWith("▸ ")) base = base.substring(2);
                fHead.setText((show ? "▾ " : "▸ ") + base);
                android.util.Log.i("ARN", "think toggle show=" + show
                        + " bodyLen=" + fBody.getText().length());
                if (show) {
                    // 关键：展开的原文在这一块里，不能滚到底（滚到底就把它挤出屏幕，
                    // 看起来就像"点了没反应"）。让 body 自己请求进入可视区。
                    fBody.post(new Runnable() {
                        @Override public void run() {
                            fBody.requestRectangleOnScreen(new android.graphics.Rect(
                                    0, 0, Math.max(1, fBody.getWidth()),
                                    Math.max(1, fBody.getHeight())), true);
                        }
                    });
                }
            }
        };
        head.setOnClickListener(toggle);
        thinkingBlock.setOnClickListener(toggle);

        

        ChatUi.ThinkingBlock out = new ChatUi.ThinkingBlock();
        out.view = thinkingBlock;
        out.head = head;
        out.body = body;
        return out;
    }

    public ChatUi.StatusBar statusBar(Context c, ChatUi.StatusBarCtx ctx) {
        // 原来是宿主字段，搬过来就是局部变量
        LinearLayout ctxTicks;
        TextView chipCtx, chipHit, chipSpeed, chipAgents, chipBattery;
        LinearLayout barOuter = new LinearLayout(c);
        barOuter.setOrientation(LinearLayout.HORIZONTAL);
        barOuter.setGravity(Gravity.CENTER_VERTICAL);
        barOuter.setPadding(ctx.dp(16), ctx.dp(2), ctx.dp(8), ctx.dp(6));

        android.widget.HorizontalScrollView barScroll = new android.widget.HorizontalScrollView(c);
        barScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        // 档案式刻度条：24 格，橙色段长度 = 上下文占用。
        // 和启动动画底那排进度刻度同一语法，不是普通的文字标签。
        ctxTicks = new LinearLayout(c);
        ctxTicks.setOrientation(LinearLayout.HORIZONTAL);
        ctxTicks.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 24; i++) {
            View tick = new View(c);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ctx.dp(2), ctx.dp(7));
            tlp.rightMargin = ctx.dp(2);
            tick.setLayoutParams(tlp);
            tick.setBackgroundColor(0x22000000);
            ctxTicks.addView(tick);
        }
        LinearLayout.LayoutParams ticksLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ticksLp.rightMargin = ctx.dp(10);
        bar.addView(ctxTicks, ticksLp);

        chipCtx = ctx.flat("上下文 —");
        bar.addView(chipCtx);

        chipHit = ctx.flat("缓存命中 —");
        bar.addView(chipHit);

        chipSpeed = ctx.flat("— tok/s");
        chipSpeed.setVisibility(View.GONE);
        bar.addView(chipSpeed);

        chipAgents = ctx.flat("");
        chipAgents.setVisibility(View.GONE);
        bar.addView(chipAgents);

        chipBattery = ctx.flat(ctx.batteryLabel());
        bar.addView(chipBattery);

        // 包贡献的状态位：谁想让顶栏出现"电脑在线 / 索引中"这类小字，
        // 就往 Ext.STATUS 里注册一条，宿主只负责画 —— 不用改这里。
        try {
            for (Ext.Contribution cbi : Ext.list(Ext.STATUS)) {
                if (cbi == null) continue;
                final String label = cbi.label == null ? "" : cbi.label;
                String val = cbi.subtitle == null ? "" : cbi.subtitle;
                if (label.isEmpty() && val.isEmpty()) continue;
                TextView st = ctx.flat(val.isEmpty() ? label : label + " " + val);
                bar.addView(st);
            }
        } catch (Throwable ignored) {}

        barScroll.addView(bar);
        barOuter.addView(barScroll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 工作区胶囊已去掉：内置工作区就叫「完全权限」，摆在输入区会被误认成权限开关。
        // 切换入口在抽屉的「切换 / 新建工作区」。

        // 桌面版右下角没有齿轮；设置入口在抽屉里（见 openDrawer）

        ChatUi.StatusBar out = new ChatUi.StatusBar();
        out.root = barOuter;
        out.ticks = ctxTicks;
        out.ctx = chipCtx;
        out.hit = chipHit;
        out.speed = chipSpeed;
        out.agents = chipAgents;
        out.battery = chipBattery;
        return out;
    }

    public ChatUi.TopBar topBar(Context c, ChatUi.TopBarCtx ctx) {
        // 原来是宿主字段，搬过来就是局部变量
        TextView headerTitle;
        TextView headerRev;
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(ctx.dp(20), ctx.dp(14), ctx.dp(20), ctx.dp(6));

        TextView menuBtn = new TextView(c);
        menuBtn.setText("☰");
        menuBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        menuBtn.setTextColor(c.getColor(R.color.label_secondary));
        menuBtn.setPadding(0, 0, ctx.dp(14), 0);
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ctx.openDrawer(); }
        });
        header.addView(menuBtn);

        headerTitle = new TextView(c);
        headerTitle.setText("ArsNova Agens");
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        headerTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        headerTitle.setLetterSpacing(0.04f);
        headerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        headerTitle.setLetterSpacing(0.08f);
        headerTitle.setTextColor(c.getColor(R.color.label_primary));
        // 档案式读数行：REV + 当前会话，等宽、次级色，贴在标题下方
        headerRev = new TextView(c);
        headerRev.setText("REV 0.1.0 · SESSION");
        headerRev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
        headerRev.setTypeface(android.graphics.Typeface.MONOSPACE);
        headerRev.setLetterSpacing(0.2f);
        headerRev.setTextColor(c.getColor(R.color.label_caption));
        headerRev.setPadding(0, ctx.dp(1), 0, 0);
        // 读数行必须单行：会话名长的时候不能换行把标题挤成两行
        headerRev.setSingleLine(true);
        headerRev.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout titleBox = new LinearLayout(c);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.addView(headerTitle);
        titleBox.addView(headerRev);
        header.addView(titleBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View spacer = new View(c);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        // 新会话挪到右上角：原来挤在底栏最右、字号最小，最难找
        TextView newBtn = new TextView(c);
        newBtn.setText("＋");
        newBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        newBtn.setTextColor(c.getColor(R.color.label_primary));
        newBtn.setGravity(Gravity.CENTER);
        newBtn.setPadding(ctx.dp(16), ctx.dp(2), ctx.dp(2), ctx.dp(8));
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ctx.newSession(); }
        });
        header.addView(newBtn);

        // 设过 key 之后没有入口改：长按表头重新打开设置
        header.setLongClickable(true);
        header.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                ctx.changeKey();
                return true;
            }
        });

        ChatUi.TopBar out = new ChatUi.TopBar();
        out.root = header;
        out.title = headerTitle;
        out.rev = headerRev;
        return out;
    }

    public String verbOf(String tool, boolean done) {
        String a, b;
        if (tool == null) { a = "正在调用工具"; b = "调用了工具"; }
        else if ("sh".equals(tool)) { a = "正在运行命令"; b = "运行命令"; }
        else if ("python".equals(tool)) { a = "正在运行 Python"; b = "运行 Python"; }
        else if ("fs_read".equals(tool) || "fs_list".equals(tool)
                || "fs_glob".equals(tool) || "fs_grep".equals(tool)) { a = "正在读取"; b = "读取"; }
        else if ("fs_edit".equals(tool)) { a = "正在编辑"; b = "编辑"; }
        else if ("fs_write".equals(tool)) { a = "正在写入"; b = "写入"; }
        else if ("web_search".equals(tool)) { a = "正在搜索网页"; b = "搜索了网页"; }
        else if ("net_fetch".equals(tool)) { a = "正在抓取网页"; b = "抓取了网页"; }
        else if ("screenshot".equals(tool)) { a = "正在读取图片"; b = "已读取图片"; }
        else if ("ui_dump".equals(tool)) { a = "正在查看界面"; b = "查看了界面"; }
        else if ("ui_tap".equals(tool)) { a = "正在点击"; b = "点击了"; }
        else if ("ui_type".equals(tool)) { a = "正在输入文字"; b = "已输入文字"; }
        else if ("subagent".equals(tool)) { a = "正在派子智能体"; b = "派出了子智能体"; }
        else if ("loop".equals(tool)) { a = "正在循环"; b = "循环"; }
        else if (tool.startsWith("team_")) { a = "正在调度团队"; b = "调度团队"; }
        else if ("skill".equals(tool)) { a = "正在读技能"; b = "读取技能"; }
        else if ("render".equals(tool)) { a = "正在渲染"; b = "渲染"; }
        else if ("mcp".equals(tool)) { a = "正在调用 MCP"; b = "调用 MCP"; }
        else if (tool.startsWith("app_")) { a = "正在操作应用"; b = "操作应用"; }
        else if (tool.startsWith("clip_")) { a = "正在读写剪贴板"; b = "读写剪贴板"; }
        else if ("notify".equals(tool)) { a = "正在发通知"; b = "发通知"; }
        else if (tool.startsWith("dev_")) { a = "正在诊断"; b = "诊断"; }
        else if (tool.startsWith("office_")) { a = "正在处理文档"; b = "处理文档"; }
        else { a = "正在调用工具"; b = "调用了工具"; }
        return done ? b : a;
    }

    public View emptyState(Context c, ChatUi.EmptyCtx ctx) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(ctx.dp(6), ctx.dp(72), ctx.dp(6), ctx.dp(20));
        box.setTag("empty");

        TextView w = new TextView(c);
        w.setText("ArsNova Agens");
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        w.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        w.setLetterSpacing(0.08f);
        w.setTextColor(c.getColor(R.color.label_primary));
        w.setPadding(0, 0, 0, ctx.dp(4));
        box.addView(w);

        TextView sub = new TextView(c);
        sub.setText("AGENT THAT WORKS ON YOUR PHONE");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        sub.setTypeface(android.graphics.Typeface.MONOSPACE);
        sub.setLetterSpacing(0.28f);
        sub.setTextColor(c.getColor(R.color.label_caption));
        sub.setPadding(0, ctx.dp(4), 0, ctx.dp(22));
        box.addView(sub);

        // 一道刻度：把"测量"这个母题带进首屏
        Skin.TicksView ticks = new Skin.TicksView(c);
        ticks.setTotal(28);
        ticks.setRatio(0.32f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(14));
        tlp.bottomMargin = ctx.dp(10);
        box.addView(ticks, tlp);

        View rule = new View(c);
        rule.setBackgroundColor(0x1A000000);
        box.addView(rule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ctx.dp(1))));

        String[] hints = {
                "看看当前屏幕上有什么",
                "在工作区写个 hello.py",
                "用 net_fetch 抓一下 example.com",
        };
        int hintNo = 0;
        for (final String h : hints) {
            hintNo++;
            LinearLayout rowH = new LinearLayout(c);
            rowH.setOrientation(LinearLayout.HORIZONTAL);
            rowH.setGravity(Gravity.CENTER_VERTICAL);
            rowH.setPadding(ctx.dp(2), ctx.dp(14), ctx.dp(2), ctx.dp(14));

            TextView idx = new TextView(c);
            idx.setText(String.format(java.util.Locale.US, "%02d", hintNo));
            idx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            idx.setTypeface(android.graphics.Typeface.MONOSPACE);
            idx.setTextColor(Skin.ACCENT);
            idx.setPadding(0, 0, ctx.dp(14), 0);
            rowH.addView(idx);

            TextView t = new TextView(c);
            t.setText(h);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            t.setTextColor(c.getColor(R.color.label_secondary));
            t.setBackground(null);
            rowH.addView(t);
            rowH.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    ctx.fillInput(h);
                }
            });
            box.addView(rowH, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View hz = new View(c);
            hz.setBackgroundColor(0x14000000);
            box.addView(hz, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ctx.dp(1))));
        }
        return box;
    }

    public View fileCard(Context c, final File f, ChatUi.FileCtx ctx) {
        final LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_input);
        card.setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setBackgroundColor(0x00000000);

        String lower = f.getName().toLowerCase();
        boolean image = lower.endsWith(".png") || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg") || lower.endsWith(".webp");
        boolean pdf = lower.endsWith(".pdf");
        boolean audio = lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".m4a")
                || lower.endsWith(".ogg") || lower.endsWith(".aac") || lower.endsWith(".flac");
        boolean video = lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".3gp")
                || lower.endsWith(".mkv");
        boolean html = lower.endsWith(".html") || lower.endsWith(".htm");
        String sz = f.length() < 1024 ? (f.length() + " B")
                : String.format("%.1f KB", f.length() / 1024.0);

        TextView icon = new TextView(c);
        icon.setPadding(0, 0, ctx.dp(4), 0);
        icon.setText(image ? "🖼" : audio ? "🎵" : video ? "🎬" : html ? "🌐" : "📄");
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        head.addView(icon);

        TextView name = new TextView(c);
        name.setText("  " + f.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextColor(c.getColor(R.color.label_primary));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        head.addView(name, nlp);

        final TextView toggle = new TextView(c);
        toggle.setText(sz + "  ▾");
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        // 夜间主题里 brand_fg 是近黑 #0F1115，压在深色卡片上等于看不见
        toggle.setTextColor(c.getColor(R.color.label_secondary));
        head.addView(toggle);

        card.addView(head);

        // APK 单独给一排按钮：卡片上如果只有"点标题打开"，用户根本不知道能装
        if (lower.endsWith(".apk")) {
            LinearLayout apkRow = new LinearLayout(c);
            apkRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arp.topMargin = ctx.dp(8);

            TextView inst = new TextView(c);
            inst.setText("安装 APK");
            inst.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            inst.setTextColor(c.getColor(R.color.accent));
            inst.setPadding(ctx.dp(14), ctx.dp(7), ctx.dp(14), ctx.dp(7));
            inst.setBackgroundResource(R.drawable.bg_chip);
            inst.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.install(c, f);
                    if (err != null) ctx.toast(err);
                }
            });
            apkRow.addView(inst);

            TextView share = new TextView(c);
            share.setText("分享");
            share.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            share.setTextColor(c.getColor(R.color.label_secondary));
            share.setPadding(ctx.dp(14), ctx.dp(7), ctx.dp(14), ctx.dp(7));
            share.setBackgroundResource(R.drawable.bg_chip);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = ctx.dp(8);
            share.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.share(c, f);
                    if (err != null) ctx.toast(err);
                }
            });
            apkRow.addView(share, slp);
            card.addView(apkRow, arp);
        }

        final LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = ctx.dp(8);
        card.addView(body, blp);

        final boolean isImage = image;
        final boolean isPdf = pdf;
        final boolean isAudio = audio;
        final boolean isVideo = video;
        final boolean isHtml = html;
        final String sizeText = sz;
        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                ctx.open(f);      // 点文件名 → 交给系统应用打开
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = body.getVisibility() != View.VISIBLE;
                if (open && body.getChildCount() == 0) fillFileBody(c, ctx, body, f, isImage, isPdf, isAudio, isVideo, isHtml);
                body.setVisibility(open ? View.VISIBLE : View.GONE);
                toggle.setText(sizeText + (open ? "  ▴" : "  ▾"));
            }
        });
        return card;
    }

    private void fillFileBody(Context c, ChatUi.FileCtx ctx, LinearLayout body, File f, boolean image,
                              boolean pdf, boolean audio, boolean video, boolean html) {
            // 文档类（docx/xlsx/pdf/pptx）先用本地渲染器画出来
            if (WebOffice.canRender(f.getName())) {
                View rendered = WebOffice.build(c, f);
                if (rendered != null) {
                    body.addView(rendered, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(460)));
                    TextView tip2 = new TextView(c);
                    tip2.setText("（本地渲染 · 点标题可用系统应用打开）");
                    tip2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    tip2.setTextColor(c.getColor(R.color.label_tertiary));
                    body.addView(tip2);
                    return;
                }
            }

        try {
            if (html) {
                // HTML 直接在内嵌 WebView 里渲染，带 JS
                android.webkit.WebView wv = new android.webkit.WebView(c);
                wv.getSettings().setJavaScriptEnabled(true);
                wv.getSettings().setDomStorageEnabled(true);
                wv.setBackgroundColor(0xFFF4F3F1);
                wv.loadUrl("file://" + f.getAbsolutePath());
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(360));
                body.addView(wv, wlp);
                TextView tip = new TextView(c);
                tip.setText("（内嵌渲染 · 点标题可用浏览器打开）");
                tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tip.setTextColor(c.getColor(R.color.label_tertiary));
                body.addView(tip);
                return;
            }
            if (audio) {
                final android.media.MediaPlayer mp = new android.media.MediaPlayer();
                mp.setDataSource(f.getAbsolutePath());
                mp.prepare();
                int dur = mp.getDuration() / 1000;
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                final TextView play = new TextView(c);
                play.setText("▶  播放");
                play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                play.setTextColor(c.getColor(R.color.brand_fg));
                play.setBackgroundResource(R.drawable.bg_chip);
                play.setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8));
                final android.media.MediaPlayer player = mp;
                play.setOnClickListener(new View.OnClickListener() {
                    boolean on;
                    @Override public void onClick(View v) {
                        try {
                            if (player.isPlaying()) { player.pause(); play.setText("▶  播放"); }
                            else { player.start(); play.setText("⏸  暂停"); }
                        } catch (Throwable ignored) {}
                    }
                });
                row.addView(play);
                TextView info = new TextView(c);
                info.setText("   时长 " + (dur / 60) + ":" + String.format("%02d", dur % 60)
                        + " · " + (f.length() / 1024) + " KB");
                info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                info.setTextColor(c.getColor(R.color.label_tertiary));
                row.addView(info);
                body.addView(row);
                return;
            }
            if (video) {
                // 先把第一帧当封面显示：否则卡片里是一块空白，用户不知道这是个视频
                try {
                    android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
                    mr.setDataSource(f.getAbsolutePath());
                    android.graphics.Bitmap frame = mr.getFrameAtTime(0);
                    mr.release();
                    if (frame != null) {
                        android.widget.ImageView poster = new android.widget.ImageView(c);
                        poster.setImageBitmap(frame);
                        poster.setAdjustViewBounds(true);
                        poster.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(180));
                        plp.bottomMargin = ctx.dp(6);
                        body.addView(poster, plp);
                    }
                } catch (Throwable ignored) {}

                android.widget.VideoView vv = new android.widget.VideoView(c);
                vv.setVideoPath(f.getAbsolutePath());
                android.widget.MediaController mc = new android.widget.MediaController(c);
                mc.setAnchorView(vv);
                vv.setMediaController(mc);
                body.addView(vv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ctx.dp(220)));
                // seekTo 必须等 prepared，提前调用会被丢掉（这也是"点开看不到画面"的原因之一）
                vv.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
                    @Override public void onPrepared(android.media.MediaPlayer mp) {
                        try { mp.seekTo(1); } catch (Throwable ignored) {}
                    }
                });
                TextView tip = new TextView(c);
                tip.setText("（点播放开始；控件在画面下方）");
                tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tip.setTextColor(c.getColor(R.color.label_tertiary));
                body.addView(tip);
                return;
            }
            if (pdf) {
                // PDF 首页渲染成图：Android 自带 PdfRenderer，不用第三方
                try {
                    android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor
                            .open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                    android.graphics.pdf.PdfRenderer pr = new android.graphics.pdf.PdfRenderer(pfd);
                    final int pages = pr.getPageCount();
                    if (pages > 0) {
                        android.graphics.pdf.PdfRenderer.Page pg = pr.openPage(0);
                        int w = Math.min(pg.getWidth() * 2, 900);
                        int h = (int) ((float) pg.getHeight() / pg.getWidth() * w);
                        android.graphics.Bitmap bm = android.graphics.Bitmap
                                .createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                        bm.eraseColor(android.graphics.Color.WHITE);
                        pg.render(bm, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        pg.close();
                        pr.close();
                        pfd.close();
                        android.widget.ImageView iv = new android.widget.ImageView(c);
                        iv.setImageBitmap(bm);
                        iv.setAdjustViewBounds(true);
                        body.addView(iv);
                        TextView more = new TextView(c);
                        more.setText("（第 1 页 / 共 " + pages + " 页，点标题用系统应用打开全文）");
                        more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        more.setTextColor(c.getColor(R.color.label_tertiary));
                        body.addView(more);
                        return;
                    }
                    pr.close();
                    pfd.close();
                } catch (Throwable ignored) {}
            }
            if (image) {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                int sample = 1;
                while (o.outWidth > 0 && o.outWidth / sample > 900) sample *= 2;
                android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
                d.inSampleSize = sample;
                android.graphics.Bitmap bm = android.graphics.BitmapFactory
                        .decodeFile(f.getAbsolutePath(), d);
                if (bm != null) {
                    android.widget.ImageView iv = new android.widget.ImageView(c);
                    iv.setImageBitmap(bm);
                    iv.setAdjustViewBounds(true);
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
                    body.addView(iv);
                    return;
                }
            }
            if (f.length() > 512 * 1024) {
                TextView t = new TextView(c);
                t.setText("文件较大（" + (f.length() / 1024) + " KB），点标题用系统应用打开。");
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                t.setTextColor(c.getColor(R.color.label_tertiary));
                body.addView(t);
                return;
            }
            String content = new String(ctx.read(f), "UTF-8");
            if (content.indexOf('\u0000') >= 0) {
                TextView t = new TextView(c);
                t.setText("这类文件没法内嵌预览，点上面的文件名用系统应用打开。");
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                t.setTextColor(c.getColor(R.color.label_tertiary));
                body.addView(t);
                return;
            }
            boolean md = f.getName().toLowerCase().endsWith(".md");
            String show = content.length() > 4000
                    ? content.substring(0, 4000) + "\n…（截断，共 " + content.length() + " 字）"
                    : content;
            TextView t = new TextView(c);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(c.getColor(R.color.label_secondary));
            t.setTextIsSelectable(true);
            t.setText(md ? Markdown.render(c, show) : show);
            body.addView(t);
        } catch (Exception e) {
            TextView t = new TextView(c);
            t.setText("预览失败：" + e.getMessage());
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(c.getColor(R.color.danger));
            body.addView(t);
        }
    }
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

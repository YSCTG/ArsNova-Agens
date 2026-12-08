package com.arsnova.agens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 一屏对话界面，视觉对齐桌面版 DSH：
 * 纯白/近黑底、near-black 文字、4–10% 细边、蓝色只用于链接与状态。
 * 正文无衬线 15sp，代码等宽 12sp。
 *
 * 结构：顶栏（模型/tier）· 账本行 · 对话流 · 输入区 · 底部开关。
 */
public class MainActivity extends Activity implements Agent.Listener {

    private static final String PREFS = "arsnova";
    private static final String DEFAULT_BASE = "https://api.deepseek.com";

    private final Handler ui = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private ScrollView scroller;
    private LinearLayout transcript;
    private EditText input;
    private TextView sendBtn;

    private DossierDialog menuRef;
    private DossierDialog searchDlg;
    private DossierDialog currentOverlay;
    private android.widget.FrameLayout rootFrame;
    private LinearLayout ctxTicks;
    private TextView headerTitle;
    private TextView headerRev;
    private TextView headerRevView;
    private TextView headerMeta;
    private View drawerScrim;
    private LinearLayout drawerPanel;
    private LinearLayout drawerBody;
    private java.util.List<UiPlugins.Loaded> uiPlugins = new java.util.ArrayList<>();
    private int drawerWidth;
    private TextView envBanner;
    private TextView chipTier;
    private TextView chipModel;
    private TextView chipA11y;
    private TextView chipSh;
    private TextView ledger;
    private TextView chipCtx;
    private TextView chipWs;
    private TextView chipHit;
    /** 输出速度（tok/s）与电量，对应桌面版状态栏那几项。 */
    private TextView chipSpeed;
    private TextView chipBattery;
    /** 子代理 / 后台任务计数（对应桌面端「N 个子智能体」「N 个后台任务」）。 */
    private TextView chipAgents;
    /** 待办摘要（模型更新清单时变化）。 */
    private String todoSummary = "";

    /** 生成进度提示（只在跑的时候可见）。 */
    private TextView genStatus;
    private long genStart;
    private android.app.AlertDialog currentDialog;
    private static final int REQ_PICK = 1001;
    private final java.util.List<String> pendingImages = new java.util.ArrayList<>();
    private TextView chipNew;
    /** 侧栏会话列表是否已展开（桌面版有「展开其余 N 个会话」）。 */
    private boolean sessionsExpanded;

    private Agent agent;
    /** 每个会话各自的 Agent：切走/新建不再中断上一个会话。 */
    /** 每会话一个 Agent。按访问序排列，用于 LRU 淘汰；上限见 AGENT_POOL_MAX。 */
    private final java.util.Map<String, Agent> agentPool = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Agent>(16, 0.75f, true));
    /** 池子里最多留几个空闲 Agent。超出的最久未用者被丢弃（历史在磁盘上，重建即可）。 */
    private static final int AGENT_POOL_MAX = 6;
    /** 正在跑的会话 id（可以有多个并行）。 */
    private final java.util.Set<String> runningSessions = new java.util.HashSet<>();
    /** 最近一次收到模型/工具动静的时间；看门狗用它判断"是不是真的卡住了"。 */
    private volatile long lastTurnEventAt = 0L;
    /**
     * 正在跑的工具名与开始时间。
     *
     * 为什么需要：一次工具调用中途没有事件（模型在等工具返回）。app_run、npm、
     * adb install 都是分钟级的，用"150 秒没动静"去判卡死会把正常任务掐掉。
     */
    private volatile String activeTool = null;
    private volatile long activeToolAt = 0L;
    /** 进度 chip 是不是由"工具在跑"临时占用的（真的来了待办就让位）。 */
    private volatile boolean toolChipShown = false;
    private Mode mode;
    private Session session;
    private boolean root;
    private volatile boolean running;
    private volatile boolean abortRequested;
    private boolean assistantClosed;
    private final java.util.HashSet<String> fileCardsShown = new java.util.HashSet<>();
    /** 同一轮里按"文件名"再去一次重：插件写文件后又在正文里点名，会让同一张卡挂两次。 */
    private final java.util.HashSet<String> cardShownNames = new java.util.HashSet<>();   // 上一段文字后面已经跟了工具卡
    private String migratedNote;   // 用户按了停止；构造 Agent 期间也要认账
    private boolean dark;
    private volatile String balance;      // 账户余额，形如 ¥61.53
    private volatile long balanceAge = 0; // 上次拉取时间，60 秒内不重复请求

    // 流式渲染
    private TextView assistantView;
    private final StringBuilder assistantBuf = new StringBuilder();
    private Runnable pendingRender;
    private LinearLayout thinkingBlock;
    /** 每个回答只保留一个复制入口，跟着最后一个输出段落走。 */
    private View copyBar;
    /** 本回合在对话流里的起始下标 / 最后一段正文的容器 / 起始时间，用来做「已完成」总收口。 */
    /** 用户是否还贴着底部；只有为真时流式输出才跟着滚。 */
    private boolean stickToBottom = true;
    private int turnViewStart = -1;
    private View assistantBox;
    private long turnStartMs;
    /** 当前是第几轮（历史折叠按它取耗时）。 */
    private int turnOrdinal;
    private String lastSegment = "";
    /** shell/python 这类"执行命令"是外层归类，具体命令收在它下面（桌面版就是两层）。 */
    private LinearLayout execGroupBody;
    private TextView execGroupHeader;
    private TextView execGroupMeta;
    private String execGroupVerb = "正在执行命令";
    private boolean execGroupCollapsed;
    /** 思考计时：每 200ms 刷一次，桌面版也是跳着涨的。 */
    private final Runnable thinkTick = new Runnable() {
        @Override public void run() {
            if (thinkingBlock == null) return;
            View h = thinkingBlock.findViewWithTag("head");
            if (h instanceof TextView) {
                double s = (System.currentTimeMillis() - thinkingStart) / 1000.0;
                ((TextView) h).setText("▾ 正在分析请求   " + String.format("%.1fs", s));
            }
            ui.postDelayed(this, 200);
        }
    };
    private boolean thinkingOpen;
    private int thinkingChars;
    private long thinkingStart;
    private final StringBuilder thinkingBuf = new StringBuilder();
    private TextView lastToolMeta;   // 最近一个工具卡的详情行
    private TextView lastToolName;   // 最近一个工具卡的名字行（收尾时把 ▸ 换成 ✓）
    private String lastToolLabel;
    private long toolStart;
    private String lastToolBase;

    /** 工具在跑时每 500ms 把已用时间写进卡片：长任务看得见，就不会被当成卡死。 */
    private final Runnable toolTick = new Runnable() {
        @Override public void run() {
            if (lastToolMeta == null || lastToolBase == null) return;
            double s = (System.currentTimeMillis() - toolStart) / 1000.0;
            lastToolMeta.setText(lastToolBase + "   " + String.format("%.1fs…", s));
            ui.postDelayed(this, 500);
        }
    };

    private String model;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LIVE = true;
        // 有些网络/模拟器只有 IPv6 出网会直接连不上；所有 HTTP 都走 Java 栈，这里统一压到 IPv4。
        try { System.setProperty("java.net.preferIPv4Stack", "true"); } catch (Exception ignored) {}
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        // 自动化/测试入口：am start … --es action update → 启动即检查更新
        try {
            if ("update".equals(getIntent() == null ? null : getIntent().getStringExtra("action"))) {
                ui.postDelayed(new Runnable() {
                    @Override public void run() { checkUpdate(); }
                }, 1200);
            }
            // 自检：生成一份样例 docx 再转矢量 PDF，结果写日志 + 落盘到 /sdcard
            if ("pdftest".equals(getIntent() == null ? null : getIntent().getStringExtra("action"))) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            java.io.File dir = new java.io.File(getExternalFilesDir(null), "pdftest");
                            dir.mkdirs();
                            java.io.File docx = new java.io.File(dir, "sample.docx");
                            String spec = "{\"cover\":{\"title\":\"季度复盘\",\"subtitle\":\"2026 Q4\"},"
                                    + "\"blocks\":[{\"type\":\"h1\",\"text\":\"一、概览\"},"
                                    + "{\"type\":\"p\",\"text\":\"本季度完成了三件事：接入矢量 PDF、修正分页、补齐表格样式。"
                                    + "下面把要点逐条列出，顺便验证长段落的换行与两端对齐。\"},"
                                    + "{\"type\":\"bullet\",\"text\":\"矢量 PDF：文字可选可搜\"},"
                                    + "{\"type\":\"bullet\",\"text\":\"按内容分页，表格跨页重画表头\"},"
                                    + "{\"type\":\"h2\",\"text\":\"数据\"},"
                                    + "{\"type\":\"table\",\"rows\":[[\"项目\",\"数量\",\"占比\"],"
                                    + "[\"文档\",\"128\",\"42%\"],[\"表格\",\"96\",\"31%\"],[\"演示\",\"54\",\"18%\"]]}]}";
                            String w = Office.write(MainActivity.this, "docx", docx.getAbsolutePath(), spec);
                            android.util.Log.i("ARNPDF", "write=" + w);
                            java.io.File pdf = new java.io.File(dir, "sample.pdf");
                            long t0 = System.currentTimeMillis();
                            String err = LokEngine.toPdf(MainActivity.this, docx, pdf);
                            boolean real = err == null;
                            writeTestLog("LOK: " + (real ? "ok" : err));
                            long ms = System.currentTimeMillis() - t0;
                            android.util.Log.i("ARNPDF", "engine=" + (real ? "LOK" : "builtin"));
                            writeTestLog("engine=" + (real ? "LOK" : "builtin") + " err=" + err + " ms=" + ms);

                            // 第二次转换量"热"耗时，并顺便试一份 xlsx
                            long t1 = System.currentTimeMillis();
                            java.io.File pdf2 = new java.io.File(dir, "sample2.pdf");
                            String err2 = LokEngine.toPdf(MainActivity.this, docx, pdf2);
                            writeTestLog("warm=" + (System.currentTimeMillis() - t1) + "ms err=" + err2);

                            java.io.File xlsx = new java.io.File(dir, "sheet.xlsx");
                            Office.write(MainActivity.this, "xlsx", xlsx.getAbsolutePath(),
                                    "{\"sheets\":[{\"name\":\"季度\",\"rows\":"
                                    + "[[\"项目\",\"数量\",\"占比\"],[\"文档\",\"128\",\"42%\"],"
                                    + "[\"表格\",\"96\",\"31%\"],[\"演示\",\"54\",\"18%\"]]}]}");
                            java.io.File xpdf = new java.io.File(dir, "sheet.pdf");
                            long t2 = System.currentTimeMillis();
                            String err3 = LokEngine.toPdf(MainActivity.this, xlsx, xpdf);
                            writeTestLog("xlsx=" + (System.currentTimeMillis() - t2) + "ms err=" + err3
                                    + " size=" + (xpdf.exists() ? xpdf.length() : -1));

                            // 顺便验证 pptx：引擎应该同样能读能转
                            java.io.File pptx = new java.io.File(dir, "deck.pptx");
                            Office.write(MainActivity.this, "pptx", pptx.getAbsolutePath(),
                                    "{\"slides\":[{\"title\":\"封面\",\"bullets\":[\"第一条\"]},"
                                    + "{\"title\":\"第二页\",\"bullets\":[\"a\",\"b\"]}]}");
                            java.io.File ppdf = new java.io.File(dir, "deck.pdf");
                            long t5 = System.currentTimeMillis();
                            String err5 = LokEngine.toPdf(MainActivity.this, pptx, ppdf);
                            writeTestLog("pptx=" + (System.currentTimeMillis() - t5) + "ms err=" + err5
                                    + " size=" + (ppdf.exists() ? ppdf.length() : -1));

                            // 引擎渲染预览图
                            java.io.File png2 = new java.io.File(dir, "render.png");
                            // 模板填充：先造一份带占位符的模板，再填值、转 PDF
                            java.io.File tpl = new java.io.File(dir, "tpl.docx");
                            Office.write(MainActivity.this, "docx", tpl.getAbsolutePath(),
                                    "{\"cover\":{\"title\":\"${标题}\",\"subtitle\":\"${客户}\"},"
                                    + "\"blocks\":[{\"type\":\"p\",\"text\":\"金额 ${金额} 元，"
                                    + "签署日期 ${日期}\"}]}");
                            java.io.File filled = new java.io.File(dir, "filled.docx");
                            java.util.Map<String, String> kv = new java.util.LinkedHashMap<>();
                            kv.put("标题", "服务协议");
                            kv.put("客户", "某某公司");
                            kv.put("金额", "12800");
                            kv.put("日期", "2026-12-04");
                            long t7 = System.currentTimeMillis();
                            String terr = null;
                            int replaced = -1, missing = -1;
                            try {
                                OfficeTemplate.Result rr = OfficeTemplate.fill(tpl, kv, filled);
                                replaced = rr.replaced;
                                missing = rr.missing;
                            } catch (Throwable e) {
                                terr = e.getMessage();
                            }
                            writeTestLog("template=" + (System.currentTimeMillis() - t7) + "ms err=" + terr
                                    + " replaced=" + replaced + " missing=" + missing
                                    + " docx=" + (filled.exists() ? filled.length() : -1));
                            java.io.File tpdf = new java.io.File(dir, "filled.pdf");
                            String terr2 = LokEngine.toPdf(MainActivity.this, filled, tpdf);
                            writeTestLog("template pdf err=" + terr2 + " size=" + (tpdf.exists() ? tpdf.length() : -1));
                            if (tpdf.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(tpdf);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-template.pdf")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            // 富文本写作：不依赖模板，直接写 OOXML 的样式与结构
                            java.io.File rich = new java.io.File(dir, "rich.docx");
                            String richSpec = "{\"doc\":{"
                                    + "\"page\":{\"size\":\"A4\",\"margin\":[2.2,2.0,2.0,2.0]},"
                                    + "\"header\":\"内部资料 · 勿外传\","
                                    + "\"footer\":{\"pageNumber\":true,\"text\":\"ArsNova Agens\"},"
                                    + "\"styles\":{"
                                    + "\"title\":{\"size\":24,\"bold\":true,\"color\":\"#121212\",\"after\":14,\"line\":1.15},"
                                    + "\"h1\":{\"size\":16,\"bold\":true,\"color\":\"#E46F24\",\"before\":16,\"after\":8},"
                                    + "\"body\":{\"size\":11,\"color\":\"#1A1A1A\",\"after\":8,\"line\":1.55}},"
                                    + "\"blocks\":["
                                    + "{\"style\":\"title\",\"text\":\"季度复盘\"},"
                                    + "{\"p\":{\"runs\":[{\"t\":\"本季度完成三件事：\"},"
                                    + "{\"t\":\"接入引擎\",\"bold\":true,\"color\":\"#E46F24\"},"
                                    + "{\"t\":\"、补齐排版、统一字体。\"}]},\"align\":\"both\",\"after\":10},"
                                    + "{\"style\":\"h1\",\"text\":\"一、数据\"},"
                                    + "{\"table\":{\"widths\":[0.4,0.3,0.3],\"header\":true,\"rows\":["
                                    + "[\"项目\",\"数量\",\"占比\"],[\"文档\",\"128\",\"42%\"],"
                                    + "[\"表格\",\"96\",\"31%\"]]}},"
                                    + "{\"divider\":true},"
                                    + "{\"list\":{\"type\":\"number\",\"items\":[\"第一条：接入引擎\","
                                    + "{\"runs\":[{\"t\":\"第二条：\"},{\"t\":\"富文本写作\",\"bold\":true}]}]}},"
                                    + "{\"list\":{\"type\":\"bullet\",\"items\":[\"圆点一\",\"圆点二\"]}},"
                                    + "{\"image\":{\"path\":\"/sdcard/Download/logo.png\",\"width\":7,"
                                    + "\"border\":\"#D8D8D8\",\"after\":4,\"caption\":\"图 1 单张图（7cm，带描边）\"}},"
                                    + "{\"images\":{\"cols\":2,\"items\":["
                                    + "{\"path\":\"/sdcard/Download/logo.png\"},{\"path\":\"/sdcard/Download/logo.png\"}],"
                                    + "\"captions\":[\"图 2a 并排左\",\"图 2b 并排右\"]}},"
                                    + "{\"p\":{\"runs\":[{\"t\":\"官网\",\"link\":\"https://github.com/YSCTG/ArsNova-Agens\"},"
                                    + "{\"t\":\"（点得开）\"},"
                                    + "{\"t\":\"脚注说明\",\"footnote\":\"脚注：引擎渲染验证于 2026-12-04\"}]}},"
                                    + "{\"style\":\"body\",\"text\":\"以上数据由内置引擎渲染验证。\"}"
                                    + "]}}";
                            long t9 = System.currentTimeMillis();
                            String rerr = Office.write(MainActivity.this, "docx", rich.getAbsolutePath(), richSpec);
                            writeTestLog("rich=" + (System.currentTimeMillis() - t9) + "ms err=" + rerr
                                    + " size=" + (rich.exists() ? rich.length() : -1));
                            if (rich.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(rich);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-rich.docx")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }
                            if (rich.exists()) {
                                java.io.File rpdf = new java.io.File(dir, "rich.pdf");
                                String rperr = LokEngine.toPdf(MainActivity.this, rich, rpdf);
                                writeTestLog("rich pdf err=" + rperr + " size="
                                        + (rpdf.exists() ? rpdf.length() : -1));
                                if (rpdf.exists()) {
                                    try (java.io.FileInputStream in = new java.io.FileInputStream(rpdf);
                                         java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                                 "/sdcard/Download/pdftest-rich.pdf")) {
                                        byte[] b = new byte[8192]; int n;
                                        while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                    }
                                }
                            }

                            // 富表格：列宽 / 数字格式 / 冻结 / 斑马纹 / 合并 / 说明
                            java.io.File rx = new java.io.File(dir, "rich.xlsx");
                            String xSpec = "{\"xlsx\":{\"sheets\":[{\"name\":\"季度数据\","
                                    + "\"freeze\":true,\"header\":true,\"zebra\":true,"
                                    + "\"columns\":["
                                    + "{\"title\":\"项目\",\"width\":18,\"align\":\"left\"},"
                                    + "{\"title\":\"数量\",\"width\":12,\"numFmt\":\"#,##0\",\"align\":\"right\"},"
                                    + "{\"title\":\"占比\",\"width\":10,\"numFmt\":\"0%\",\"align\":\"right\"},"
                                    + "{\"title\":\"优先级\",\"width\":12}],"
                                    + "\"rows\":[[\"文档\",128,0.42,\"高\"],[\"表格\",96,0.31,\"中\"],[\"演示\",54,0.18,\"低\"],"
                                    + "[\"合计\",278,\"=SUM(C2:C4)\"],"
                                    + "[\"平均\",\"=AVERAGE(B2:B4)\",\"=AVERAGE(C2:C4)\"]],"
                                    + "\"merges\":[\"A7:C7\"],"
                                    + "\"filter\":true,"
                                    + "\"condFmt\":["
                                    + "{\"type\":\"colorScale\",\"ref\":\"C2:C4\","
                                    + "\"colors\":[\"#F8696B\",\"#FFEB84\",\"#63BE7B\"]},"
                                    + "{\"type\":\"dataBar\",\"ref\":\"B2:B4\",\"color\":\"#638EC6\"},"
                                    + "{\"type\":\"cellIs\",\"ref\":\"C2:C4\",\"operator\":\"greaterThan\","
                                    + "\"formula\":\"0.4\",\"style\":\"good\"}],"
                                    + "\"validation\":[{\"ref\":\"D2:D4\",\"list\":[\"高\",\"中\",\"低\"]}],"
                                    + "\"note\":\"数据来自 2026 Q4 复盘 · 自动生成\","
                                    + "\"chart\":{\"type\":\"bar\",\"title\":\"各类型数量\","
                                    + "\"cats\":[\"文档\",\"表格\",\"演示\"],"
                                    + "\"series\":[{\"name\":\"数量\",\"vals\":[128,96,54]}],"
                                    + "\"col\":5,\"row\":1,\"cols\":8,\"rows\":18}}]}}";
                            long t10 = System.currentTimeMillis();
                            String xerr = Office.write(MainActivity.this, "xlsx", rx.getAbsolutePath(), xSpec);
                            writeTestLog("xlsx-rich=" + (System.currentTimeMillis() - t10) + "ms err=" + xerr
                                    + " size=" + (rx.exists() ? rx.length() : -1));
                            if (rx.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(rx);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-rich.xlsx")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            // 富幻灯片：主题色 + 三种版式 + 图片 + 页码
                            java.io.File rp = new java.io.File(dir, "rich.pptx");
                            String pSpec = "{\"pptx\":{\"size\":\"16:9\","
                                    + "\"theme\":{\"bg\":\"#0F1115\",\"ink\":\"#FFFFFF\","
                                    + "\"accent\":\"#E46F24\",\"muted\":\"#9AA0A6\"},"
                                    + "\"master\":{\"footer\":\"ArsNova Agens · 2026 Q4\","
                                    + "\"logo\":\"/sdcard/Download/logo.png\"},"
                                    + "\"slides\":["
                                    + "{\"layout\":\"title\",\"kicker\":\"DSH NATIVE\","
                                    + "\"title\":\"季度复盘\",\"subtitle\":\"2026 Q4 · 内部\","
                                    + "\"transition\":\"fade\","
                                    + "\"notes\":\"开场：先讲这季度做完的三件事，控制在 20 秒内。\"},"
                                    + "{\"layout\":\"bullets\",\"title\":\"完成的三件事\","
                                    + "\"transition\":\"push\","
                                    + "\"notes\":\"重点讲引擎：它把 docx/xlsx/pptx 的渲染和读取都接过去了。\","
                                    + "\"bullets\":[{\"t\":\"接入 LibreOffice 引擎\"},"
                                    + "{\"t\":\"富文本写作：不依赖模板\"},"
                                    + "{\"t\":\"docx / xlsx / pptx 三件套\"},"
                                    + "{\"t\":\"本地渲染验证闭环\",\"lvl\":1}]},"
                                    + "{\"layout\":\"image\",\"title\":\"渲染验证\","
                                    + "\"image\":{\"path\":\"/sdcard/Download/logo.png\"},"
                                    + "\"caption\":\"手机生成 → 电脑渲染 → 逐项比对\"},"
                                    + "{\"layout\":\"two\",\"title\":\"双栏：左文右图\","
                                    + "\"bullets\":[\"样式写进 OOXML\",\"不依赖任何库\",{\"t\":\"细节见备注\",\"lvl\":1}],"
                                    + "\"image\":{\"path\":\"/sdcard/Download/logo.png\"}},"
                                    + "{\"layout\":\"table\",\"title\":\"表格页\","
                                    + "\"table\":{\"widths\":[0.4,0.3,0.3],\"rows\":["
                                    + "[\"项目\",\"数量\",\"占比\"],[\"文档\",\"128\",\"42%\"],"
                                    + "[\"表格\",\"96\",\"31%\"],[\"演示\",\"54\",\"18%\"]]}},"
                                    + "{\"layout\":\"chart\",\"title\":\"图表页\","
                                    + "\"chart\":{\"type\":\"bar\",\"title\":\"各类型数量\","
                                    + "\"cats\":[\"文档\",\"表格\",\"演示\"],"
                                    + "\"series\":[{\"name\":\"数量\",\"vals\":[128,96,54]}]}}"
                                    + "]}}";
                            long t11 = System.currentTimeMillis();
                            String perr = Office.write(MainActivity.this, "pptx", rp.getAbsolutePath(), pSpec);
                            writeTestLog("pptx-rich=" + (System.currentTimeMillis() - t11) + "ms err=" + perr
                                    + " size=" + (rp.exists() ? rp.length() : -1));
                            if (rp.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(rp);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-rich.pptx")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            // 图表类型：堆叠柱 / 散点 / 组合（柱+线双轴）
                            java.io.File cxf = new java.io.File(dir, "charts.xlsx");
                            String cxSpec = "{\"xlsx\":{\"sheets\":["
                                    + "{\"name\":\"堆叠\",\"columns\":[{\"title\":\"季度\",\"width\":12},"
                                    + "{\"title\":\"文档\",\"width\":10},{\"title\":\"表格\",\"width\":10}],"
                                    + "\"rows\":[[\"Q1\",40,20],[\"Q2\",55,30],[\"Q3\",70,45]],"
                                    + "\"chart\":{\"type\":\"bar\",\"stacking\":\"stacked\",\"title\":\"堆叠\","
                                    + "\"cats\":[\"Q1\",\"Q2\",\"Q3\"],\"series\":["
                                    + "{\"name\":\"文档\",\"vals\":[40,55,70]},{\"name\":\"表格\",\"vals\":[20,30,45]}]}},"
                                    + "{\"name\":\"散点\",\"columns\":[{\"title\":\"x\",\"width\":10},{\"title\":\"y\",\"width\":10}],"
                                    + "\"rows\":[[1,3],[2,6],[3,7],[4,11]],"
                                    + "\"chart\":{\"type\":\"scatter\",\"title\":\"散点\",\"series\":["
                                    + "{\"name\":\"样本\",\"x\":[1,2,3,4],\"y\":[3,6,7,11]}]}},"
                                    + "{\"name\":\"组合\",\"columns\":[{\"title\":\"月份\",\"width\":10},"
                                    + "{\"title\":\"数量\",\"width\":10},{\"title\":\"占比\",\"width\":10}],"
                                    + "\"rows\":[[\"1月\",120,0.3],[\"2月\",150,0.38],[\"3月\",190,0.48]],"
                                    + "\"chart\":{\"type\":\"combo\",\"title\":\"数量与占比\","
                                    + "\"cats\":[\"1月\",\"2月\",\"3月\"],\"series\":["
                                    + "{\"name\":\"数量\",\"vals\":[120,150,190],\"as\":\"bar\"},"
                                    + "{\"name\":\"占比\",\"vals\":[0.3,0.38,0.48],\"as\":\"line\"}]}}"
                                    + "]}}";
                            long t12 = System.currentTimeMillis();
                            String cxerr = Office.write(MainActivity.this, "xlsx", cxf.getAbsolutePath(), cxSpec);
                            writeTestLog("charts=" + (System.currentTimeMillis() - t12) + "ms err=" + cxerr
                                    + " size=" + (cxf.exists() ? cxf.length() : -1));
                            if (cxf.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(cxf);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-charts.xlsx")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            // 分栏 + 首页不同页眉
                            java.io.File two = new java.io.File(dir, "twocol.docx");
                            String twoSpec = "{\"doc\":{\"columns\":2,"
                                    + "\"header\":\"正文页页眉\","
                                    + "\"headerFirst\":{\"text\":\"封面页页眉\"},"
                                    + "\"footer\":{\"pageNumber\":true},"
                                    + "\"styles\":{\"h1\":{\"size\":15,\"bold\":true,\"color\":\"#E46F24\",\"before\":10,\"after\":6},"
                                    + "\"body\":{\"size\":10,\"line\":1.5,\"after\":6}},"
                                    + "\"blocks\":[{\"style\":\"h1\",\"text\":\"分栏排版\"},"
                                    + "{\"style\":\"body\",\"text\":\"这一段用来验证两栏正文：文字会自动从右栏顶部接续，"
                                    + "行距、段距、缩进都由样式控制。\"},"
                                    + "{\"style\":\"body\",\"text\":\"第二段继续填满左栏，再看右栏的接续是否自然。\"},"
                                    + "{\"style\":\"body\",\"text\":\"第三段。\"}]}}";
                            long t13 = System.currentTimeMillis();
                            String twerr = Office.write(MainActivity.this, "docx", two.getAbsolutePath(), twoSpec);
                            writeTestLog("twocol=" + (System.currentTimeMillis() - t13) + "ms err=" + twerr
                                    + " size=" + (two.exists() ? two.length() : -1));
                            if (two.exists()) {
                                java.io.File tpdf2 = new java.io.File(dir, "twocol.pdf");
                                String e13 = LokEngine.toPdf(MainActivity.this, two, tpdf2);
                                writeTestLog("twocol pdf err=" + e13 + " size=" + (tpdf2.exists() ? tpdf2.length() : -1));
                                try (java.io.FileInputStream in = new java.io.FileInputStream(tpdf2);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-twocol.pdf")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            long t6 = System.currentTimeMillis();
                            String err6 = LokEngine.renderPage(MainActivity.this, docx, 2, png2, 900);
                            writeTestLog("render=" + (System.currentTimeMillis() - t6) + "ms err=" + err6
                                    + " size=" + (png2.exists() ? png2.length() : -1));
                            if (png2.exists()) {
                                try (java.io.FileInputStream in = new java.io.FileInputStream(png2);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                             "/sdcard/Download/pdftest-render.png")) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                            }

                            long t4 = System.currentTimeMillis();
                            String readTxt = LokEngine.extractText(MainActivity.this, docx);
                            writeTestLog("read docx=" + (System.currentTimeMillis() - t4) + "ms chars="
                                    + (readTxt == null ? -1 : readTxt.length()));

                            // —— 内核分发验证：不经过模型，直接走注册表调用 ——
                            try {
                                Pkgs.installAll();
            Pkgs.loadDex(MainActivity.this);   // 自检路径也要装包（它们都在独立 dex 里）
                                Kernel.Ctx kc = new Kernel.Ctx() {
                                    @Override public android.content.Context app() { return MainActivity.this; }
                                    @Override public java.io.File workspace() { return dir; }
                                    @Override public void onTool(String n, String d) {}
                                    @Override public boolean gate(String cap, String target) { return true; }
                                    @Override public String denied(String cap) { return "denied:" + cap; }
                                    @Override public void onMessage(String text) {}
                                    @Override public String sessionId() { return "selftest"; }
                                    @Override public void onRender(String html, String url) {}
                                    @Override public void noteImageLabel(String label) {}
                                    @Override public void onTodo(String summary) {}
                                    @Override public String askChoice(String t, String[] o, boolean m) { return null; }
                                    @Override public String modelName() { return "selftest"; }
                                    @Override public Kernel.HostService host() {
                                        return new Kernel.HostService() {
                                            @Override public String info() { return "selftest"; }
                                            @Override public String exportLog() { return ""; }
                                        };
                                    }
                                    @Override public Kernel.AgentService agent() {
                                        return new Kernel.AgentService() {
                                            @Override public String spawn(String t, String m) { return "（自检里不起子代理）"; }
                                            @Override public String loop(String i, int n) { return "（自检）"; }
                                            @Override public String spawnMember(String n, String t) { return "（自检）"; }
                                            @Override public String workflowScript(String c, int r) { return "（自检）"; }
                                            @Override public String workflow(org.json.JSONObject s) { return "（自检）"; }
                                        };
                                    }
                                    @Override public boolean root() { return false; }
                                    @Override public boolean confirm(String t, String s) { return true; }

                                    @Override public void attachImage(java.io.File f) {}
                                };
                                java.util.List<Kernel.Pkg> pkgs = Kernel.packages();
                                StringBuilder names = new StringBuilder();
                                for (Kernel.Pkg pk : pkgs) {
                                    names.append(pk.name).append("(").append(pk.tools.size()).append(") ");
                                }
                                writeTestLog("kernel pkgs=" + pkgs.size() + " [" + names.toString().trim() + "]");

                                org.json.JSONObject kargs = new org.json.JSONObject();
                                kargs.put("path", docx.getAbsolutePath());
                                String kr = Kernel.call("office_pdf", kargs, kc);
                                writeTestLog("kernel on  -> " + (kr == null ? "null"
                                        : kr.replace("\n", " ").substring(0, Math.min(46, kr.length()))));

                                Kernel.setOn(MainActivity.this, "office", false);
                                String kr2 = Kernel.call("office_pdf", kargs, kc);
                                writeTestLog("kernel off -> " + (kr2 == null ? "null"
                                        : kr2.replace("\n", " ").substring(0, Math.min(46, kr2.length()))));
                                Kernel.setOn(MainActivity.this, "office", true);

                                int before = ToolCatalog.count(MainActivity.this);
                                Kernel.setOn(MainActivity.this, "shell", false);
                                int after = ToolCatalog.count(MainActivity.this);
                                String blocked = Kernel.allowed(MainActivity.this, "sh") ? "allowed(WRONG)" : "blocked(ok)";
                                writeTestLog("shell off -> tools " + before + " -> " + after + "  sh=" + blocked);
                                Kernel.setOn(MainActivity.this, "shell", true);
                                writeTestLog("shell on  -> tools " + ToolCatalog.count(MainActivity.this));

                                // fs 包：实现已搬进包，这里直接走内核调用验证
                                org.json.JSONObject fw = new org.json.JSONObject();
                                fw.put("path", "kernel-fs-test.txt");
                                fw.put("content", "从内核写入\n第二行");
                                writeTestLog("fs_write -> " + Kernel.call("fs_write", fw, kc));
                                org.json.JSONObject fr = new org.json.JSONObject();
                                fr.put("path", "kernel-fs-test.txt");
                                String rr = Kernel.call("fs_read", fr, kc);
                                writeTestLog("fs_read  -> " + (rr == null ? "null"
                                        : rr.replace("\n", " | ").substring(0, Math.min(40, rr.length()))));
                                org.json.JSONObject g = new org.json.JSONObject();
                                g.put("pattern", "*.txt");
                                String gr = Kernel.call("fs_glob", g, kc);
                                writeTestLog("fs_glob  -> " + (gr == null ? "null" : gr.split("\n")[0]));

                                // 价格随服务商走：单价未知时不能算出假数字
                                try {
                                    String keep = Prefs.get(MainActivity.this).getString("llm_provider", "deepseek");
                                    Prefs.get(MainActivity.this).edit().putString("llm_provider", "custom").apply();
                                    LlmCfg.applyPrice(MainActivity.this);
                                    DeepSeekClient.Usage u1 = new DeepSeekClient.Usage();
                                    u1.out = 1000000;
                                    boolean known1 = DeepSeekClient.Usage.priced();
                                    double c1 = u1.costUsd();
                                    Prefs.get(MainActivity.this).edit().putString("llm_provider", keep).apply();
                                    LlmCfg.applyPrice(MainActivity.this);
                                    DeepSeekClient.Usage u2 = new DeepSeekClient.Usage();
                                    u2.out = 1000000;
                                    writeTestLog("price     -> 未知单价 priced=" + known1
                                            + " cost=" + c1
                                            + " / deepseek 100万输出=$" + String.format("%.3f", u2.costUsd()));
                                } catch (Throwable e) {
                                    writeTestLog("price err=" + e);
                                }

                                // 换服务商：指向本机的假 OpenAI 服务，验证请求真的发到配置的地址
                                try {
                                    DeepSeekClient fc = new DeepSeekClient("sk-test",
                                            "gpt-4o-mini", "http://127.0.0.1:39252/v1", false);
                                    org.json.JSONArray msgs = new org.json.JSONArray();
                                    org.json.JSONObject m0 = new org.json.JSONObject();
                                    m0.put("role", "user");
                                    m0.put("content", "hi");
                                    msgs.put(m0);
                                    final StringBuilder got = new StringBuilder();
                                    DeepSeekClient.Result r0 = fc.complete(msgs, null,
                                            new DeepSeekClient.Hooks() {
                                                @Override public void onContent(String d) { got.append(d); }
                                                @Override public void onReasoning(String d) {}
                                                @Override public void onNote(String n) {}
                                            });
                                    writeTestLog("llm alt   -> 回包「" + got + "」(finish="
                                            + (r0 == null ? "null" : r0.finish) + ")");
                                } catch (Throwable e) {
                                    writeTestLog("llm alt err=" + e);
                                }

                                // 每个拆出去的包各挑一个工具试跑：注册成功不等于执行成功
                                final String[][] probes = {
                                        {"fs_list", "{\"path\":\".\"}"},
                                        {"sh", "{\"cmd\":\"echo ok\"}"},
                                        {"app_list", "{}"},
                                        {"ui_dump", "{}"},
                                        {"team_list", "{}"},
                                        {"dev_info", "{}"},
                                        {"plugin_lint", "{}"},
                                        {"office_read", "{\"path\":\"nope.docx\"}"},
                                        {"todo", "{}"}
                                };
                                for (String[] pr : probes) {
                                    try {
                                        String out = Kernel.call(pr[0],
                                                new org.json.JSONObject(pr[1]), kc);
                                        writeTestLog("probe " + pr[0] + " -> ok"
                                                + (out == null ? "(null)" : ""));
                                    } catch (Throwable e) {
                                        writeTestLog("probe " + pr[0] + " -> " + e);
                                    }
                                }

                                // 平台能力对照：报告里必须如实写出手机端缺什么
                                try {
                                    String rep = SelfCheck.report(MainActivity.this);
                                    int at = rep.indexOf("平台能力");
                                    writeTestLog("platform  -> " + (at < 0 ? "缺章节"
                                            : rep.substring(at, Math.min(rep.length(), at + 150))
                                                    .replace("\n", " | ")));
                                } catch (Throwable e) {
                                    writeTestLog("platform err=" + e);
                                }

                                // 可选包：goal 的类来自独立 dex，关掉它工具就该消失
                                try {
                                    Kernel.Pkg gp = Kernel.pkg("goal");
                                    boolean hasGoalTool = false;
                                    for (Kernel.PkgTool t : Kernel.tools(MainActivity.this)) {
                                        if ("goal_set".equals(t.name())) hasGoalTool = true;
                                    }
                                    int n1 = Kernel.tools(MainActivity.this).size();
                                    Kernel.setOn(MainActivity.this, "goal", false);
                                    Agent.rebuildActiveTools();
                                    int n2 = Kernel.tools(MainActivity.this).size();
                                    Kernel.setOn(MainActivity.this, "goal", true);
                                    Agent.rebuildActiveTools();
                                    // 真正调一次：调用会跨进程走到 :plugin
                                    org.json.JSONObject ga = new org.json.JSONObject();
                                    ga.put("text", "验证托管包能跨进程调用");
                                    String hres = Kernel.call("goal_set", ga, kc);
                                    writeTestLog("hosted call-> " + (hres == null ? "null"
                                            : hres.replace("\n", " ").substring(0, Math.min(50, hres.length()))));
                                    writeTestLog("pkgdex    -> goal 包=" + (gp != null)
                                            + " 工具在册=" + hasGoalTool
                                            + " 关掉后 " + n1 + "→" + n2
                                            + "（应少 3：goal_set/get/clear）");
                                } catch (Throwable e) {
                                    writeTestLog("pkgdex err=" + e);
                                }

                                // 作者工具链：生成 → 检查 → 打包，一条链走完
                                try {
                                    org.json.JSONObject a1 = new org.json.JSONObject();
                                    a1.put("id", "selftest.plug");
                                    a1.put("name", "自检插件");
                                    String r1 = Kernel.call("plugin_new", a1, kc);
                                    org.json.JSONObject a2 = new org.json.JSONObject();
                                    a2.put("id", "selftest.plug");
                                    String r2 = Kernel.call("plugin_lint", a2, kc);
                                    String r3 = Kernel.call("plugin_pack", a2, kc);
                                    writeTestLog("author new -> " + (r1.contains("已生成") ? "ok" : r1));
                                    writeTestLog("author lint-> " + (r2.contains("严重问题 0") ? "ok" : r2));
                                    writeTestLog("author pack-> " + (r3.contains("已打包") ? "ok" : r3));
                                    // 清理：删掉骨架目录与产物
                                    deleteTree(new java.io.File(Plugin.root(MainActivity.this), "selftest.plug"));
                                    for (String fn : new String[]{"selftest.plug.anp"}) {
                                        new java.io.File(kc.workspace(), fn).delete();
                                    }
                                } catch (Throwable e) {
                                    writeTestLog("author err=" + e);
                                }

                                // 聊天外壳包：用户气泡由服务产出
                                try {
                                    Object chatSvc = Kernel.service(MainActivity.this, "chat");
                                    android.view.View bub = Skin.chat(MainActivity.this)
                                            .userBubble(MainActivity.this, "自检气泡", "12:00");
                                    int kids = bub instanceof android.view.ViewGroup
                                            ? ((android.view.ViewGroup) bub).getChildCount() : -1;
                                    ChatUi.AssistantBlock ab = Skin.chat(MainActivity.this)
                                            .assistantBlock(MainActivity.this);
                                    int abKids = ab.view instanceof android.view.ViewGroup
                                            ? ((android.view.ViewGroup) ab.view).getChildCount() : -1;
                                    writeTestLog("chat asst -> 子视图 " + abKids + " 个（应 2：落款 + 正文），句柄 "
                                            + (ab.text != null ? "可用" : "为空"));
                                    writeTestLog("chat ui   -> svc=" + (chatSvc != null)
                                            + " view=" + bub.getClass().getSimpleName()
                                            + " 子视图 " + kids + " 个（应 2：气泡行 + 元信息行）");
                                } catch (Throwable e) {
                                    writeTestLog("chat ui err=" + e);
                                }

                                // MCP 端到端：加一个本地 server，看它能不能变成包
                                try {
                                    Mcp.add(MainActivity.this, "testmcp", "http://127.0.0.1:39251/mcp");
                                    PkgMcp.registerAll(MainActivity.this);
                                    Kernel.Pkg mp = Kernel.pkg("mcp:testmcp");
                                    writeTestLog("mcp pkg   -> " + (mp == null ? "未注册"
                                            : ("已注册，工具 " + mp.tools.size() + " 个")));
                                    if (mp != null && !mp.tools.isEmpty()) {
                                        String toolName = mp.tools.get(0).name();
                                        org.json.JSONObject margs = new org.json.JSONObject();
                                        margs.put("text", "hello-mcp");
                                        String mr = Kernel.call(toolName, margs, kc);
                                        writeTestLog("mcp call  -> " + (mr == null ? "null"
                                                : mr.replace("\n", " ").substring(0, Math.min(60, mr.length()))));
                                    }
                                    Mcp.remove(MainActivity.this, "testmcp");
                                    Kernel.unregister("mcp:testmcp");
                                } catch (Throwable e) {
                                    writeTestLog("mcp err=" + e);
                                }

                                // 服务包：llm 关掉之后，取不到服务
                                Object llmOn = Kernel.service(MainActivity.this, "llm");
                                Kernel.setOn(MainActivity.this, "llm", false);
                                Object llmOff = Kernel.service(MainActivity.this, "llm");
                                writeTestLog("llm svc  -> on=" + (llmOn != null) + " off=" + (llmOff != null));
                                // 两套开关合并：关掉老的内置开关，内核包必须一起变
                                boolean loopBefore = Plugin.isOn(MainActivity.this, "builtin.loop");
                                Plugin.setOn(MainActivity.this, "builtin.loop", false);
                                boolean loopAfter = Plugin.isOn(MainActivity.this, "builtin.loop");
                                Object loopSvc = Kernel.service(MainActivity.this, "loop");
                                writeTestLog("switch uni-> pkg off=" + (loopSvc == null)
                                        + " isOn " + loopBefore + "->" + loopAfter);
                                Plugin.setOn(MainActivity.this, "builtin.loop", true);
                                // 原生 UI 插件：真加载一次，看看能不能拿到 View
                                java.util.List<UiPlugins.Loaded> ups = UiPlugins.load(MainActivity.this);
                                writeTestLog("uiplug    -> " + ups.size() + " 个");
                                for (UiPlugins.Loaded up : ups) {
                                    String r;
                                    try {
                                        org.json.JSONObject pr = new org.json.JSONObject();
                                        pr.put("workspace", dir.getAbsolutePath());
                                        android.view.View v = up.impl.build(MainActivity.this, pr);
                                        r = v == null ? "null view" : v.getClass().getName();
                                    } catch (Throwable e) {
                                        r = "build 出错：" + e;
                                    }
                                    writeTestLog("  " + up.id + " → " + r);
                                }
                                // 签名校验：签名错必须拒绝；签名对必须放行
                                try {
                                    java.io.File pd2 = new java.io.File(
                                            UiPlugins.root(MainActivity.this), "com.example.uiplug");
                                    java.io.File dex2 = new java.io.File(pd2, "classes.dex");
                                    java.io.File mf3 = new java.io.File(pd2, "plugin.json");
                                    if (dex2.isFile()) {
                                        String hash2 = UiPlugins.sha256(dex2);
                                        // 生成一对 EC key 并签名
                                        java.security.KeyPairGenerator kg =
                                                java.security.KeyPairGenerator.getInstance("EC");
                                        kg.initialize(256);
                                        java.security.KeyPair kp = kg.generateKeyPair();
                                        java.security.Signature sg =
                                                java.security.Signature.getInstance("SHA256withECDSA");
                                        sg.initSign(kp.getPrivate());
                                        sg.update(hash2.getBytes("UTF-8"));
                                        String sigGood = android.util.Base64.encodeToString(
                                                sg.sign(), android.util.Base64.NO_WRAP);
                                        String pub = android.util.Base64.encodeToString(
                                                kp.getPublic().getEncoded(), android.util.Base64.NO_WRAP);

                                        // 模拟"首次安装"：清掉已信任的 key（TOFU 才成立）
                                        Prefs.get(MainActivity.this).edit()
                                                .remove("uiplug_key_com.example.uiplug").apply();

                                        org.json.JSONObject m3 = new org.json.JSONObject(
                                                Plugin.readText(mf3));
                                        m3.put("pubkey", pub);
                                        m3.put("sig", sigGood);
                                        m3.put("sha256", hash2);
                                        m3.remove("bad_sig");
                                        writeJson(mf3, m3);
                                        int okCount = UiPlugins.load(MainActivity.this).size();

                                        m3.put("sig", sigGood.substring(0, sigGood.length() - 4) + "AAAA");
                                        writeJson(mf3, m3);
                                        int badCount = UiPlugins.load(MainActivity.this).size();

                                        writeTestLog("sig chk  -> 正确签名 " + okCount + " 个 / 错误签名 " + badCount + " 个（应 1 / 0）");

                                        // 换一对 key 重签同一个 dex：已信任旧 key，必须拒绝
                                        java.security.KeyPairGenerator kg2 =
                                                java.security.KeyPairGenerator.getInstance("EC");
                                        kg2.initialize(256);
                                        java.security.KeyPair kp2 = kg2.generateKeyPair();
                                        java.security.Signature sg2 =
                                                java.security.Signature.getInstance("SHA256withECDSA");
                                        sg2.initSign(kp2.getPrivate());
                                        sg2.update(hash2.getBytes("UTF-8"));
                                        m3.put("pubkey", android.util.Base64.encodeToString(
                                                kp2.getPublic().getEncoded(), android.util.Base64.NO_WRAP));
                                        m3.put("sig", android.util.Base64.encodeToString(
                                                sg2.sign(), android.util.Base64.NO_WRAP));
                                        writeJson(mf3, m3);
                                        int rotate = UiPlugins.load(MainActivity.this).size();
                                        writeTestLog("key rot   -> 换 key 后加载 " + rotate + " 个（应 0）");
                                        // 还原成未签名的原始状态
                                        m3.remove("pubkey"); m3.remove("sig");
                                        writeJson(mf3, m3);
                                    }
                                } catch (Throwable e) {
                                    writeTestLog("sig chk err=" + e);
                                }

                                // 指纹校验：把已装插件的 sha256 改错，必须拒绝加载
                                try {
                                    java.io.File pd = new java.io.File(UiPlugins.root(MainActivity.this), "com.example.uiplug");
                                    java.io.File mf2 = new java.io.File(pd, "plugin.json");
                                    if (mf2.isFile()) {
                                        org.json.JSONObject mm = new org.json.JSONObject(Plugin.readText(mf2));
                                        mm.put("sha256", "deadbeef");
                                        java.io.FileOutputStream fo2 = new java.io.FileOutputStream(mf2);
                                        fo2.write(mm.toString().getBytes("UTF-8"));
                                        fo2.close();
                                        int n2 = UiPlugins.load(MainActivity.this).size();
                                        writeTestLog("hash chk -> 装错指纹后加载数量 " + n2 + "（应为 0）");
                                        // 还原：重新写回正确指纹
                                        mm.put("sha256", UiPlugins.sha256(new java.io.File(pd, "classes.dex")));
                                        java.io.FileOutputStream fo3 = new java.io.FileOutputStream(mf2);
                                        fo3.write(mm.toString().getBytes("UTF-8"));
                                        fo3.close();
                                    } else {
                                        writeTestLog("hash chk -> 没有找到测试插件");
                                    }
                                } catch (Throwable e) {
                                    writeTestLog("hash chk err=" + e);
                                }

                                // 从 zip 安装界面插件（普通用户没有 adb，这是唯一入口）
                                try {
                                    java.io.File zip = new java.io.File(getCacheDir(), "uiplug-test.zip");
                                    java.util.zip.ZipOutputStream zo = new java.util.zip.ZipOutputStream(
                                            new java.io.FileOutputStream(zip));
                                    for (String n : new String[]{"plugin.json", "classes.dex"}) {
                                        zo.putNextEntry(new java.util.zip.ZipEntry(n));
                                        java.io.InputStream is = getAssets().open("uiplug-sample/" + n);
                                        byte[] b = new byte[8192];
                                        int m;
                                        while ((m = is.read(b)) > 0) zo.write(b, 0, m);
                                        is.close();
                                        zo.closeEntry();
                                    }
                                    zo.close();
                                    org.json.JSONObject za = new org.json.JSONObject();
                                    za.put("path", zip.getAbsolutePath());
                                    writeTestLog("zip inst  -> " + Kernel.call("ui_plugin_install", za, kc));
                                } catch (Throwable e) {
                                    writeTestLog("zip inst err=" + e);
                                }
                                // 独立进程：向 :plugin 要一页描述，能手到就证明隔离链路通了
                                final java.util.concurrent.CountDownLatch latch =
                                        new java.util.concurrent.CountDownLatch(1);
                                final String[] got = new String[1];
                                RemoteUi.page(MainActivity.this, "com.example.rplug", new RemoteUi.Callback() {
                                    @Override public void ok(String pageJson) {
                                        got[0] = pageJson;
                                        latch.countDown();
                                    }
                                    @Override public void fail(String why) {
                                        got[0] = "FAIL:" + why;
                                        latch.countDown();
                                    }
                                });
                                latch.await(8, java.util.concurrent.TimeUnit.SECONDS);
                                String pg = got[0] == null ? "超时（没有回包）" : got[0];
                                writeTestLog("rplug     -> " + (pg.length() > 90 ? pg.substring(0, 90) + "…" : pg));
                                try {
                                    org.json.JSONObject pj = new org.json.JSONObject(pg);
                                    android.view.View pv = PageSpec.render(MainActivity.this, pj);
                                    writeTestLog("rplug view-> " + pv.getClass().getSimpleName()
                                            + " 子视图 " + ((android.view.ViewGroup) pv).getChildCount() + " 个");
                                } catch (Throwable e) {
                                    writeTestLog("rplug view-> 渲染失败 " + e);
                                }
                                Object uiSvc = Kernel.service(MainActivity.this, "ui");
                                writeTestLog("ui svc   -> " + (uiSvc != null ? "present" : "missing")
                                        + " title=" + Skin.ui(MainActivity.this).title());
                                Object skillsSvc = Kernel.service(MainActivity.this, "skills");
                                writeTestLog("skills svc-> " + (skillsSvc != null ? "present" : "missing"));
                                Object storeOn = Kernel.service(MainActivity.this, "store");
                                writeTestLog("store svc-> " + (storeOn != null ? "present" : "missing"));

                                // 插件校验：自己造一个坏清单，看它能不能说清楚错在哪
                                java.io.File pdir = new java.io.File(Plugin.root(MainActivity.this), "com.test.bad");
                                try {
                                    pdir.mkdirs();
                                    String badJson = "{\"id\":\"com.test.bad\",\"capabilities\":[\"network\"],"
                                            + "\"tools\":[{\"name\":\"Bad Tool!\",\"impl\":{\"kind\":\"fetch\"}}]}";
                                    java.io.FileOutputStream fo = new java.io.FileOutputStream(
                                            new java.io.File(pdir, "manifest.json"));
                                    fo.write(badJson.getBytes("UTF-8"));
                                    fo.close();
                                } catch (Throwable ignored) {}
                                if (pdir.isDirectory()) {
                                    try {
                                        org.json.JSONObject pm = new org.json.JSONObject(
                                                Plugin.readText(new java.io.File(pdir, "manifest.json")));
                                        java.util.List<PluginLint.Issue> issues = PluginLint.check(pdir, pm);
                                        writeTestLog("lint issues=" + issues.size());
                                        for (PluginLint.Issue is : issues) {
                                            writeTestLog("  " + is.toString());
                                        }
                                    } catch (Throwable e) {
                                        writeTestLog("lint err=" + e);
                                    }
                                } else {
                                    writeTestLog("lint: 没找到测试插件目录");
                                }
                                Kernel.setOn(MainActivity.this, "llm", true);
                            } catch (Throwable e) {
                                writeTestLog("kernel test error=" + e);
                            }


Runtime rt = Runtime.getRuntime();
                            writeTestLog("mem used=" + ((rt.totalMemory() - rt.freeMemory()) / 1048576)
                                    + "MB max=" + (rt.maxMemory() / 1048576) + "MB");
                            android.util.Log.i("ARNPDF", "pdf err=" + err + " ms=" + ms
                                    + " size=" + (pdf.exists() ? pdf.length() : -1));
                            if (pdf.exists()) {
                                java.io.File pub = new java.io.File("/sdcard/Download/pdftest.pdf");
                                try (java.io.FileInputStream in = new java.io.FileInputStream(pdf);
                                     java.io.FileOutputStream fo = new java.io.FileOutputStream(pub)) {
                                    byte[] b = new byte[8192]; int n;
                                    while ((n = in.read(b)) > 0) fo.write(b, 0, n);
                                }
                                android.util.Log.i("ARNPDF", "copied to " + pub);
                            }
                        } catch (Throwable t) {
                            android.util.Log.e("ARNPDF", "fail", t);
                            writeTestLog("FAIL " + android.util.Log.getStackTraceString(t));
                        }
                    }
                }).start();
            }
        } catch (Throwable ignored) {}

        // 启动时清掉历史遗留的空会话（点 ＋ 从没发过消息的那些）
        try {
            Session.pruneEmpty(this, prefs.getString("session_id", ""));
        } catch (Throwable ignored) {}

        startStallWatchdog();

        // 插件目录默认指向官方示例源（用户可在设置里改成任何同格式地址）
        try {
            if (prefs.getString("market_url", "").isEmpty()) {
                prefs.edit().putString("market_url", Market.OFFICIAL_INDEX).apply();
            }
        } catch (Throwable ignored) {}

        // 外部导入入口：am start … --es import_src "包名/清单URL/catalog:目录URL"
        // 转到设置页去执行（SettingsActivity 不导出，只能由本应用内部拉起）。
        try {
            String imp = getIntent() == null ? null : getIntent().getStringExtra("import_src");
            if (imp != null && !imp.trim().isEmpty()) {
                prefs.edit().putString("market_pending", imp.trim()).apply();
                getIntent().removeExtra("import_src");
                startActivity(new android.content.Intent(this, SettingsActivity.class));
            }
        } catch (Throwable ignored) {}
        // 老版本的默认推理等级是 max（"分析请求"能跑几分钟）。迁移一次到 high，
        // 之后用户自己改的值不再覆盖。
        if (!prefs.getBoolean("effort_migrated", false)) {
            LlmCfg.ensureEffort(this);
            if ("max".equals(Prefs.get(this).getString("reasoning_effort", ""))) {
                prefs.edit().putString("reasoning_effort", "high").apply();
            }
            prefs.edit().putBoolean("effort_migrated", true).apply();
        }
        // 旧版本可能存了已下线的 deepseek-v4-pro：只在 deepseek 家、且模型不在清单里时回落。
        // 不能再无条件写死 —— 换了服务商也会被改回 flash，自动识别就白做了。
        model = LlmCfg.model(this);
        if ("deepseek".equals(LlmCfg.providerId(this))) {
            boolean known = false;
            for (LlmCfg.Model mm : LlmCfg.modelsFor("deepseek")) {
                if (mm.id.equals(model)) { known = true; break; }
            }
            if (!known) {
                model = "deepseek-flash";
                prefs.edit().putString("model", model).apply();
            }
        }
        // 换包名后第一次启动：把上一版导出的东西搬回来（必须早于任何 prefs 读取）
        Prefs.migrate(this);
        Browser.init(this);
        android.util.Log.i("ARN", "新 prefs 键数=" + Prefs.get(this).getAll().size()
                + " onboarded=" + Prefs.get(this).getBoolean("onboarded", false)
                + " file=" + new File(getFilesDir().getParentFile(), "shared_prefs").getAbsolutePath());
        migratedNote = Migrate.importIfPresent(this);
        Secret.migrate(prefs);
        Schedule.arm(this);
        dark = isNight();
        applySystemBars();
        // 不再有独立的环境准备页：启动动画里已经包含"授权 + 填 key"两步，
        // 再挡一页只是让人多点一次。这里只记住"启动过一次"。
        if (!prefs.getBoolean("onboarded", false)) {
            prefs.edit().putBoolean("onboarded", true).apply();
        }
        // 冷启动底色：主题是 Material.Light，窗口先白一下再被内容盖住，
// 看起来就像"闪了一下旧界面"。先把窗口刷成页面底色。
        getWindow().getDecorView().setBackgroundColor(Skin.ui(this).paper());
        // 外观走服务：默认值与原来完全一致，所以这行不改观感，只是把"颜色从哪来"换个地方 catch (Throwable ignored) {}
        // 能力包必须在界面之前装好：外观服务在 Agent 构造时才注册的话，
        // 这里取到的是 Fallback（浅色），改主题等于没改。
        try {
            Pkgs.installAll();
            Pkgs.loadDex(this);
        } catch (Throwable ignored) {}
        // 验收用：--es screen settings 直接进设置页（SettingsActivity 未导出，adb 拉不起来）
        try {
            String scr = getIntent() == null ? null : getIntent().getStringExtra("screen");
            if ("settings".equals(scr)) {
                startActivity(new android.content.Intent(this, SettingsActivity.class));
            }
        } catch (Throwable ignored) {}
        Skin.applyFrom(Skin.ui(this));
        View rootView = withDrawer(buildUi());
        rootView.setBackgroundColor(Skin.ui(this).paper());
        setContentView(rootView);
        uiPlugins = UiPlugins.load(this);
        refreshDrawer();
        ExtRenderer.setHost(hostActions);
        ExtRenderer.setHostOwner("main");
        Builtins.registerOnce();          // 内置贡献只注册一次（幂等）
        registerPluginContributions();    // 已启用的插件把贡献注册进来
        initSession();
        refreshBalance();
        if (migratedNote != null) note(migratedNote);
        autoResumeIfNeeded();

        new Thread(new Runnable() {
            @Override public void run() {
                final boolean r = Shell.hasRoot();
                ui.post(new Runnable() {
                    @Override public void run() { setRoot(r); }
                });
            }
        }).start();

        // 启动动画里已经问过 key（填了或明确跳过）：这里不再弹第二次，
        // 用户真要发消息时 onSend 还会再拦一次。
        boolean askedInStartup = prefs.getBoolean("startup_key_asked", false);
        if (apiKey().isEmpty() && !askedInStartup) {
            askKey();
        } else {
            refreshMeta();
        }

        if (getIntent() != null && getIntent().getBooleanExtra("edit_key", false)) {
            askKey();
        }
        // adb/外部投递的 prompt 只能消费一次：
        // 之前没清掉 extra，进程被重装/重建后同一个 intent 会再次触发，
        // 于是"刚开的新会话"莫名其妙自己开始跑任务。
        String p = acceptExternalPrompt(getIntent());
        if (getIntent() != null) getIntent().removeExtra("prompt");
        // 配置变更/进程重建（savedInstanceState != null）时不再重放
        if (p != null && !p.trim().isEmpty() && savedInstanceState == null) {
            input.setText(p.trim());
            if (!apiKey().isEmpty()) onSend();
        }
    }


    /** 外部指令的令牌：随机串存在偏好里，界面里能看到，adb 调用要带上。 */
    public static String extToken(android.content.Context c) {
        android.content.SharedPreferences p = Prefs.get(c);
        String t = p.getString("ext_token", "");
        if (t == null || t.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            java.util.Random r = new java.util.Random();
            for (int i = 0; i < 16; i++) sb.append("0123456789abcdef".charAt(r.nextInt(16)));
            t = sb.toString();
            p.edit().putString("ext_token", t).apply();
        }
        return t;
    }

    /**
     * 外部投递的 prompt 必须带对令牌，否则一律忽略。
     *
     * 为什么需要：MainActivity 是 exported，任意 App 都能 am start -es prompt 驱动 agent；
     * 而 agent 手里有 shell，等于「任意 App → shell」。令牌把这条链断掉。
     * 例外：设置里可以显式打开「允许无令牌外部调用」（调试/自动化用，默认关）。
     */
    private String acceptExternalPrompt(android.content.Intent it) {
        if (it == null) return null;
        String prompt = it.getStringExtra("prompt");
        if (prompt == null || prompt.trim().isEmpty()) return null;

        boolean allowNoToken = Prefs.get(this).getBoolean("ext_prompt_open", false);
        String given = it.getStringExtra("token");
        String want = extToken(this);
        boolean ok = allowNoToken || (given != null && given.equals(want));
        if (!ok) {
            android.util.Log.w("ARNSEC", "拒绝了无令牌的外部指令");
            android.widget.Toast.makeText(this,
                    "外部指令被拒绝：缺少有效令牌（设置 → 环境 里能看到令牌）",
                    android.widget.Toast.LENGTH_LONG).show();
            return null;
        }
        android.util.Log.i("ARNSEC", "接受外部指令（令牌校验通过）");
        return prompt;
    }

    /** 主界面是否还活着（进程在、Activity 没销毁）。启动动画据此判断要不要重放。 */
    private static volatile boolean LIVE = false;

    public static boolean isAlive() { return LIVE; }

    private boolean isNight() {
        int m = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return m == Configuration.UI_MODE_NIGHT_YES;
    }


    /** 把上下文占用画成刻度：前 n 格橙色，其余发丝灰。 */
    private void paintCtxTicks(int pct) {
        if (ctxTicks == null) return;
        int n = Math.max(0, Math.min(24, Math.round(pct * 24f / 100f)));
        for (int i = 0; i < ctxTicks.getChildCount(); i++) {
            View t = ctxTicks.getChildAt(i);
            if (t == null) continue;
            t.setBackgroundColor(i < n ? getColor(R.color.accent) : 0x22000000);
        }
        // 占用越高，刻度越"跳"一下：给个 120ms 的轻微缩放，像仪表在跳字
        ctxTicks.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        ctxTicks.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                    }
                }).start();
    }

    private void applySystemBars() {
        int bg = Skin.ui(this).paper();
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        // 档案板只有暖白纸一种底，图标固定深色（否则深色模式下白图标看不见）
        flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    // ---------------- 布局 ----------------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Skin.colorOf(this, R.color.bg_base, getColor(R.color.bg_base)));

        // 顶栏
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(20), dp(6));

        TextView menuBtn = new TextView(this);
        menuBtn.setText("☰");
        menuBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        menuBtn.setTextColor(getColor(R.color.label_secondary));
        menuBtn.setPadding(0, 0, dp(14), 0);
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDrawer(); }
        });
        header.addView(menuBtn);

        headerTitle = new TextView(this);
        headerTitle.setText("ArsNova Agens");
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        headerTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        headerTitle.setLetterSpacing(0.04f);
        headerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        headerTitle.setLetterSpacing(0.08f);
        headerTitle.setTextColor(getColor(R.color.label_primary));
        // 档案式读数行：REV + 当前会话，等宽、次级色，贴在标题下方
        headerRev = new TextView(this);
        headerRevView = headerRev;
        headerRev.setText("REV 0.1.0 · SESSION");
        headerRev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
        headerRev.setTypeface(android.graphics.Typeface.MONOSPACE);
        headerRev.setLetterSpacing(0.2f);
        headerRev.setTextColor(getColor(R.color.label_caption));
        headerRev.setPadding(0, dp(1), 0, 0);
        // 读数行必须单行：会话名长的时候不能换行把标题挤成两行
        headerRev.setSingleLine(true);
        headerRev.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.addView(headerTitle);
        titleBox.addView(headerRev);
        header.addView(titleBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View spacer = new View(this);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        // 新会话挪到右上角：原来挤在底栏最右、字号最小，最难找
        TextView newBtn = new TextView(this);
        newBtn.setText("＋");
        newBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        newBtn.setTextColor(getColor(R.color.label_primary));
        newBtn.setGravity(Gravity.CENTER);
        newBtn.setPadding(dp(16), dp(2), dp(2), dp(8));
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onFresh(); }
        });
        header.addView(newBtn);

        // 设过 key 之后没有入口改：长按表头重新打开设置
        header.setLongClickable(true);
        header.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                askKey();
                return true;
            }
        });
        root.addView(header);

        // 第二行按桌面版改成标签页（对话 / 轨迹 / 上下文），模型与余额挤到右侧
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(dp(20), 0, dp(20), 0);

        // 电脑端那两个标签（轨迹 / 上下文）是插件带来的功能，手机端没有，不做假界面。
        // 这里只保留和桌面一致的右侧胶囊：模型 · 推理、余额。
        View tabGap = new View(this);
        metaRow.addView(tabGap, new LinearLayout.LayoutParams(0, 1, 1f));
        // 左侧留空：桌面端的标签栏来自插件，手机端不伪造

        metaRow.setPadding(dp(20), 0, dp(20), dp(10));

        headerMeta = new TextView(this);
        headerMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        headerMeta.setTextColor(getColor(R.color.label_secondary));
        headerMeta.setSingleLine(true);
        headerMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerMeta.setBackgroundResource(R.drawable.bg_chip);
        headerMeta.setPadding(dp(10), dp(5), dp(10), dp(5));
        headerMeta.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQuickSettings(); }
        });
        // 模型/推理胶囊已移入输入框，顶栏这里不再重复

        // 右：余额胶囊。只显示余额——每轮的 token/花费不再占界面。
        ledger = new TextView(this);
        ledger.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        ledger.setTextColor(getColor(R.color.label_secondary));
        ledger.setBackgroundResource(R.drawable.bg_chip);
        ledger.setPadding(dp(11), dp(6), dp(11), dp(6));
        ledger.setSingleLine(true);
        ledger.setGravity(Gravity.CENTER);
        ledger.setText("余额 –");
        ledger.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!Secret.hasKey(prefs)) { askKey(); return; }
                balanceAge = 0;
                refreshBalance();
                toast("正在查余额…");
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(8);
        metaRow.addView(ledger, blp);

        root.addView(metaRow);

        View div1 = new View(this);
        div1.setBackgroundColor(getColor(R.color.border_l1));
        root.addView(div1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // 对话流
        scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        // 桌面版右侧有一条常驻的细指示条，这里用系统滚动条实现（常显、细、低对比）
        scroller.setVerticalScrollBarEnabled(true);
        scroller.setScrollbarFadingEnabled(false);
        scroller.setScrollBarSize(dp(3));
        // 跟随与否由用户手势决定：离开底部超过 8dp 就停手。
        // 之前用 120dp 阈值，往上滑一点点仍被当成"在底部"，于是被拽回去。
        scroller.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int oldX, int oldY) {
                if (!(v instanceof ScrollView)) return;
                ScrollView sv = (ScrollView) v;
                if (sv.getChildCount() == 0) { stickToBottom = true; return; }
                View child = sv.getChildAt(0);
                int gap = child.getBottom() - (sv.getScrollY() + sv.getHeight());
                stickToBottom = gap <= dp(8);
            }
        });
        scroller.setClipToPadding(false);
        transcript = new LinearLayout(this);
        transcript.setOrientation(LinearLayout.VERTICAL);
        transcript.setPadding(dp(20), dp(14), dp(20), dp(20));
        transcript.addView(buildEmptyState());
        scroller.addView(transcript, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View div2 = new View(this);
        div2.setBackgroundColor(getColor(R.color.border_l1));
        root.addView(div2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // 环境提醒（缺东西时常驻，但不吵人：灰字 + 低对比底）
        envBanner = new TextView(this);
        envBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        envBanner.setTextColor(getColor(R.color.label_caption));
        envBanner.setBackgroundColor(Skin.colorOf(this, R.color.bg_subtle, getColor(R.color.bg_subtle)));
        envBanner.setPadding(dp(20), dp(9), dp(20), dp(9));
        envBanner.setVisibility(View.GONE);
        envBanner.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(); }
        });
        root.addView(envBanner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 生成进度：长回复时让用户知道"还在写"，而不是盯着一个不动的界面
        genStatus = new TextView(this);
        genStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        genStatus.setTextColor(getColor(R.color.label_caption));
        genStatus.setPadding(dp(10), dp(4), dp(10), dp(4));
        genStatus.setBackgroundResource(R.drawable.bg_chip);
        genStatus.setVisibility(View.GONE);
        LinearLayout genWrap = new LinearLayout(this);
        genWrap.setPadding(dp(22), dp(2), dp(22), dp(2));
        genWrap.addView(genStatus);
        genStatus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showTodoSheet(); }
        });
        root.addView(genWrap);

        // 输入区：形状与排布由 chat 包提供，宿主只实现动作
        ChatUi.ComposerBlock comp = Skin.chat(this).composer(this, new ChatUi.Callbacks() {
            @Override public void onSend() { MainActivity.this.onSend(); }
            @Override public void onStop() { MainActivity.this.onAbort(); }
            @Override public void onAttach() { MainActivity.this.pickFile(); }
            @Override public void onTier() { MainActivity.this.showTierSheet(); }
            @Override public void onSettings() { MainActivity.this.showQuickSettings(); }
            @Override public boolean running() { return running; }
            @Override public String tierLabel() { return MainActivity.this.tierLabel(); }
            @Override public String modelLabel() { return MainActivity.this.modelShort() + " · " + MainActivity.this.effortLabel(); }
        });
        input = comp.input;
        sendBtn = comp.send;
        chipTier = comp.tier;
        headerMeta = comp.meta;
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { refreshSendIcon(); }
        });
        LinearLayout.LayoutParams composerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        composerLp.leftMargin = dp(20);
        composerLp.rightMargin = dp(20);
        composerLp.topMargin = dp(6);
        root.addView(comp.view, composerLp);

        // 底部状态条：桌面版是**纯文字小字 + 图标**，不是一组胶囊。
        // 齿轮固定在右侧，不跟着滚动跑掉。
        LinearLayout barOuter = new LinearLayout(this);
        barOuter.setOrientation(LinearLayout.HORIZONTAL);
        barOuter.setGravity(Gravity.CENTER_VERTICAL);
        barOuter.setPadding(dp(16), dp(2), dp(8), dp(6));

        android.widget.HorizontalScrollView barScroll = new android.widget.HorizontalScrollView(this);
        barScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        // 档案式刻度条：24 格，橙色段长度 = 上下文占用。
        // 和启动动画底那排进度刻度同一语法，不是普通的文字标签。
        ctxTicks = new LinearLayout(this);
        ctxTicks.setOrientation(LinearLayout.HORIZONTAL);
        ctxTicks.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 24; i++) {
            View tick = new View(this);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    dp(2), dp(7));
            tlp.rightMargin = dp(2);
            tick.setLayoutParams(tlp);
            tick.setBackgroundColor(0x22000000);
            ctxTicks.addView(tick);
        }
        LinearLayout.LayoutParams ticksLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ticksLp.rightMargin = dp(10);
        bar.addView(ctxTicks, ticksLp);

        chipCtx = flat("上下文 —");
        bar.addView(chipCtx);

        chipHit = flat("缓存命中 —");
        bar.addView(chipHit);

        chipSpeed = flat("— tok/s");
        chipSpeed.setVisibility(View.GONE);
        bar.addView(chipSpeed);

        chipAgents = flat("");
        chipAgents.setVisibility(View.GONE);
        bar.addView(chipAgents);

        chipBattery = flat(batteryLabel());
        bar.addView(chipBattery);

        // 包贡献的状态位：谁想让顶栏出现"电脑在线 / 索引中"这类小字，
        // 就往 Ext.STATUS 里注册一条，宿主只负责画 —— 不用改这里。
        try {
            for (Ext.Contribution cbi : Ext.list(Ext.STATUS)) {
                if (cbi == null) continue;
                final String label = cbi.label == null ? "" : cbi.label;
                String val = cbi.subtitle == null ? "" : cbi.subtitle;
                if (label.isEmpty() && val.isEmpty()) continue;
                TextView st = flat(val.isEmpty() ? label : label + " " + val);
                bar.addView(st);
            }
        } catch (Throwable ignored) {}

        barScroll.addView(bar);
        barOuter.addView(barScroll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 工作区胶囊已去掉：内置工作区就叫「完全权限」，摆在输入区会被误认成权限开关。
        // 切换入口在抽屉的「切换 / 新建工作区」。

        // 桌面版右下角没有齿轮；设置入口在抽屉里（见 openDrawer）

        root.addView(barOuter);
        return root;
    }



    /** 桌面版状态栏那种"纯文字 + 图标"的小字，没有胶囊底。 */
    private TextView flat(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextColor(getColor(R.color.label_caption));
        t.setPadding(0, dp(2), dp(16), dp(2));
        t.setSingleLine(true);
        return t;
    }

    private TextView chip(String label, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextColor(getColor(R.color.label_tertiary));
        t.setBackgroundResource(R.drawable.bg_chip);
        t.setPadding(dp(9), dp(5), dp(9), dp(5));
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(l);
        return t;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(7);
        return lp;
    }

    /** 显示一页隔离插件渲染出来的界面。 */
    private void showPageView(android.view.View body, String title) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFFF4F3F1);
        android.widget.TextView h = new android.widget.TextView(this);
        h.setText(title);
        h.setTextSize(17);
        h.setTextColor(0xFF1B1B1C);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        h.setPadding(pad, pad, pad, pad / 2);
        box.addView(h);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(body);
        box.addView(sv, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        new android.app.AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void deleteTree(java.io.File f) {
        if (f == null || !f.exists()) return;
        java.io.File[] kids = f.listFiles();
        if (kids != null) for (java.io.File k : kids) deleteTree(k);
        f.delete();
    }

    private void writeJson(java.io.File f, org.json.JSONObject o) throws Exception {
        java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
        fo.write(o.toString().getBytes("UTF-8"));
        fo.close();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    // ---------------- 消息渲染 ----------------

    /** 空状态：对齐桌面版的欢迎页——字标 + 一句话 + 几个可以直接点的起手式。 */
    private View buildEmptyState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(6), dp(72), dp(6), dp(20));
        box.setTag("empty");

        TextView w = new TextView(this);
        w.setText("ArsNova Agens");
        w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        w.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        w.setLetterSpacing(0.08f);
        w.setTextColor(getColor(R.color.label_primary));
        w.setPadding(0, 0, 0, dp(4));
        box.addView(w);

        TextView sub = new TextView(this);
        sub.setText("AGENT THAT WORKS ON YOUR PHONE");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        sub.setTypeface(android.graphics.Typeface.MONOSPACE);
        sub.setLetterSpacing(0.28f);
        sub.setTextColor(getColor(R.color.label_caption));
        sub.setPadding(0, dp(4), 0, dp(22));
        box.addView(sub);

        // 一道刻度：把"测量"这个母题带进首屏
        Skin.TicksView ticks = new Skin.TicksView(this);
        ticks.setTotal(28);
        ticks.setRatio(0.32f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14));
        tlp.bottomMargin = dp(10);
        box.addView(ticks, tlp);

        View rule = new View(this);
        rule.setBackgroundColor(0x1A000000);
        box.addView(rule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        String[] hints = {
                "看看当前屏幕上有什么",
                "在工作区写个 hello.py",
                "用 net_fetch 抓一下 example.com",
        };
        int hintNo = 0;
        for (final String h : hints) {
            hintNo++;
            LinearLayout rowH = new LinearLayout(this);
            rowH.setOrientation(LinearLayout.HORIZONTAL);
            rowH.setGravity(Gravity.CENTER_VERTICAL);
            rowH.setPadding(dp(2), dp(14), dp(2), dp(14));

            TextView idx = new TextView(this);
            idx.setText(String.format(java.util.Locale.US, "%02d", hintNo));
            idx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            idx.setTypeface(android.graphics.Typeface.MONOSPACE);
            idx.setTextColor(Skin.ACCENT);
            idx.setPadding(0, 0, dp(14), 0);
            rowH.addView(idx);

            TextView t = new TextView(this);
            t.setText(h);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            t.setTextColor(getColor(R.color.label_secondary));
            t.setBackground(null);
            rowH.addView(t);
            rowH.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    input.setText(h);
                    input.setSelection(h.length());
                    input.requestFocus();
                }
            });
            box.addView(rowH, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            View hz = new View(this);
            hz.setBackgroundColor(0x14000000);
            box.addView(hz, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        }
        return box;
    }

    private void hideEmptyState() {
        if (transcript == null) return;
        for (int i = transcript.getChildCount() - 1; i >= 0; i--) {
            if ("empty".equals(transcript.getChildAt(i).getTag())) {
                transcript.removeViewAt(i);
            }
        }
    }

    /**
     * 清空对话流时必须复位这些引用。
     *
     * 它们是"上一次渲染留下的 View 指针"：transcript.removeAllViews() 之后那些 View 已经脱离，
     * 但字段还指着它们，于是新的工具行被追加进看不见的孤儿容器里（表现为整组工具行消失）。
     */
    private void resetTranscriptRefs() {
        execGroupBody = null;
        execGroupHeader = null;
        execGroupMeta = null;
        copyBar = null;
        lastSegment = "";
        assistantView = null;
        thinkingBlock = null;
    }


    /**
     * 消息装饰：在气泡上方插一枚标签（扩展点 message）。
     *
     * 不改气泡本身——那是聊天界面的核心，重写风险高；插件能做的
     * 是"按角色/内容给消息加注记"，这对提示、告警、来源标记够用了。
     */
    private void attachDecorators(View v) {
        try {
            String role = v.getTag() instanceof String ? (String) v.getTag() : "";
            String text = "";
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup g = (android.view.ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View child = g.getChildAt(i);
                    if (child instanceof TextView) {
                        text = ((TextView) child).getText().toString();
                        break;
                    }
                }
            } else if (v instanceof TextView) {
                text = ((TextView) v).getText().toString();
            }
            java.util.List<String> labels = Ext.decoratorsFor(role, text);
            if (labels.isEmpty()) return;

            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.bottomMargin = dp(4);
            for (String label : labels) {
                TextView chip = new TextView(this);
                chip.setText("◈ " + label);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                chip.setTextColor(getColor(R.color.label_secondary));
                chip.setPadding(dp(7), dp(2), dp(7), dp(2));
                chip.setBackgroundColor(Skin.colorOf(this, R.color.bg_subtle, getColor(R.color.bg_subtle)));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = dp(6);
                bar.addView(chip, lp);
            }
            // 插到这条消息之前
            int index = transcript.indexOfChild(v);
            if (index >= 0) transcript.addView(bar, index, barLp);
        } catch (Throwable ignored) {}
    }

    private void addView(View v) {
        hideEmptyState();
        attachDecorators(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        v.setAlpha(0f);
        v.setTranslationY(dp(6));
        transcript.addView(v, lp);
        v.animate().alpha(1f).translationY(0f).setDuration(160)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
        scrollDown();
    }

    /**
     * 自动滚动。
     *
     * 以前只要模型开始输出（包括思考阶段）就强制拉到底，用户往上翻着看历史会被拽回来。
     * 现在只有"本来就在底部附近"才跟着滚；用户主动上翻就保持不动。
     * 用户自己发消息、切换会话时仍然强制到底——那是明确的意图。
     */
    private void scrollDown() { scrollDown(false); }

    private void scrollDown(final boolean force) {
        scroller.post(new Runnable() {
            @Override public void run() {
                if (!force && !stickToBottom) return;   // 用户已经往上翻了，不打扰
                scroller.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    /** 距离底部 120dp 以内算"在看最新内容"。 */
    private boolean nearBottom() {
        if (scroller == null || scroller.getChildCount() == 0) return true;
        View child = scroller.getChildAt(0);
        int gap = child.getBottom() - (scroller.getScrollY() + scroller.getHeight());
        return gap <= dp(120);
    }

    /**
     * 用户消息可能是纯字符串，也可能是 [{type:text},{type:image_url,image_url:{url:data:...}}]。
     * 以前直接 optString("content")，带图的消息会把整段 base64 当文本铺满屏幕。
     */
    private void addUserMessage(JSONObject m) {
        Object raw = m.opt("content");
        if (raw instanceof JSONArray) {
            JSONArray parts = (JSONArray) raw;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part;
                try { part = parts.getJSONObject(i); } catch (Exception e) { continue; }
                String type = part.optString("type", "");
                if (type.contains("image")) {
                    JSONObject u = part.optJSONObject("image_url");
                    String url = u == null ? part.optString("url", "") : u.optString("url", "");
                    addUserImage(url);
                } else {
                    String t = part.optString("text", "");
                    if (!t.isEmpty()) addUserBubble(t);
                }
            }
            return;
        }
        String text = m.optString("content", "");
        if (text.startsWith("data:image")) { addUserImage(text); return; }
        addUserBubble(text);
    }

    /** data URL → Bitmap → 气泡里的图片（宽度不超过屏宽 62%）。 */
    private void addUserImage(String dataUrl) {
        try {
            int comma = dataUrl.indexOf("base64,");
            if (comma < 0) { addUserBubble("［图片］"); return; }
            byte[] bin = android.util.Base64.decode(dataUrl.substring(comma + 7),
                    android.util.Base64.DEFAULT);
            android.graphics.Bitmap bm = android.graphics.BitmapFactory
                    .decodeByteArray(bin, 0, bin.length);
            if (bm == null) { addUserBubble("［图片］"); return; }

            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageBitmap(bm);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_START);

            int maxW = (int) (getResources().getDisplayMetrics().widthPixels * 0.62f);
            LinearLayout outer = new LinearLayout(this);
            outer.setOrientation(LinearLayout.HORIZONTAL);
            outer.setGravity(Gravity.END);
            outer.setPadding(0, dp(6), dp(2), dp(2));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Math.min(bm.getWidth(), maxW), LinearLayout.LayoutParams.WRAP_CONTENT);
            outer.addView(iv, ilp);
            transcript.addView(outer);
            scrollDown();
        } catch (Throwable t) {
            addUserBubble("［图片］");
        }
    }

    /** 用户消息：右对齐气泡，和桌面版一致（浅蓝底，不是自己的头像）。 */
    private void addUserBubble(String text) {
        // 外观由 chat 包提供：宿主只说"来一条用户消息"，怎么画由包决定
        addView(Skin.chat(this).userBubble(this, text, nowLabel()));
    }

    /** 桌面版那行「11月23日 23:59」。 */
    private String nowLabel() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return (c.get(java.util.Calendar.MONTH) + 1) + "月" + c.get(java.util.Calendar.DAY_OF_MONTH)
                + "日 " + String.format("%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE));
    }

    /** 系统提示：居中的小字，不抢视觉。 */
    private void addNotice(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextColor(getColor(R.color.label_caption));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(2), 0, dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        transcript.addView(t, lp);
    }

    /** 工具调用：一行卡片，等宽名字 + 灰色细节。 */
    /** 桌面版把每一步说成人话（运行命令 / 读文件 …），这里照做。 */
    /** 动作名成对：进行时说"正在X"，完成后说"X了"（电脑版就是这样）。 */
    /**
     * 工具行的动词。桌面的写法是「名词性动作」，不带"了"：
     * `运行命令`、`读取`、`编辑`——后面跟模型自己写的一句"要做什么"。
     */
    /**
     * 历史重放时拿到的是原始 arguments JSON。命令类优先用它自己写的 description，
     * 否则退回命令/代码首行——否则内层行会把整串 JSON 显示出来。
     */
    /**
     * 兜底美化：有些工具（job_output 之类）没给自定义文案，detail 会是整串 arguments JSON。
     * 这里挑最像"在做什么"的字段显示，实在没有就拼接前两个键值。
     */
    private static String prettyDetail(String detail) {
        if (detail == null) return "";
        String d = detail.trim();
        if (!d.startsWith("{")) return detail;
        try {
            JSONObject o = new JSONObject(d);
            String[] prefer = {"description", "task", "command", "query", "url", "path", "id", "name", "to"};
            for (String k : prefer) {
                String v = o.optString(k, "");
                if (!v.isEmpty()) {
                    if (v.length() > 60) v = v.substring(0, 60) + "…";
                    return k.equals("description") ? v : (k + " " + v);
                }
            }
            StringBuilder sb = new StringBuilder();
            java.util.Iterator<String> it = o.keys();
            int n = 0;
            while (it.hasNext() && n < 2) {
                String k = it.next();
                if (sb.length() > 0) sb.append("  ");
                sb.append(k).append('=').append(o.optString(k, ""));
                n++;
            }
            return sb.length() == 0 ? "" : sb.toString();
        } catch (Throwable t) {
            return detail;
        }
    }

    private static String detailFromArgs(String name, String argsJson) {
        if (argsJson == null || argsJson.trim().isEmpty()) return "";
        if (!"sh".equals(name) && !"python".equals(name)) return argsJson;
        try {
            JSONObject o = new JSONObject(argsJson);
            String d = o.optString("description", "").trim();
            if (!d.isEmpty()) return d;
            if ("sh".equals(name)) return o.optString("command", "").trim();
            String code = o.optString("code", "").trim();
            return code.isEmpty() ? "" : code.split("\\n")[0];
        } catch (Throwable t) {
            return argsJson;
        }
    }

    private static String verbOf(String tool, boolean done) {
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
    /** 还没收到完成回执的工具芯片。一次请求可能并行发多个工具，所以要按名字配对。 */
    private static final class PendingTool {
        final String name;
        final TextView view;
        final TextView meta;
        final String base;
        final String doneLabel;

        PendingTool(String name, TextView view, TextView meta, String base, String doneLabel) {
            this.name = name;
            this.view = view;
            this.meta = meta;
            this.base = base;
            this.doneLabel = doneLabel;
        }
    }

    private final java.util.List<PendingTool> pendingTools = new java.util.ArrayList<>();

    private void addToolChip(String name, String detail) {
        addToolChip(name, detail, false);
    }

    /**
     * 工具芯片。
     *
     * done=true 用于历史重放：那些调用早就结束了，不该显示"正在…"。
     * 之前重放一律画成进行时，所以老会话里满屏"正在运行命令"。
     */
    private void addToolChip(String name, String detail, boolean done) {
        detail = prettyDetail(detail);
        boolean shellish = "sh".equals(name) || "python".equals(name);
        if (shellish) { addShellRow(name, detail, done); return; }
        execGroupBody = null;   // 非命令类工具：下次命令重新开一组

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, dp(4), dp(6), dp(4));

        // 桌面版就是这样一行：chevron + 人话动作，浅灰小字，没有任何底色或竖线
        // 卡片内容交给渲染器：插件可以覆盖文案/图标/颜色（扩展点 toolstyle）
        String doneLabel = verbOf(name, true);
        String verb = verbOf(name, done);
        ToolCard.Built built = ToolCard.build(this, name, verb, detail, done);
        TextView nm = built.name;
        TextView dt = built.detail;
        card.addView(built.row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!done) {
            lastToolName = nm;
            lastToolMeta = dt;
            lastToolBase = detail == null ? "" : detail;
            lastToolLabel = doneLabel;
            pendingTools.add(new PendingTool(name, nm, dt, lastToolBase, doneLabel));
        }

        addView(card);
    }

    /**
     * 命令类工具画成两层，和桌面版一致：
     *   外层  ▸ 正在执行命令 / › 执行了命令
     *   内层      正在运行命令 · <一句话>  →  运行命令 · <一句话>
     */
    /** 命令行标题所在的分组 → 它的内容容器（标题的下一个兄弟）。 */
    private View findBodyOf(View header) {
        View parent = (View) header.getParent();         // head
        if (!(parent instanceof LinearLayout)) return null;
        View group = (View) parent.getParent();          // group
        if (!(group instanceof LinearLayout)) return null;
        LinearLayout g = (LinearLayout) group;
        int i = g.indexOfChild(parent);
        if (i >= 0 && i + 1 < g.getChildCount()) return g.getChildAt(i + 1);
        return null;
    }

    private void addShellRow(String name, String detail, boolean done) {
        try { addShellRow0(name, detail, done); }
        catch (Throwable t) {
            android.util.Log.e("ARN", "addShellRow failed: " + t, t);
        }
    }

    private void addShellRow0(String name, String detail, boolean done) {
        if (execGroupBody == null) {
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setPadding(0, dp(4), 0, dp(2));

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);

            execGroupVerb = done ? "执行了命令" : "正在执行命令";
            execGroupCollapsed = false;
            execGroupHeader = new TextView(this);
            execGroupHeader.setText("▾ " + execGroupVerb);
            execGroupHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            execGroupHeader.setTextColor(getColor(R.color.label_secondary));
            final TextView fHead = execGroupHeader;
            execGroupHeader.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // 不能用字段：新建一组后字段已经指向别的组，点老组会 NPE（闪退）
                    View body = findBodyOf(fHead);
                    if (body == null) return;
                    boolean hide = body.getVisibility() == View.VISIBLE;
                    body.setVisibility(hide ? View.GONE : View.VISIBLE);
                    String t = fHead.getText().toString();
                    if (t.startsWith("▾ ") || t.startsWith("▸ ")) t = t.substring(2);
                    fHead.setText((hide ? "▸ " : "▾ ") + t);
                }
            });
            head.addView(execGroupHeader);

            execGroupMeta = new TextView(this);
            execGroupMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            execGroupMeta.setTextColor(getColor(R.color.label_caption));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = dp(10);
            head.addView(execGroupMeta, mlp);

            group.addView(head);

            execGroupBody = new LinearLayout(this);
            execGroupBody.setOrientation(LinearLayout.VERTICAL);
            execGroupBody.setPadding(dp(16), dp(2), 0, 0);   // 缩进：它是外层的子项
            group.addView(execGroupBody);

            transcript.addView(group);
            scrollDown();
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(0, dp(3), dp(6), dp(3));

        TextView nm = new TextView(this);
        String doneLabel = "运行命令";
        boolean hasDetail = detail != null && !detail.trim().isEmpty();
        nm.setText((done ? "› " : "▾ ") + (done ? doneLabel : "正在运行命令")
                + (hasDetail ? " ·" : ""));
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        nm.setTextColor(getColor(done ? R.color.label_tertiary : R.color.label_secondary));
        card.addView(nm);

        TextView dt = new TextView(this);
        dt.setText(detail == null ? "" : detail);
        dt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dt.setTextColor(getColor(R.color.label_caption));
        dt.setSingleLine(true);
        dt.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dlp.leftMargin = dp(8);
        card.addView(dt, dlp);

        execGroupBody.addView(card);
        if (!done) {
            execGroupCollapsed = false;
            execGroupBody.setVisibility(View.VISIBLE);
            if (execGroupHeader != null) execGroupHeader.setText("▾ " + execGroupVerb);
        }

        if (!done) {
            lastToolName = nm;
            lastToolMeta = dt;
            lastToolBase = detail == null ? "" : detail;
            lastToolLabel = doneLabel;
            pendingTools.add(new PendingTool(name, nm, dt, lastToolBase, doneLabel));
        }
        scrollDown();
    }

    private void addError(String msg) {
        TextView t = new TextView(this);
        t.setText("错误 · " + msg);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(getColor(R.color.danger));
        t.setBackgroundResource(R.drawable.bg_card);
        t.setPadding(dp(11), dp(8), dp(11), dp(8));
        t.setTextIsSelectable(true);
        addView(t);
    }

    /** 思考块：默认展开，正文一来就收起成一行（桌面版是这个行为）。 */
    /**
     * 思考块：一行摘要 + 可展开原文。
     *
     * 流式期间**不刷正文**（折叠着刷是纯浪费），只在收口时一次性写进去；
     * 原文在缓冲里保留，展开时直接显示。超过 2 万字只留尾部。
     */
    private void ensureThinkingBlock() {
        if (thinkingBlock != null) return;
        thinkingBlock = new LinearLayout(this);
        thinkingBlock.setOrientation(LinearLayout.VERTICAL);

        TextView head = new TextView(this);
        // 和「执行了命令」同一层级：同样的字号、颜色和留白
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        head.setTextColor(getColor(R.color.label_secondary));
        head.setText("▾ 正在分析请求");
        head.setPadding(0, dp(4), 0, dp(4));
        head.setTag("head");

        View rule = new View(this);
        rule.setBackgroundColor(0x00000000);   // 不再画分隔线（命令行也没有）

        TextView body = new TextView(this);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        body.setTextColor(getColor(R.color.label_tertiary));
        body.setLineSpacing(dp(4), 1f);
        body.setPadding(dp(2), dp(8), dp(2), dp(6));
        body.setTag("body");
        body.setVisibility(View.GONE);

        thinkingBlock.addView(head);
        thinkingBlock.addView(rule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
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
                thinkingOpen = show;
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

        addView(thinkingBlock);
        thinkingOpen = false;
        thinkingStart = System.currentTimeMillis();
        ui.removeCallbacks(thinkTick);
        ui.postDelayed(thinkTick, 200);
    }

    /** 取思考内容的第一句（桌面版工具行/思考行都只显示这一句）。 */
    private static String firstLine(String text) {
        if (text == null) return "";
        String t = text.trim();
        int nl = t.indexOf('\n');
        if (nl > 0) {
            // 第一行太短（比如只有一个标题词）就看第二行
            String head = t.substring(0, nl).trim();
            if (head.length() >= 8) t = head;
        }
        int end = -1;
        for (char c : new char[]{'。', '！', '？', '.', '!', '?'}) {
            int i = t.indexOf(c);
            if (i > 0 && (end < 0 || i < end)) end = i;
        }
        if (end > 0) t = t.substring(0, end + 1);
        t = t.replace('\n', ' ').trim();
        return t.length() > 42 ? t.substring(0, 42) + "…" : t;
    }

    private void finishThinking() {
        if (thinkingBlock == null) return;
        TextView head = (TextView) thinkingBlock.findViewWithTag("head");
        TextView body = (TextView) thinkingBlock.findViewWithTag("body");
        ui.removeCallbacks(thinkTick);
        double secs = thinkingStart == 0 ? 0 : (System.currentTimeMillis() - thinkingStart) / 1000.0;
        String all = thinkingBuf.toString();
        boolean has = !all.trim().isEmpty();
        if (body != null && has) {
            String show = all;
            if (all.length() > 20000) {
                show = "…（前面省略 " + (all.length() - 20000) + " 字）\n" + all.substring(all.length() - 20000);
            }
            body.setText(show);
        }
        if (head != null) {
            // 桌面版就是「思考 · 首句」：一眼看出这轮在想什么，字数与秒数是次要信息
            String first = firstLine(all);
            StringBuilder sb = new StringBuilder();
            sb.append(has ? (thinkingOpen ? "▾ " : "▸ ") : "").append("已完成分析");
            if (!first.isEmpty()) sb.append(" · ").append(first);
            if (secs >= 0.1) sb.append("   ").append(String.format("%.1fs", secs));
            head.setText(sb.toString());
        }
        thinkingBlock = null;
        thinkingOpen = false;
        thinkingChars = 0;
        thinkingBuf.setLength(0);
    }

    private void ensureAssistantView() {
        if (assistantView != null) return;
        finishThinking();
        // 外观来自 chat 包：落款、正文样式都由包决定，宿主只拿句柄
        ChatUi.AssistantBlock blk = Skin.chat(this).assistantBlock(this);
        assistantView = blk.text;
        assistantBox = (LinearLayout) blk.view;
        addView(blk.view);
        lastSegment = "";
    }

    /**
     * 每个回答只留一个「复制」，固定在最后一段输出下面。
     * 之前每段正文各挂一个，屏幕上散着一排复制按钮，而且分不清复制的是哪段。
     */
    /** 建一条图标行（不挂到对话流）。 */
    private View buildAnswerFooter(final String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(6));
        row.addView(iconButton("⧉", new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClipboard(text); }
        }));
        row.addView(iconButton("↗", new View.OnClickListener() {
            @Override public void onClick(View v) { shareText(text); }
        }));
        TextView time = new TextView(this);
        time.setText(nowLabel());
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        time.setTextColor(getColor(R.color.label_caption));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        row.addView(time, tlp);
        return row;
    }

    private void moveCopyBar() {
        if (lastSegment.isEmpty() && assistantBuf.length() == 0) return;
        if (copyBar != null && copyBar.getParent() == transcript) {
            transcript.removeView(copyBar);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(6));

        row.addView(iconButton("⧉", new View.OnClickListener() {
            @Override public void onClick(View v) {
                copyToClipboard(lastSegment.isEmpty() ? assistantBuf.toString() : lastSegment);
            }
        }));
        row.addView(iconButton("↗", new View.OnClickListener() {
            @Override public void onClick(View v) {
                shareText(lastSegment.isEmpty() ? assistantBuf.toString() : lastSegment);
            }
        }));

        TextView time = new TextView(this);
        time.setText(nowLabel());
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        time.setTextColor(getColor(R.color.label_caption));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        row.addView(time, tlp);

        copyBar = row;
        transcript.addView(row);
    }

    /**
     * 回答结束后，把"最终答案之前"的过程（思考、交错的正文、工具行）收进一行：
     *   ▸ 已完成，用时 1分12秒
     * 最终输出段、复制、文件卡片留在外面；点一下可以重新展开。
     */
    private void foldAnswerBody() {
        try {
            if (turnViewStart < 0 || assistantBox == null) return;
            int boxIdx = transcript.indexOfChild(assistantBox);
            int last = boxIdx < 0 ? transcript.getChildCount() - 1 : boxIdx - 1;
            int from = turnViewStart;
            turnViewStart = -1;
            if (last < from) return;

            java.util.List<View> moved = new java.util.ArrayList<>();
            for (int i = from; i <= last; i++) {
                View v = transcript.getChildAt(i);
                if (v != null) moved.add(v);
            }
            if (moved.isEmpty()) return;
            for (View v : moved) transcript.removeView(v);

            final LinearLayout holder = new LinearLayout(this);
            holder.setOrientation(LinearLayout.VERTICAL);
            for (View v : moved) {
                holder.addView(v, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            holder.setVisibility(View.GONE);

            long elapsed = System.currentTimeMillis() - turnStartMs;
            String dur = humanDuration(elapsed);
            try { saveAnswerDuration(turnOrdinal, elapsed); } catch (Throwable ignored) {}
            final TextView head = new TextView(this);
            head.setText("▸ 已完成，用时 " + dur);
            head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            head.setTextColor(getColor(R.color.label_secondary));
            head.setPadding(0, dp(6), 0, dp(6));
            head.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean show = holder.getVisibility() != View.VISIBLE;
                    holder.setVisibility(show ? View.VISIBLE : View.GONE);
                    head.setText((show ? "▾ " : "▸ ") + "已完成，用时 " + dur);
                }
            });

            if (from <= transcript.getChildCount()) {
                transcript.addView(head, from);
                transcript.addView(holder, from + 1);
            } else {
                transcript.addView(head);
                transcript.addView(holder);
            }
        } catch (Throwable t) {
            android.util.Log.w("ARN", "foldAnswerBody: " + t);
        }
    }

    /**
     * 历史重绘后再收一遍：每个回合（以用户气泡分隔）里，最后一段助手正文留在外面，
     * 它前面的思考/工具行/交错正文收进「▸ 已完成，用时 …」。
     */
    private void foldHistoryTurns() {
        try {
            java.util.Map<Integer, Long> durs = loadAnswerDurations();
            int turn = -1;
            int i = 0;
            while (i < transcript.getChildCount()) {
                View v = transcript.getChildAt(i);
                if ("user".equals(v.getTag())) { turn++; i++; continue; }

                // 本回合的范围：i .. 下一个 user 之前
                int end = i;
                while (end < transcript.getChildCount()
                        && !"user".equals(transcript.getChildAt(end).getTag())) end++;
                int lastText = -1;
                for (int k = i; k < end; k++) {
                    if ("atext".equals(transcript.getChildAt(k).getTag())) lastText = k;
                }
                // 本回合最后一段正文的视图（在后面补图标行时用；必须折叠前抓，否则下标漂移）
                View turnLastText = lastText >= 0 ? transcript.getChildAt(lastText) : null;

                // 只有"最后一段正文之前还有内容"才值得折
                if (lastText > i) {
                    java.util.List<View> moved = new java.util.ArrayList<>();
                    for (int k = i; k < lastText; k++) moved.add(transcript.getChildAt(k));
                    for (View mv : moved) transcript.removeView(mv);

                    final LinearLayout holder = new LinearLayout(this);
                    holder.setOrientation(LinearLayout.VERTICAL);
                    for (View mv : moved) holder.addView(mv, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    holder.setVisibility(View.GONE);

                    Long d = durs.get(turn);
                    String label = d == null ? "已完成" : "已完成，用时 " + humanDuration(d);
                    final String labelFinal = label;
                    final TextView head = new TextView(this);
                    head.setText("▸ " + label);
                    head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    head.setTextColor(getColor(R.color.label_secondary));
                    head.setPadding(0, dp(6), 0, dp(6));
                    head.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            boolean show = holder.getVisibility() != View.VISIBLE;
                            holder.setVisibility(show ? View.VISIBLE : View.GONE);
                            head.setText((show ? "▾ " : "▸ ") + labelFinal);
                        }
                    });
                    transcript.addView(head, i);
                    transcript.addView(holder, i + 1);
                    i = i + 2 + (end - lastText);
                } else {
                    i = end;
                }

                // 这个回合的最终正文后面补一条图标行（每个回答各一条）
                if (turnLastText instanceof TextView && turnLastText.getParent() == transcript) {
                    String t = ((TextView) turnLastText).getText().toString();
                    if (!t.isEmpty()) {
                        pendingFooterViews.add(turnLastText);
                        pendingFooterTexts.add(t);
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("ARN", "foldHistoryTurns: " + t);
        }
    }

    private final java.util.List<View> pendingFooterViews = new java.util.ArrayList<>();
    private final java.util.List<String> pendingFooterTexts = new java.util.ArrayList<>();

    /** 历史图标行统一在最后插入（倒序，避免下标漂移）。 */
    private void flushHistoryFooters() {
        for (int k = pendingFooterViews.size() - 1; k >= 0; k--) {
            View anchor = pendingFooterViews.get(k);
            String text = pendingFooterTexts.get(k);
            int idx = transcript.indexOfChild(anchor);
            if (idx < 0) continue;
            transcript.addView(buildAnswerFooter(text), idx + 1);
        }
        pendingFooterViews.clear();
        pendingFooterTexts.clear();
    }

    /** 每回合耗时：第几轮 <TAB> 毫秒。 */
    private void saveAnswerDuration(int turn, long ms) {
        try {
            if (session == null) return;
            java.io.File f = new java.io.File(Session.dir(this), "durations_" + session.id + ".txt");
            java.io.FileOutputStream os = new java.io.FileOutputStream(f, true);
            os.write((turn + "\t" + ms + "\n").getBytes("UTF-8"));
            os.close();
        } catch (Throwable ignored) {}
    }

    private java.util.Map<Integer, Long> loadAnswerDurations() {
        java.util.Map<Integer, Long> out = new java.util.HashMap<>();
        try {
            if (session == null) return out;
            java.io.File f = new java.io.File(Session.dir(this), "durations_" + session.id + ".txt");
            if (!f.isFile()) return out;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                try {
                    out.put(Integer.parseInt(line.substring(0, tab).trim()),
                            Long.parseLong(line.substring(tab + 1).trim()));
                } catch (NumberFormatException ignored) {}
            }
            r.close();
        } catch (Throwable ignored) {}
        return out;
    }

    /** 1分12秒 / 43秒 */
    private static String humanDuration(long ms) {
        long sec = Math.max(0, ms / 1000);
        if (sec < 60) return sec + "秒";
        return (sec / 60) + "分" + String.format("%02d", sec % 60) + "秒";
    }

    /** 回答下面那一排小图标：复制 / 分享（桌面版还有点赞踩，这里不做）。 */
    private TextView iconButton(String glyph, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(getColor(R.color.label_caption));
        t.setPadding(dp(10), dp(4), dp(10), dp(4));
        t.setOnClickListener(l);
        return t;
    }

    /** 分享这段回答（系统分享面板）。 */
    private void shareText(String text) {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(android.content.Intent.EXTRA_TEXT, text == null ? "" : text);
            startActivity(android.content.Intent.createChooser(i, "分享"));
        } catch (Throwable t) {
            toast("分享失败：" + t.getMessage());
        }
    }

    /** 把文字放进剪贴板。 */
    private void copyToClipboard(String text) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(android.content.ClipData.newPlainText("ArsNova Agens",
                    text == null ? "" : text));
            toast("已复制");
        } catch (Throwable ignored) {}
    }

    /**
     * 回复里提到的文件 → 变成可点的卡片。
     *
     * 模型写完文件通常会把路径写在正文里（“已保存到 /sdcard/ArsNovaAgens/x.md”）。
     * 以前那就是一行字；现在附一张卡片，点一下直接打开（图片用系统看图，文本用系统查看器）。
     */
    /**
     * 回复里提到的文件 → 一张像样的卡片（标题行 + 内嵌预览）。
     *
     * 以前只是个浅色小字，看不出来是能点的东西。现在做成框：
     * 上行是图标、文件名、大小和"展开"；点开在卡片里直接看（图片渲染、文本读前几 KB）。
     */
    private void appendFileChips(String text) {
        if (text == null || text.isEmpty()) return;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("((?:/sdcard|/storage/emulated/0)/[^\\s，。；:：)\\]】\"'`<>|*?]+)").matcher(text);
        java.util.LinkedHashSet<String> paths = new java.util.LinkedHashSet<>();
        while (m.find()) {
            String p = m.group(1).trim();
            if (p.length() > 1 && new File(p).isFile()) paths.add(p);
        }
        if (paths.isEmpty()) return;
        for (String p : paths) {
            if (fileCardsShown.contains(p)) continue;
            File f = new File(p);
            if (!Attach.worth(f)) continue;      // 正文里提到的脚本/中间文件也不挂
            if (!cardShownNames.add(f.getName())) continue;
            fileCardsShown.add(p);
            addView(buildFileCard(f));
        }
        scrollDown();
    }

    /**
     * 判断一个文件值得不值得挂卡片。
     *
     * 以前把一个回合里动过的文件全挂上，于是 build_ppt.py、probe_min.docx、
     * pv_1.html 这些中间产物也出现在回答下面，真正要交付的东西反而被淹没。
     * 规则：只留"成品类型"，并且排除明显是工作文件的命名。
     */
    private View buildFileCard(final File f) {
        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_input);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout head = new LinearLayout(this);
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

        TextView icon = new TextView(this);
        icon.setPadding(0, 0, dp(4), 0);
        icon.setText(image ? "🖼" : audio ? "🎵" : video ? "🎬" : html ? "🌐" : "📄");
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        head.addView(icon);

        TextView name = new TextView(this);
        name.setText("  " + f.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setTextColor(getColor(R.color.label_primary));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        head.addView(name, nlp);

        final TextView toggle = new TextView(this);
        toggle.setText(sz + "  ▾");
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        // 夜间主题里 brand_fg 是近黑 #0F1115，压在深色卡片上等于看不见
        toggle.setTextColor(getColor(R.color.label_secondary));
        head.addView(toggle);

        card.addView(head);

        // APK 单独给一排按钮：卡片上如果只有"点标题打开"，用户根本不知道能装
        if (lower.endsWith(".apk")) {
            LinearLayout apkRow = new LinearLayout(this);
            apkRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arp.topMargin = dp(8);

            TextView inst = new TextView(this);
            inst.setText("安装 APK");
            inst.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            inst.setTextColor(getColor(R.color.accent));
            inst.setPadding(dp(14), dp(7), dp(14), dp(7));
            inst.setBackgroundResource(R.drawable.bg_chip);
            inst.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.install(MainActivity.this, f);
                    if (err != null) toast(err);
                }
            });
            apkRow.addView(inst);

            TextView share = new TextView(this);
            share.setText("分享");
            share.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            share.setTextColor(getColor(R.color.label_secondary));
            share.setPadding(dp(14), dp(7), dp(14), dp(7));
            share.setBackgroundResource(R.drawable.bg_chip);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = dp(8);
            share.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String err = Apks.share(MainActivity.this, f);
                    if (err != null) toast(err);
                }
            });
            apkRow.addView(share, slp);
            card.addView(apkRow, arp);
        }

        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(8);
        card.addView(body, blp);

        final boolean isImage = image;
        final boolean isPdf = pdf;
        final boolean isAudio = audio;
        final boolean isVideo = video;
        final boolean isHtml = html;
        final String sizeText = sz;
        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openExternally(f);      // 点文件名 → 交给系统应用打开
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = body.getVisibility() != View.VISIBLE;
                if (open && body.getChildCount() == 0) fillFileBody(body, f, isImage, isPdf, isAudio, isVideo, isHtml);
                body.setVisibility(open ? View.VISIBLE : View.GONE);
                toggle.setText(sizeText + (open ? "  ▴" : "  ▾"));
            }
        });
        return card;
    }

    /**
     * 用系统应用打开文件。
     *
     * 走自己实现的 FileProviderX 生成 content:// —— 直接把 file:// 给外部应用
     * 从 Android 7 起就会抛 FileUriExposedException，之前"点了没反应"就是这个坑。
     */
    private void openExternally(File f) {
        try {
            android.net.Uri uri = FileProviderX.uriFor(this, f);
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            i.setDataAndType(uri, Mimes.of(f.getName()));
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(i, "打开 " + f.getName()));
        } catch (android.content.ActivityNotFoundException e) {
            toast("这台手机没有能打开 " + Mimes.of(f.getName()) + " 的应用");
        } catch (Throwable e) {
            toast("打不开：" + e.getMessage());
        }
    }

    /** 内嵌预览：图片渲染出来，文本读前几 KB，二进制给提示。 */
    private void fillFileBody(LinearLayout body, File f, boolean image, boolean pdf,
                             boolean audio, boolean video, boolean html) {
            // 文档类（docx/xlsx/pdf/pptx）先用本地渲染器画出来
            if (WebOffice.canRender(f.getName())) {
                View rendered = WebOffice.build(this, f);
                if (rendered != null) {
                    body.addView(rendered, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(460)));
                    TextView tip2 = new TextView(this);
                    tip2.setText("（本地渲染 · 点标题可用系统应用打开）");
                    tip2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    tip2.setTextColor(getColor(R.color.label_tertiary));
                    body.addView(tip2);
                    return;
                }
            }

        try {
            if (html) {
                // HTML 直接在内嵌 WebView 里渲染，带 JS
                android.webkit.WebView wv = new android.webkit.WebView(this);
                wv.getSettings().setJavaScriptEnabled(true);
                wv.getSettings().setDomStorageEnabled(true);
                wv.setBackgroundColor(0xFFF4F3F1);
                wv.loadUrl("file://" + f.getAbsolutePath());
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
                body.addView(wv, wlp);
                TextView tip = new TextView(this);
                tip.setText("（内嵌渲染 · 点标题可用浏览器打开）");
                tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tip.setTextColor(getColor(R.color.label_tertiary));
                body.addView(tip);
                return;
            }
            if (audio) {
                final android.media.MediaPlayer mp = new android.media.MediaPlayer();
                mp.setDataSource(f.getAbsolutePath());
                mp.prepare();
                int dur = mp.getDuration() / 1000;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                final TextView play = new TextView(this);
                play.setText("▶  播放");
                play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                play.setTextColor(getColor(R.color.brand_fg));
                play.setBackgroundResource(R.drawable.bg_chip);
                play.setPadding(dp(14), dp(8), dp(14), dp(8));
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
                TextView info = new TextView(this);
                info.setText("   时长 " + (dur / 60) + ":" + String.format("%02d", dur % 60)
                        + " · " + (f.length() / 1024) + " KB");
                info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                info.setTextColor(getColor(R.color.label_tertiary));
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
                        android.widget.ImageView poster = new android.widget.ImageView(this);
                        poster.setImageBitmap(frame);
                        poster.setAdjustViewBounds(true);
                        poster.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, dp(180));
                        plp.bottomMargin = dp(6);
                        body.addView(poster, plp);
                    }
                } catch (Throwable ignored) {}

                android.widget.VideoView vv = new android.widget.VideoView(this);
                vv.setVideoPath(f.getAbsolutePath());
                android.widget.MediaController mc = new android.widget.MediaController(this);
                mc.setAnchorView(vv);
                vv.setMediaController(mc);
                body.addView(vv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));
                // seekTo 必须等 prepared，提前调用会被丢掉（这也是"点开看不到画面"的原因之一）
                vv.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
                    @Override public void onPrepared(android.media.MediaPlayer mp) {
                        try { mp.seekTo(1); } catch (Throwable ignored) {}
                    }
                });
                TextView tip = new TextView(this);
                tip.setText("（点播放开始；控件在画面下方）");
                tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tip.setTextColor(getColor(R.color.label_tertiary));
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
                        android.widget.ImageView iv = new android.widget.ImageView(this);
                        iv.setImageBitmap(bm);
                        iv.setAdjustViewBounds(true);
                        body.addView(iv);
                        TextView more = new TextView(this);
                        more.setText("（第 1 页 / 共 " + pages + " 页，点标题用系统应用打开全文）");
                        more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        more.setTextColor(getColor(R.color.label_tertiary));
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
                    android.widget.ImageView iv = new android.widget.ImageView(this);
                    iv.setImageBitmap(bm);
                    iv.setAdjustViewBounds(true);
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
                    body.addView(iv);
                    return;
                }
            }
            if (f.length() > 512 * 1024) {
                TextView t = new TextView(this);
                t.setText("文件较大（" + (f.length() / 1024) + " KB），点标题用系统应用打开。");
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                t.setTextColor(getColor(R.color.label_tertiary));
                body.addView(t);
                return;
            }
            String content = new String(readBytes(f), "UTF-8");
            if (content.indexOf('\u0000') >= 0) {
                TextView t = new TextView(this);
                t.setText("这类文件没法内嵌预览，点上面的文件名用系统应用打开。");
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                t.setTextColor(getColor(R.color.label_tertiary));
                body.addView(t);
                return;
            }
            boolean md = f.getName().toLowerCase().endsWith(".md");
            String show = content.length() > 4000
                    ? content.substring(0, 4000) + "\n…（截断，共 " + content.length() + " 字）"
                    : content;
            TextView t = new TextView(this);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(getColor(R.color.label_secondary));
            t.setTextIsSelectable(true);
            t.setText(md ? Markdown.render(this, show) : show);
            body.addView(t);
        } catch (Exception e) {
            TextView t = new TextView(this);
            t.setText("预览失败：" + e.getMessage());
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            t.setTextColor(getColor(R.color.danger));
            body.addView(t);
        }
    }

    private static byte[] readBytes(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] buf = new byte[(int) Math.min(f.length(), 600 * 1024)];
        int n = in.read(buf);
        in.close();
        if (n <= 0) return new byte[0];
        byte[] out = new byte[n];
        System.arraycopy(buf, 0, out, 0, n);
        return out;
    }
    private void scheduleAssistantRender() {
        if (pendingRender != null) return;
        pendingRender = new Runnable() {
            @Override public void run() {
                pendingRender = null;
                if (assistantView != null) {
                    assistantView.setText(Markdown.render(MainActivity.this, assistantBuf.toString()));
                    scrollDown();
                }
            }
        };
        ui.postDelayed(pendingRender, 70);
    }

    // ---------------- 交互 ----------------

    /** 选一个文件，复制进工作区的 uploads/，把绝对路径写进输入框。 */

    /** 查 GitHub Releases，有新版本就问一句。 */
    private void checkUpdate() {
        toast("正在检查更新…");
        new Thread(new Runnable() {
            @Override public void run() {
                final Updater.Info info = Updater.latest();
                final String cur = Updater.currentVersion(MainActivity.this);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (info == null) {
                            String diag = Updater.lastDiagnostic;
                            showPanelDialog(buildConfirmPanel(
                                    "查不到更新",
                                    "试过这些来源都失败：\n" + (diag.isEmpty() ? "（无记录）" : diag)
                                            + "\n常见原因：网络不通、被运营商或代理拦截。"
                                            + "\n可以手动下载：github.com/YSCTG/ArsNova-Agens/releases",
                                    "知道了", R.color.accent, null));
                            return;
                        }
                        if (!Updater.isNewer(info.tag, cur)) {
                            android.util.Log.i("ARN", "更新 已是最新 " + cur);
                            toast("已是最新版本 " + cur);
                            return;
                        }
                        String notes = info.notes == null ? "" : info.notes.trim();
                        if (notes.length() > 400) notes = notes.substring(0, 400) + "…";
                        showPanelDialog(buildConfirmPanel(
                                "发现新版本 " + info.tag,
                                "当前 " + cur + " → " + info.tag + "（"
                                        + (info.size / 1024 / 1024) + " MB）"
                                        + "\n版本来源：" + info.source
                                        + "\n下载到：" + new java.io.File(getCacheDir(),
                                                "update-" + info.tag + ".apk").getAbsolutePath()
                                        + "\n\n" + notes,
                                "下载并安装", R.color.accent,
                                new Runnable() {
                                    @Override public void run() { downloadAndInstall(info); }
                                }));
                    }
                });
            }
        }).start();
    }

    /** 下载并安装更新；细节都在 {@link UpdateFlow} 里。 */
    private void downloadAndInstall(final Updater.Info info) {
        UpdateFlow.start(this, info);
    }
    private void pickFile() {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_GET_CONTENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(android.content.Intent.createChooser(i, "选择要附上的文件"), REQ_PICK);
        } catch (Exception e) {
            toast("打不开文件选择器：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == Screen.REQ_CONSENT) {
            String err = Screen.start(this, res, data);
            toast(err == null ? "截屏已授权，模型现在能看见屏幕" : err);
            refreshDrawer();
            return;
        }
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        String name = "file";
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx);
                c.close();
            }
        } catch (Exception ignored) {}
        File dir = new File(Ws.active(this), "uploads");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dst = new File(dir, name.replace("/", "_"));
        try {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            java.io.OutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); total += n; }
            in.close();
            out.close();
            String lower = name.toLowerCase();
            boolean isImage = lower.endsWith(".png") || lower.endsWith(".jpg")
                    || lower.endsWith(".jpeg") || lower.endsWith(".webp");
            if (isImage) pendingImages.add(dst.getAbsolutePath());
            String line = (isImage ? "[图片] " : "[附件] ") + dst.getAbsolutePath()
                    + "  (" + (total / 1024) + " KB)";
            input.append(input.getText().length() > 0 ? "\n" + line : line);
            toast("已附上 " + name);
        } catch (Exception e) {
            toast("复制失败：" + e.getMessage());
        }
    }
    private void onSend() {
        if (running) {
            // 跑着的时候：输入框有字就是"插话"，没字才是"停"。
            // 手机打字慢，想纠偏不该逼用户先停再重发。
            String s = input.getText().toString().trim();
            Agent a = currentAgent();
            if (!s.isEmpty() && a != null && a.steer(s)) {
                input.setText("");
                addSteerChip(s);
                toast("已插话，当前任务不会中断");
            } else if (!s.isEmpty()) {
                // 以前这里什么都不说，于是"发什么都没用"
                long idle = lastTurnEventAt == 0 ? 0
                        : (System.currentTimeMillis() - lastTurnEventAt) / 1000;
                toast(running && idle > 60
                        ? "这一轮好像卡住了（" + idle + " 秒没动静）。点 ■ 停止，或等它自己超时"
                        : "这一轮还没连上，稍等一下再发");
            }
            return;
        }
        final String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (apiKey().isEmpty()) { askKey(); return; }

        input.setText("");
        addUserBubble(text);
        turnViewStart = transcript.getChildCount();
        turnOrdinal = -1;
        for (int i = 0; i < transcript.getChildCount(); i++) {
            if ("user".equals(transcript.getChildAt(i).getTag())) turnOrdinal++;
        }
        // 第 0 轮 = 会话里的第一个用户消息；上面把本轮也算进去了，所以正好从 0 起
        turnStartMs = System.currentTimeMillis();
        scrollDown(true);
        assistantView = null;
        assistantBuf.setLength(0);
        thinkingBlock = null;
        thinkingChars = 0;

        // 附件既可以来自选择器（pendingImages），也可以来自文本里手写的 [图片] 路径——
        // 后者让"引用行"自足：粘贴一行路径就能发图，不依赖选择器。
        final java.util.List<String> imgsNow = new java.util.ArrayList<>(pendingImages);
        pendingImages.clear();
        java.util.regex.Matcher im = java.util.regex.Pattern
                .compile("\\[图片\\]\\s*(\\S+)").matcher(text);
        while (im.find()) {
            String p = im.group(1).trim();
            if (!imgsNow.contains(p) && new File(p).isFile()) imgsNow.add(p);
        }
        running = true;
        if (session != null) {
            // 标题在发送当下就定下来，别等 Agent 跑完（跑挂了就永远叫"新会话"）
            if (session.title == null || session.title.isEmpty()
                    || "新会话".equals(session.title)) {
                session.title = Session.titleFrom(text);
            }
            Session.touch(this, session);   // 真发消息了才把草稿写进索引
        }
        final Session sendSession = session;
        final String sendSid = session == null ? null : session.id;
        final String sendTitle = session == null ? "" : session.title;
        if (sendSid != null) runningSessions.add(sendSid);
        abortRequested = false;
        lastTurnEventAt = System.currentTimeMillis();
        assistantClosed = false;
        fileCardsShown.clear();
        cardShownNames.clear();
        pendingTools.clear();
        setSendState(true);
        RunService.start(this);
        KeepAlive.acquire(this);   // 锁屏也别让这一轮被打断

        new Thread(new Runnable() {
            @Override public void run() {
                // 无障碍服务可能比 Agent 晚连上：连上了就重建一份带 ui_* 的清单
                if (agent != null && !agent.hasA11y() && UiAgentService.isReady()) agent = null;
                // Agent 构造会联网发现 MCP 工具，必须在后台线程
                final Agent a = ensureAgent();
                // 构造 Agent 可能要几秒（联网发现 MCP、解压工具链）。
                // 这期间用户按了停止 → 这里必须认账，否则按钮看起来是死的。
                if (!abortRequested) a.run(text, imgsNow);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (sendSid != null) runningSessions.remove(sendSid);
                        // 结束再落盘一次：标题与 token 用量都要进索引。
                        // 用发起这一轮时捕获的 sendSession，后台会话也能写对。
                        try {
                            if (sendSession != null) Session.touch(MainActivity.this, sendSession);
                        } catch (Throwable ignored) {}
                        boolean stillCurrent = session != null && session.id.equals(sendSid);
                        // 还有别的会话在跑就别撤前锋：服务与 WakeLock 都要留着
                        trimAgentPool();
                        if (runningSessions.isEmpty()) {
                            RunService.stop(MainActivity.this);
                            KeepAlive.release();
                        }
                        if (stillCurrent) {
                            running = false;
                            setSendState(false);
                            foldAnswerBody();
                            moveCopyBar();      // 只在最终回答下面挂一个
                            refreshMeta();
                        }
                        // 切到别的会话了：这一轮在后台收尾，不动当前界面，但要告诉用户它完成了
                        if (!stillCurrent) {
                            String nm = sendTitle == null || sendTitle.isEmpty()
                                    ? "后台会话" : sendTitle;
                            if (nm.length() > 14) nm = nm.substring(0, 14) + "…";
                            toast("「" + nm + "」已完成");
                        }
                    }
                });
            }
        }).start();
    }

    private void setSendState(boolean busy) {
        if (busy) {
            refreshSendIcon();
        } else {
            sendBtn.setText("↑");
            sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            sendBtn.setTextColor(0xFFFFFFFF);
            sendBtn.setBackgroundResource(R.drawable.bg_send);
        }
    }

    /** 跑着的时候，按钮随输入框内容切换：有字=插话，没字=停止。 */
    private void refreshSendIcon() {
        if (!running) return;
        boolean hasText = input != null && input.getText().length() > 0;
        if (hasText) {
            sendBtn.setText("↪");
            sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            sendBtn.setTextColor(0xFFFFFFFF);
            sendBtn.setBackgroundResource(R.drawable.bg_send);
        } else {
            sendBtn.setText("■");
            sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            sendBtn.setTextColor(getColor(R.color.danger));
            sendBtn.setBackgroundResource(R.drawable.bg_ghost);
        }
    }

    /** 插话在对话里的痕迹：一条小块，跟用户气泡区分开。 */
    private void addSteerChip(String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.END);
        TextView t = new TextView(this);
        String body = text.startsWith("插话") ? text : "插话：" + text;
        t.setText("↪ " + body);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(getColor(R.color.label_secondary));
        t.setBackgroundResource(R.drawable.bg_chip);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        row.addView(t, lp);
        addView(row);
        scrollDown();
    }

    /**
     * 按会话过滤的监听器。
     *
     * 后台会话的 Agent 继续跑，但它的回调不能去改当前屏幕上的对话流；
     * 只有它自己的会话在前台时才转给 Activity。后台需要确认的动作一律按"拒绝"处理，
     * 避免没人看着的时候执行危险命令。
     */
    private final class SessionUi implements Agent.Listener {
        private final String sid;

        SessionUi(String sid) { this.sid = sid; }

        private boolean fg() { return session != null && sid != null && sid.equals(session.id); }

        @Override public void onAssistant(String d) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onAssistant(d);
        }
        @Override public void onReasoning(String d) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onReasoning(d);
        }
        @Override public void onTool(String n, String d) {
            lastTurnEventAt = System.currentTimeMillis();
            activeTool = n;
            activeToolAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onTool(n, d);
        }
        @Override public void onToolDone(String n, long ms) {
            lastTurnEventAt = System.currentTimeMillis();
            if (n != null && n.equals(activeTool)) { activeTool = null; activeToolAt = 0L; }
            if (fg()) MainActivity.this.onToolDone(n, ms);
        }
        @Override public void onUsage(int h, int m, int o, double c) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onUsage(h, m, o, c);
        }
        @Override public void onTurnStats(int out, long ms) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onTurnStats(out, ms);
        }
        @Override public void onFilesTouched(java.util.List<String> p) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onFilesTouched(p);
        }
        @Override public void onTodo(String sum) {
            lastTurnEventAt = System.currentTimeMillis();
            toolChipShown = false;          // 真待办来了，让 chip 回到待办
            if (fg()) MainActivity.this.onTodo(sum);
        }
        @Override public void onStatus(String st) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onStatus(st);
        }
        @Override public void onError(String msg) {
            if (fg()) MainActivity.this.onError(msg);
            else toast("后台会话出错：" + (msg == null ? "" : (msg.length() > 40
                    ? msg.substring(0, 40) + "…" : msg)));
        }
        @Override public void onBusy(boolean busy) { if (fg()) MainActivity.this.onBusy(busy); }
        @Override public void onRender(String html, String url) {
            lastTurnEventAt = System.currentTimeMillis();
            if (fg()) MainActivity.this.onRender(html, url);
        }

        @Override public boolean confirm(String title, String body) {
            if (fg()) return MainActivity.this.confirm(title, body);
            // 后台会话没人可问。
            // 以前一律返回 false，于是切走后一旦轮到"需要确认"的动作，这一轮就被拒掉、
            // 表现为"老对话暂停了，切回去才继续"。
            // 现在：**不可回滚的动作仍然拒绝**，普通动作放行并在日志留痕——
            // 用户在另一个会话里看着，不会愿意自己的任务因为切屏而中断。
            boolean destructive = title != null
                    && (title.contains("不可回滚") || title.contains("危险") || title.contains("删除"));
            android.util.Log.i("ARN", "后台确认 " + (destructive ? "拒绝" : "放行") + "：" + title);
            return !destructive;
        }

        @Override public String askChoice(String title, String[] options, boolean multi) {
            return fg() ? MainActivity.this.askChoice(title, options, multi) : null;
        }
    }

    /** 当前会话的 Agent：优先字段，其次池子。多会话之后字段经常是 null，不能只看它。 */
    /**
     * 淘汰空闲 Agent：只留最近用过的几个。
     *
     * 不能淘汰正在跑的（runningSessions 里有它的会话），也不能淘汰当前会话——
     * 否则用户回到会话时上下文会重置。
     */
    private void trimAgentPool() {
        try {
            synchronized (agentPool) {
                int size = agentPool.size();
                if (size <= AGENT_POOL_MAX) return;
                String keep = session == null ? null : session.id;
                java.util.Iterator<java.util.Map.Entry<String, Agent>> it =
                        agentPool.entrySet().iterator();
                while (it.hasNext() && size > AGENT_POOL_MAX) {
                    java.util.Map.Entry<String, Agent> e = it.next();
                    String id = e.getKey();
                    if (id.equals(keep) || runningSessions.contains(id)) continue;
                    it.remove();
                    size--;
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 网络卡死看门狗。
     *
     * 连接挂住时 readTimeout 到期前，这一轮会一直占着 running，用户发的消息被当成"插话"，
     * 失败又不提示——表现就是"发什么都没用"。这里在 150 秒没有任何动静时把它判死并收拾干净，
     * 让人能重新发消息。
     */
    private void startStallWatchdog() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    if (!running || lastTurnEventAt <= 0) { ui.postDelayed(this, 5000); return; }

                    long now = System.currentTimeMillis();
                    long idle = now - lastTurnEventAt;
                    String tool = activeTool;
                    long toolAge = (tool != null && activeToolAt > 0) ? now - activeToolAt : 0;

                    // 工具在跑 ≠ 卡死：给它 10 分钟；纯模型输出无动静才按 150 秒算
                    // 阈值放宽 5 倍：宁可让人自己点停止，也不要在模型还在思考时把它掐了。
                    long limit = tool != null ? 3000000L : 1500000L;
                    long waited = tool != null ? toolAge : idle;

                    // 长工具期间给个可见的进度，别让界面看着像死机
                    if (tool != null && toolAge > 15000L && genStatus != null) {
                        if (genStatus.getVisibility() != View.VISIBLE) {
                            genStatus.setVisibility(View.VISIBLE);
                            toolChipShown = true;
                        }
                        if (toolChipShown) {
                            genStatus.setText("⏳ " + tool + " · " + (toolAge / 1000) + " 秒");
                        }
                    } else if (toolChipShown && genStatus != null && tool == null) {
                        genStatus.setVisibility(View.GONE);
                        toolChipShown = false;
                    }

                    if (waited > limit) {
                        android.util.Log.w("ARN", "看门狗：工具=" + tool + " 等待 " + (waited / 1000)
                                + " 秒无任何输出，判为卡死");
                        Agent a = currentAgent();
                        if (a != null) a.cancel(tool != null
                                ? ("watchdog-tool:" + tool) : "watchdog-idle");
                        if (session != null) {
                            runningSessions.remove(session.id);
                            synchronized (agentPool) { agentPool.remove(session.id); }
                        }
                        running = false;
                        activeTool = null;
                        activeToolAt = 0L;
                        if (toolChipShown && genStatus != null) {
                            genStatus.setVisibility(View.GONE);
                            toolChipShown = false;
                        }
                        setSendState(false);
                        if (runningSessions.isEmpty()) {
                            RunService.stop(MainActivity.this);
                            KeepAlive.release();
                        }
                        toast(tool != null
                                ? ("工具 " + tool + " 运行超过 10 分钟没有任何输出，已中止这一轮")
                                : "模型 150 秒没有输出，已中止这一轮（可以直接重发）");
                    }
                } catch (Throwable ignored) {}
                ui.postDelayed(this, 5000);
            }
        }, 5000);
    }

    private Agent currentAgent() {
        if (agent != null) return agent;
        if (session != null) {
            Agent a = agentPool.get(session.id);
            if (a != null) { agent = a; return a; }
        }
        return null;
    }

    private Agent ensureAgent() {
        if (agent == null && session != null) agent = agentPool.get(session.id);
        if (agent == null) {
            agent = new Agent(MainActivity.this,
                    apiKey(),
                    model,
                    prefs.getString("base_url", DEFAULT_BASE),
                    mode,
                    session,
    
                    root,
                    new SessionUi(session.id));
            if (session != null) {
                agentPool.put(session.id, agent);
                trimAgentPool();
            }
            final String note0 = agent.toolCount() + " 个工具 · " + tierLabel();
            final boolean warn = a11yEnabledButNotConnected();
            ui.post(new Runnable() {
                @Override public void run() {
                    addNotice(note0 + (warn ? " · 无障碍已开但尚未连上，开新会话后生效" : ""));
                }
            });
        }
        return agent;
    }

    /** 设置里开了无障碍、但服务还没连上：这时开出的会话拿不到 ui_*，得说清楚。 */
    private boolean a11yEnabledButNotConnected() {
        if (UiAgentService.isReady()) return false;
        try {
            int on = android.provider.Settings.Secure.getInt(getContentResolver(), "accessibility_enabled");
            if (on != 1) return false;
            String s = android.provider.Settings.Secure.getString(
                    getContentResolver(), "enabled_accessibility_services");
            return s != null && s.contains("com.arsnova.agens");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 上一轮被打断（进程被杀、崩溃、装了新版本）时，历史最后一条是工具结果。
     * 这时给一个明确的入口接着跑——否则用户看到的就是"任务突然断了"。
     */
    /**
     * 被打断后**自动接上**，不给用户按钮。
     *
     * 进程被杀（装包、重启、OOM）时线程必死，这躲不掉；能做的只有：重开就接着跑，
     * 让人感觉不到断过。
     *
     * 防死循环：同一个中断状态只自动续一次。如果续跑本身又崩了，消息条数会停在原地，
     * 第二次就只留一行提示，不再自动重试。
     */
    private void autoResumeIfNeeded() {
        if (session == null || running) return;
        if (!Session.needsResume(this, session.id)) return;

        int count = Session.count(this, session.id);
        String key = "resume_at_" + session.id;
        if (prefs.getInt(key, -1) == count) {
            note("（上一轮又被中断了，自动续跑已试过一次，不再重试。发条消息我接着干。）");
            return;
        }
        prefs.edit().putInt(key, count).apply();

        // 中断续跑是预期行为：进程被杀/被安装打断后，自动把那一轮接上。
        // 但要说清楚"这是续跑"，否则看起来像新会话自己开始干活。
        note("↻ 接上被中断的上一轮…");
        ui.postDelayed(new Runnable() {
            @Override public void run() { onResumeTurn(); }
        }, 800);
    }

    /** 一行浅色提示，不占按钮。 */
    private void note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(getColor(R.color.label_caption));
        t.setPadding(dp(2), dp(6), dp(2), dp(6));
        addView(t);
    }
    /** 第一次启动时往往还没给文件权限，导入会失败；拿到权限后回来再试一次。 */
    private void retryImport() {
        if (prefs.getBoolean("migrated_done", false)) return;
        if (!Ws.hasAllFiles(this)) {
            // 没有共享存储权限，读不到中转目录，等授权后再说
            return;
        }
        String r = Migrate.importIfPresent(this);
        if (r != null) {
            prefs.edit().putBoolean("migrated_done", true).apply();
            note(r);
            initSession();
        }
    }

    private void onResumeTurn() {
        if (running) return;
        running = true;
        abortRequested = false;
        assistantClosed = false;
        fileCardsShown.clear();
        cardShownNames.clear();
        pendingTools.clear();
        setSendState(true);
        RunService.start(this);
        KeepAlive.acquire(this);   // 锁屏也别让这一轮被打断
        new Thread(new Runnable() {
            @Override public void run() {
                final Agent a = ensureAgent();
                if (!abortRequested) a.resume();
                ui.post(new Runnable() {
                    @Override public void run() {
                        running = false;
                        setSendState(false);
                        RunService.stop(MainActivity.this);
                        KeepAlive.release();
                        foldAnswerBody();
                        moveCopyBar();      // 只在最终回答下面挂一个
                        refreshMeta();
                    }
                });
            }
        }).start();
    }

    private void onAbort() {
        abortRequested = true;
        // 多会话之后 agent 字段可能已经是 null（切过会话），真正在跑的实例在 agentPool 里。
        // 只取消字段会导致"按了停止没反应"。
        Agent runningAgent = agent;
        if (runningAgent == null && session != null) runningAgent = agentPool.get(session.id);
        if (runningAgent == null && session == null) {
            synchronized (agentPool) {
                for (Agent a : agentPool.values()) if (a != null) { runningAgent = a; break; }
            }
        }
        if (runningAgent != null) {
            runningAgent.cancel();
            toast("正在停止…");
        } else {
            // Agent 还没构造完（还在联网/解压），没有可取消的对象：
            // 先把界面恢复，后台线程看到标志后不会再发请求。
            running = false;
            setSendState(false);
            RunService.stop(this);
            toast("已停止");
        }
    }

    private void onFresh() {
        // 不再中断上一个会话：它继续在后台跑，切回去能看到结果
        // 但要先收拾上一个会话：如果它一条消息都没有，直接删掉（点 ＋ 不该留下空壳）
        try {
            if (session != null && Session.count(this, session.id) == 0) {
                Session.delete(this, session.id);
            }
        } catch (Throwable ignored) {}
        agent = null;
        // 设置页可能改过模式：新会话要用新的（模式在会话内冻结，只在这里重读）
        mode = Mode.byId(prefs.getString("mode", "cordis"));
        running = false;
        setSendState(false);
        assistantView = null;
        assistantBuf.setLength(0);
        thinkingBlock = null;
        destroyWebviews();
        transcript.removeAllViews();
        resetTranscriptRefs();
        transcript.addView(buildEmptyState());
        session = Session.draft();                  // 草稿：没发消息就不落盘
        session.ws = Workspaces.currentId(this);
        prefs.edit().putString("session_id", session.id).apply();
        refreshMeta();
    }

    /** 拉一次余额。60 秒内复用缓存，别每轮都打一次接口。 */
    private void refreshBalance() {
        if (!Secret.hasKey(prefs)) return;
        // 余额查询是 DeepSeek 的私有接口；换了服务商就别去问，也别显示一个假数字
        if (!"deepseek".equals(LlmCfg.providerId(this))) {
            balance = "—（该服务商用不了余额查询）";
            refreshMeta();
            return;
        }
        if (System.currentTimeMillis() - balanceAge < 60000L) return;
        final String key = apiKey();
        final String base = prefs.getString("base_url", DEFAULT_BASE);
        if (key == null || key.isEmpty()) return;
        balanceAge = System.currentTimeMillis();
        new Thread(new Runnable() {
            @Override public void run() {
                final String b = DeepSeekClient.fetchBalance(key, base);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (b != null) balance = b;
                        refreshMeta();
                    }
                });
            }
        }).start();
    }
    /** 档位 id → 显示名。 */
    private String effortLabelOf(String id) {
        if (id == null) return "";
        switch (id) {
            case "none": return "Off";
            case "minimal": return "Minimal";
            case "low": return "Low";
            case "medium": return "Medium";
            case "high": return "High";
            case "xhigh": return "XHigh";
            case "max": return "Max";
            case "ultra": return "Ultra";
            default: return id;
        }
    }

    private String effortLabel() {
        String e = LlmCfg.effort(this);
        switch (e) {
            case "none": return "Off";
            case "minimal": return "Min";
            case "low": return "Low";
            case "medium": return "Med";
            case "high": return "High";
            case "xhigh": return "XHigh";
            case "max": return "Max";
            case "ultra": return "Ultra";
            default: return e;
        }
    }

    private TextView quickLabel(String s) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        v.setTextColor(getColor(R.color.label_caption));
        v.setLetterSpacing(0.06f);
        v.setPadding(dp(6), dp(14), dp(6), dp(6));
        return v;
    }

    private LinearLayout quickCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.bg_card);
        return c;
    }

    private void quickDivider(LinearLayout parent) {
        View d = new View(this);
        d.setBackgroundColor(getColor(R.color.border_l1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(14);
        parent.addView(d, lp);
    }

    private void quickRow(LinearLayout card, String title, String sub, boolean on,
                          final View.OnClickListener l, final Runnable closer) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.label_primary));
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setTextColor(getColor(R.color.label_tertiary));
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView check = new TextView(this);
        check.setText(on ? "✓" : "");
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        check.setTextColor(getColor(R.color.accent));
        check.setPadding(dp(10), 0, 0, 0);
        row.addView(check);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                l.onClick(v);
                if (closer != null) closer.run();
            }
        });
        card.addView(row);
    }

    /** 顶栏第二行点开的快捷面板：卡片式，模型 + 推理等级一屏选完。 */
    /** 权限胶囊点开：三种模式的说明 + 切换，和快速设置里保持同一套话术。 */
    private void showTierSheet() {
        String[] items = {
                "完全权限（app + 无障碍）",
                "仅 app（不碰界面）",
                "全部开放（含 root/ADB）"
        };
        DialogInterface.OnClickListener tl = new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) { setRoot(false); toast("已切到完全权限（app + 无障碍）"); }
                        else if (which == 1) { toast("无障碍开关在系统设置里，这里只切 root"); }
                        else { setRoot(true); toast("已尝试启用 root / ADB 通道"); }
                        if (chipTier != null) chipTier.setText(tierLabel() + " ▾");
                        agent = null;
                    }
                };
        final DossierDialog[] tref = new DossierDialog[1];
        tref[0] = DossierDialog.build(this, "权限范围", "ACCESS TIER",
                dossierMenu(items, tl, tref), "取消", null);
        tref[0].onNegative(null);
        tref[0].show();
    }

    /** 把这一轮的统计记到会话上，切会话/重启后还能还原。传 -1 表示该项本轮没有数据。 */
    private void rememberStats(long hit, long miss, long out, long ms) {
        if (session == null) return;
        if (hit >= 0) { session.hitTokens = hit; session.missTokens = miss; }
        if (out >= 0) { session.lastOut = out; session.lastMs = ms; }
        if (hit >= 0) session.promptTokens = hit + miss;
        Session.touch(this, session);
    }

    /** 本轮输出速度：out / 秒。没有数据就不显示，不编数字。 */
    @Override public void onTurnStats(final int outTokens, final long ms) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (chipSpeed == null) return;
                if (ms < 500 || outTokens <= 0) {
                    chipSpeed.setVisibility(View.GONE);
                    return;
                }
                double tps = outTokens * 1000.0 / ms;
                rememberStats(-1, -1, outTokens, ms);
                chipSpeed.setText(String.format("%.0f tok/s", tps));
                chipSpeed.setVisibility(View.VISIBLE);
            }
        });
    }

    /** 电量：桌面版状态栏里有，手机上也该有。 */
    private String batteryLabel() {
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager)
                    getSystemService(BATTERY_SERVICE);
            int pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return pct + "%";
        } catch (Throwable t) {
            return "";
        }
    }

    /** 有子代理或后台任务在跑时才显示，别占着状态栏。 */
    private void refreshAgentCounts() {
        if (chipAgents == null) return;
        int subs = 0, jobs = 0;
        try { subs = Team.list().split("\n").length; } catch (Throwable ignored) {}
        try { jobs = Jobs.all().size(); } catch (Throwable ignored) {}
        if (subs <= 0 && jobs <= 0) {
            chipAgents.setVisibility(View.GONE);
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (subs > 0) sb.append(subs).append(" 个子代理");
        if (jobs > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(jobs).append(" 个任务");
        }
        chipAgents.setText(sb.toString());
        chipAgents.setVisibility(View.VISIBLE);
    }

    private void showQuickSettings() {

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), 0, dp(12), dp(4));

        final DossierDialog[] dref = new DossierDialog[1];
        final Runnable closer = new Runnable() {
            @Override public void run() { if (dref[0] != null) dref[0].dismiss(); }
        };

        // 模型不在这里切：它跟 API key + URL 绑定，去设置里改
        // 2) 推理强度：按"这个模型支持哪些档"来列
            LinearLayout ecard = quickCard();
            final String[] lv = LlmCfg.EFFORT_FULL;
            String cur = LlmCfg.effort(this);
            for (int k = 0; k < lv.length; k++) {
                final String id = lv[k];
                quickRow(ecard, effortLabelOf(id), null, id.equals(cur), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.edit().putString("reasoning_effort", id).apply();
                        agent = null;
                        refreshMeta();
                    }
                }, closer);
                if (k < lv.length - 1) quickDivider(ecard);
            }
            box.addView(ecard);

        dref[0] = DossierDialog.build(this, "推理强度", "REASONING EFFORT", box, "关闭", null);
        dref[0].onNegative(null);
        dref[0].show();
    }

    private void setRoot(boolean r) {
        root = r;
        refreshMeta();
    }

    private void refreshMeta() {
        boolean a11y = UiAgentService.isReady();
        // 顶栏位置窄，只留最要紧的两段：模型短名 + 推理等级（点开是完整设置）
        // 胶囊只显示推理档：模型跟 key+URL 绑定，不需要在这里露出来
        headerMeta.setText(effortLabel() + " ▾");
        if (headerTitle != null) {
            String name = (session != null && session.title != null && !session.title.isEmpty())
                    ? session.title : "ArsNova Agens";
            headerTitle.setText(name);
        try {
            if (headerRevView != null) {
                headerRevView.setText("REV 0.1.0 · " +
                        (name == null || name.isEmpty() ? "SESSION" : name.toUpperCase()));
            }
        } catch (Throwable ignored) {}
            headerTitle.setLetterSpacing("ArsNova Agens".equals(name) ? 0.08f : 0f);
            headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, "ArsNova Agens".equals(name) ? 13 : 14);
        }

        Agent cur = currentAgent();
        if (chipCtx != null) {
            if (cur == null) {
                // Agent 被 LRU 淘汰（或还没建）：用会话里记下的输入量配模型上限估算，
                // 否则回到旧会话时只能看到"上下文 —"，好像状态丢了。
                int lim = DeepSeekClient.contextLimit(model);
                if (session != null && session.promptTokens > 0 && lim > 0) {
                    int pct = (int) Math.round(session.promptTokens * 100.0 / lim);
                    chipCtx.setText("上下文 " + pct + "%");
        paintCtxTicks(pct);
                    chipCtx.setTextColor(getColor(pct >= 80 ? R.color.danger
                            : pct >= 60 ? R.color.label_primary : R.color.label_tertiary));
                } else {
                    chipCtx.setText("上下文 —");
                }
            } else if (cur.contextUsed() <= 0 && session != null && session.promptTokens > 0) {
                // 刚切过来，本轮还没发请求：用上次记下的输入量，而不是显示 0%
                int lim = cur.contextLimit();
                int pct = lim <= 0 ? 0 : (int) Math.round(session.promptTokens * 100.0 / lim);
                chipCtx.setText("上下文 " + pct + "%");
                chipCtx.setTextColor(getColor(pct >= 80 ? R.color.danger
                        : pct >= 60 ? R.color.label_primary : R.color.label_tertiary));
            } else {
                int used = cur.contextUsed();
                int lim = cur.contextLimit();
                // 百分比比绝对 token 更有意义：用户关心的是"还剩多少空间"
                int pct = lim <= 0 ? 0 : (int) Math.round(used * 100.0 / lim);
                chipCtx.setText("上下文 " + pct + "%");
                chipCtx.setTextColor(getColor(pct >= 80 ? R.color.danger
                        : pct >= 60 ? R.color.label_primary : R.color.label_tertiary));
            }
        }
        // 缓存命中与速度：本会话记过的值先摆上，本轮请求回来后再覆盖
        if (session != null) {
            if (chipHit != null) {
                long total = session.hitTokens + session.missTokens;
                if (total > 0) {
                    int pct = (int) Math.round(session.hitTokens * 100.0 / total);
                    chipHit.setText("缓存命中 " + pct + "%");
                    chipHit.setTextColor(getColor(pct >= 80 ? R.color.label_secondary
                            : pct >= 40 ? R.color.label_tertiary : R.color.danger));
                } else {
                    chipHit.setText("缓存命中 —");
                }
            }
            if (chipSpeed != null) {
                if (session.lastMs >= 500 && session.lastOut > 0) {
                    chipSpeed.setText(String.format("%.0f tok/s",
                            session.lastOut * 1000.0 / session.lastMs));
                    chipSpeed.setVisibility(View.VISIBLE);
                } else {
                    chipSpeed.setVisibility(View.GONE);
                }
            }
        }

        if (ledger != null) {
            if (!Secret.hasKey(prefs)) {
                ledger.setText("未设置 key");
                ledger.setTextColor(getColor(R.color.danger));
            } else {
                ledger.setText(balance == null ? "余额 –" : "余额 " + balance);
                ledger.setTextColor(getColor(R.color.label_secondary));
            }
        }
        refreshDrawer();
        if (envBanner != null) {
            int missing = 0;
            StringBuilder what = new StringBuilder();
            if (!(Compat.a11yInSettings(this) || UiAgentService.isReady())) { missing++; what.append("无障碍 "); }
            if (!Compat.allFilesGranted(this)) { missing++; what.append("文件访问 "); }
            if (!Compat.batteryIgnored(this)) { missing++; what.append("电池白名单 "); }
            if (!Compat.notificationsOn(this)) { missing++; what.append("通知 "); }
            if (missing == 0) {
                envBanner.setVisibility(View.GONE);
            } else {
                envBanner.setText("⚠ 还差 " + what.toString().trim() + "· 点此补全");
                envBanner.setVisibility(View.VISIBLE);
            }
        }
    }

    // ---------------- 抽屉侧栏（桌面版侧栏在手机上的等价物） ----------------

    /** 环境自检：每项显示状态，点一下就跳到对应的系统页。不做绕过，只做导航。 */

    // ---------------- 渲染卡片 ----------------

    private final java.util.List<WebView> webviews = new java.util.ArrayList<>();

    @Override public void onRender(final String html, final String url) {
        ui.post(new Runnable() {
            @Override public void run() { addRenderCard(html, url); }
        });
    }

    private void addRenderCard(String html, String url) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(2), dp(2), dp(2), dp(2));

        WebView wv = new WebView(this);
        wv.setBackgroundColor(getColor(R.color.bg_base));
        try {
            wv.getSettings().setJavaScriptEnabled(true);
            wv.getSettings().setDomStorageEnabled(false);
            wv.getSettings().setAllowFileAccess(false);
        } catch (Exception ignored) {}
        webviews.add(wv);
        card.addView(wv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));

        if (html != null) {
            wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        } else {
            wv.loadUrl(url);
        }
        addView(card);
    }

    private void destroyWebviews() {
        for (WebView w : webviews) {
            try {
                w.loadUrl("about:blank");
                w.destroy();
            } catch (Exception ignored) {}
        }
        webviews.clear();
    }
    // ---------------- 定时任务 ----------------

    private View withDrawer(View content) {
        FrameLayout outer = new FrameLayout(this);
        rootFrame = outer;
        outer.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        drawerScrim = new View(this);
        drawerScrim.setBackgroundColor(0x66000000);
        drawerScrim.setVisibility(View.GONE);
        drawerScrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); }
        });
        outer.addView(drawerScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        drawerWidth = (int) (getResources().getDisplayMetrics().widthPixels * 0.82f);
        drawerPanel = new LinearLayout(this);
        drawerPanel.setOrientation(LinearLayout.VERTICAL);
        drawerPanel.setBackgroundColor(getColor(R.color.bg_base));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(18), dp(18), dp(10));

        // 自己的字标：应用图标 + ArsNova Agens（不是电脑版那个 deepseek 标志）
        android.widget.ImageView logo = new android.widget.ImageView(this);
        try { logo.setImageResource(R.mipmap.ic_launcher); } catch (Throwable ignored) {}
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        logoLp.rightMargin = dp(9);
        head.addView(logo, logoLp);

        TextView title = new TextView(this);
        title.setText("ArsNova Agens");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(0.04f);
        title.setTextColor(getColor(R.color.label_primary));
        head.addView(title);

        TextView headRev = new TextView(this);
        headRev.setText("REV 0.1.0 · SESSIONS");
        headRev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
        headRev.setTypeface(android.graphics.Typeface.MONOSPACE);
        headRev.setLetterSpacing(0.22f);
        headRev.setTextColor(getColor(R.color.label_caption));
        LinearLayout headBox = new LinearLayout(this);
        headBox.setOrientation(LinearLayout.VERTICAL);
        // 把 logo 与标题留在同一行，读数行挂在下面
        drawerPanel.addView(headBox);

        drawerPanel.addView(head);
        TextView headRev2 = new TextView(this);
        headRev2.setText("REV 0.1.0 · SESSIONS");
        headRev2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
        headRev2.setTypeface(android.graphics.Typeface.MONOSPACE);
        headRev2.setLetterSpacing(0.22f);
        headRev2.setTextColor(getColor(R.color.label_caption));
        headRev2.setPadding(dp(53), 0, dp(18), dp(10));
        drawerPanel.addView(headRev2);

        View div = new View(this);
        div.setBackgroundColor(getColor(R.color.border_l1));
        drawerPanel.addView(div, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView sv = new ScrollView(this);
        drawerBody = new LinearLayout(this);
        drawerBody.setOrientation(LinearLayout.VERTICAL);
        drawerBody.setPadding(0, dp(6), 0, dp(20));
        sv.addView(drawerBody);
        drawerPanel.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部固定：设置永远可见，不再被会话列表挤下去
        View div2 = new View(this);
        div2.setBackgroundColor(getColor(R.color.border_l1));
        drawerPanel.addView(div2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(0, dp(4), 0, dp(10));
        footer.addView(drawerRow("设置", "插件开关 · MCP · 定时 · 环境自检", new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); openSettings(); }
        }));
        footer.addView(drawerRow("文件", "浏览手机里的文件", new View.OnClickListener() {
            @Override public void onClick(View v) {
                closeDrawer();
                try { startActivity(new android.content.Intent(MainActivity.this, FilesActivity.class)); }
                catch (Exception e) { toast("打不开：" + e.getMessage()); }
            }
        }));
        footer.addView(drawerRow("检查更新", "当前 " + Updater.currentVersion(this), new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); checkUpdate(); }
        }));
        footer.addView(drawerRow("审计", Policy.Audit.count(getFilesDir()) + " 条记录", new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); showAudit(); }
        }));
        drawerPanel.addView(footer);

        drawerPanel.setTranslationX(-drawerWidth);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                drawerWidth, ViewGroup.LayoutParams.MATCH_PARENT);
        outer.addView(drawerPanel, dlp);
        return outer;
    }

    /** 长按会话：置顶 / 取消置顶 / 删除。 */
    /** 会话长按菜单：档案板样式——每项一行、发丝线分隔、等宽右侧标号。 */
    private void sessionMenu(final Session s) {
        String pin = s.pinned ? "取消置顶" : "置顶";
        final String[] items = {pin, "导出 Markdown", "删除"};
        final String[] ens = {"PIN / UNPIN", "EXPORT MD", "DELETE"};
        final int[] actions = {0, 1, 2};

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int act = actions[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(13), dp(2), dp(13));

            TextView no = new TextView(this);
            no.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            no.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            no.setTypeface(android.graphics.Typeface.MONOSPACE);
            no.setTextColor(getColor(R.color.label_caption));
            no.setPadding(0, 0, dp(12), 0);
            row.addView(no);

            TextView label = new TextView(this);
            label.setText(items[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTextColor(act == 2 ? getColor(R.color.danger)
                    : getColor(R.color.label_primary));
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label);

            TextView en = new TextView(this);
            en.setText(ens[i]);
            en.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8);
            en.setTypeface(android.graphics.Typeface.MONOSPACE);
            en.setLetterSpacing(0.18f);
            en.setTextColor(getColor(R.color.label_caption));
            row.addView(en);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (menuRef != null) menuRef.dismiss();
                    if (act == 0) togglePin(s);
                    else if (act == 1) exportSession(s);
                    else confirmDeleteSession(s);
                }
            });
            list.addView(row);
            if (i < items.length - 1) {
                View hair = new View(this);
                hair.setBackgroundColor(0x14000000);
                list.addView(hair, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f))));
            }
        }

        final DossierDialog[] holder = new DossierDialog[1];
        DossierDialog dlg = DossierDialog.build(this,
                s.title == null || s.title.isEmpty() ? "新会话" : s.title,
                "SESSION ACTIONS", list, "取消", null);
        dlg.onNegative(null);
        dlg.show();
        menuRef = dlg;
    }

    /** 导出成 Markdown，落盘后给出路径与分享入口。 */
    private void exportSession(final Session s) {
        try {
            final java.io.File md = SessionExport.write(this, s);
            {
            TextView path = new TextView(this);
            path.setText(md.getAbsolutePath());
            path.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            path.setTypeface(android.graphics.Typeface.MONOSPACE);
            path.setTextColor(getColor(R.color.label_secondary));
            DossierDialog.build(this, "已导出", "EXPORTED", path, "知道了", null)
                    .onNegative(null)
                    .show();
        }
        } catch (Throwable t) {
            toast("导出失败：" + t.getMessage());
        }
    }

    /**
     * 搜索会话：标题与正文一起搜，结果按"标题优先、正文按会话顺序"排。
     *
     * 手输两个字以上才搜——一个字会命中太多，翻起来比不搜还慢。
     */
    private void showSessionSearch() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(4));

        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("搜标题或正文，比如 部署 / npm / 塔罗");
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setSingleLine(true);
        box.addView(input);

        final TextView status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        status.setTextColor(getColor(R.color.label_tertiary));
        status.setPadding(0, dp(6), 0, dp(6));
        box.addView(status);

        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        final ScrollView sc = new ScrollView(this);
        sc.addView(results);
        sc.setVisibility(View.GONE);   // 没有结果就不占高度，避免卡片里一大片空白
        box.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));

        // 统一走 DossierDialog 覆盖层：同抬头、同描边按钮、同进出场
        final DossierDialog sdlg = DossierDialog.build(this, "搜索会话", "SEARCH SESSIONS",
                box, "关闭", null);
        sdlg.onNegative(null);
        sdlg.show();
        searchDlg = sdlg;

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence cs, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                String q = e == null ? "" : e.toString().trim();
                results.removeAllViews();
                if (q.length() < 2) {
                    status.setText(q.isEmpty() ? "输入至少 2 个字开始搜" : "再多输一个字");
                    return;
                }
                final java.util.List<SessionSearch.Hit> hits =
                        SessionSearch.find(MainActivity.this, q, 40);
                status.setText(hits.isEmpty() ? "没找到" : ("找到 " + hits.size() + " 处"));
                sc.setVisibility(hits.isEmpty() ? View.GONE : View.VISIBLE);
                for (final SessionSearch.Hit h : hits) {
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(4), dp(8), dp(4), dp(8));

                    TextView t = new TextView(MainActivity.this);
                    String title = h.session.title == null || h.session.title.isEmpty()
                            ? "新会话" : h.session.title;
                    t.setText(title);
                    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    t.setTextColor(getColor(R.color.label_primary));
                    t.setSingleLine(true);
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    row.addView(t);

                    TextView sn = new TextView(MainActivity.this);
                    sn.setText(h.snippet);
                    sn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    sn.setTextColor(getColor(R.color.label_secondary));
                    sn.setMaxLines(2);
                    sn.setPadding(0, dp(2), 0, dp(2));
                    row.addView(sn);

                    TextView meta = new TextView(MainActivity.this);
                    meta.setText(("标题".equals(h.role) ? "标题命中" : ("第 " + (h.index + 1) + " 条 · " + h.role))
                            + " · " + relTime(h.session.updated));
                    meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                    meta.setTextColor(getColor(R.color.label_tertiary));
                    row.addView(meta);

                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            sdlg.dismiss();
                            loadSession(h.session.id);
                        }
                    });
                    results.addView(row);

                    View div = new View(MainActivity.this);
                    div.setBackgroundColor(getColor(R.color.border_l1));
                    results.addView(div, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
                }
            }
        });

        sdlg.show();
        input.requestFocus();
    }

    private void togglePin(Session s) {
        List<Session> all = Session.list(this);
        for (Session x : all) {
            if (x.id.equals(s.id)) {
                x.pinned = !x.pinned;
                x.updated = x.updated;   // 时间不动，置顶靠 pinned 排序
                break;
            }
        }
        Session.saveIndex(this, all);
        toast(s.pinned ? "已取消置顶" : "已置顶");
        refreshDrawer();
    }
    /**
     * 侧栏一行：单行标题 + 右侧相对时间（桌面版就是这样，不是两行 token 统计）。
     * active=true 时整行加圆角底，对应桌面的当前会话高亮。
     */
    private View drawerRow(String title, String meta, View.OnClickListener l) {
        return drawerRow(title, meta, l, false);
    }

    private View drawerRow(String title, final String meta, View.OnClickListener l, boolean active) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        if (l != null) row.setOnClickListener(l);
        if (active) row.setBackgroundResource(R.drawable.bg_chip);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(Skin.colorOf(this, active ? R.color.label_primary : R.color.label_secondary,
                    getColor(active ? R.color.label_primary : R.color.label_secondary)));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (meta != null && !meta.isEmpty()) {
            TextView m = new TextView(this);
            m.setText(meta);
            m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            m.setTextColor(Skin.colorOf(this, R.color.label_caption, getColor(R.color.label_caption)));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = dp(10);
            row.addView(m, mlp);
        }
        return row;
    }

    /**
     * 会话最近一次活动 → 桌面版那种相对时间。
     *
     * 之前只算"天"，同一天内所有会话都显示「刚刚」，看起来像时间坏了：
     * 分钟级、小时级也要区分。
     */
    private String relTime(long ms) {
        if (ms <= 0) return "";
        long diff = Math.max(0, System.currentTimeMillis() - ms);
        long min = diff / 60000L;
        if (min < 1) return "刚刚";
        if (min < 60) return min + "分钟";
        long hour = min / 60;
        if (hour < 24) return hour + "小时";
        long day = hour / 24;
        if (day == 1) return "1天";
        if (day < 30) return day + "天";
        return (day / 30) + "个月";
    }

    /** 桌面版那种居中的「＋ 新会话」大按钮。 */
    /** 「展开其余 N 个会话 / 收起」这种次级动作：字号更小、颜色更灰，不与会话行同级。 */
    private View drawerActionRow(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(getColor(R.color.label_tertiary));
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView caret = new TextView(this);
        caret.setText("›");
        caret.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        caret.setTextColor(getColor(R.color.label_caption));
        row.addView(caret);
        return row;
    }

    private View newSessionButton() {
        TextView b = new TextView(this);
        b.setText("＋  新会话");
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTextColor(getColor(R.color.label_primary));
        b.setGravity(Gravity.CENTER);
        b.setBackgroundResource(R.drawable.bg_chip);
        b.setPadding(0, dp(11), 0, dp(11));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(); onFresh(); }
        });
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(12), dp(8), dp(12), dp(10));
        wrap.addView(b, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** 分组小标题：桌面端是 12sp 灰字，缩进和行内一致。 */
    /**
     * 侧栏分区标题：走渲染层同一套语法（中文 + 等宽英文 + 橙线），
     * 不再各写一份大字。text 里允许用 "中文 · 说明" 的形式。
     */
    private View sectionLabel(String text) {
        String zh = text, en = "";
        int dot = text.indexOf(" · ");
        if (dot > 0) { zh = text.substring(0, dot); en = text.substring(dot + 3); }
        return sectionLabel(null, zh, en);
    }

    /** 带编号的分区标题（01 工作区 / 02 历史会话）。 */
    private View sectionLabel(String index, String zh, String en) {
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setPadding(dp(20), dp(8), dp(20), dp(2));
        holder.addView(Skin.section(this, index,
                zh, en == null ? "" : en.toUpperCase(java.util.Locale.US)));
        return holder;
    }


    /**
     * 内置侧栏条目也注册成"贡献"，走和插件同一条渲染路径。
     * 这样扩展点不是给插件开的旁路，而是侧栏的唯一来源。
     */


    /** 已启用的插件把贡献注册进扩展点（幂等：按插件先清后注册）。 */
    private void registerPluginContributions() {
        // 先做一次示例插件迁移：App 已在运行时 onCreate 不会重跑，
        // 否则"装完新版本但没冷启动"就会一直用旧 manifest（踩过）。
        for (Plugin p : Plugin.installed(this)) {
            if (Plugin.isOn(this, p.id)) p.registerContributions(this);
        }
    }

    /** 声明式"宿主动作"落到页面功能上：贡献不持有 Activity，靠这里分发。 */
    private final ExtRenderer.HostActions hostActions = new ExtRenderer.HostActions() {
        @Override public void onHostAction(String name, JSONObject data) {
            if (Builtins.ACTION_SEARCH.equals(name)) {
                showSessionSearch();
            } else if (Builtins.ACTION_WORKSPACE.equals(name)) {
                showWorkspaceSheet();

            } else if (Builtins.ACTION_FILES.equals(name)) {
                try {
                    startActivity(new android.content.Intent(MainActivity.this, FilesActivity.class));
                } catch (Throwable t) {
                    toast("打不开文件页：" + t.getMessage());
                }
            }
        }
    };


    /** 侧栏行依次落下：每行 14ms，最多叠 12 行，再多就一起出现。 */
    private void staggerDrawer() {
        if (drawerBody == null) return;
        drawerBody.postDelayed(new Runnable() {
            @Override public void run() {
                int n = Math.min(drawerBody.getChildCount(), 12);
                for (int i = 0; i < n; i++) {
                    View v = drawerBody.getChildAt(i);
                    v.setAlpha(0f);
                    v.setTranslationY(dp(10));
                    v.animate().alpha(1f).translationY(0f)
                            .setStartDelay(i * 14L)
                            .setDuration(Skin.T_FADE)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                            .start();
                }
            }
        }, 20);
    }

    private void refreshDrawer() {
        if (drawerBody == null) return;
        drawerBody.removeAllViews();
        staggerDrawer();

        drawerBody.addView(newSessionButton());

        drawerBody.addView(sectionLabel("01", "工作区", Workspaces.current(this).name));
        // 侧栏条目全部来自扩展点：内置的和插件的走同一个渲染器
        ExtRenderer.render(this, drawerBody, Ext.SIDEBAR,
                new ExtRenderer.RowFactory() {
                    @Override public void make(LinearLayout parent, String label,
                                               String sub, View.OnClickListener click) {
                        parent.addView(drawerRow(label, sub, click));
                    }
                }, false);

        // 隔离进程插件：点开时向 :plugin 要一页描述，主进程画
        for (final String[] rp : RemoteUi.list(this)) {
            View row = drawerRow(rp[1], "独立进程 · " + rp[0], new View.OnClickListener() {
                @Override public void onClick(View v) {
                    closeDrawer();
                    RemoteUi.page(MainActivity.this, rp[0], new RemoteUi.Callback() {
                        @Override public void ok(final String json) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    try {
                                        showPageView(PageSpec.render(MainActivity.this,
                                                new org.json.JSONObject(json)), rp[1]);
                                    } catch (Throwable e) {
                                        toast("页面解析失败");
                                    }
                                }
                            });
                        }
                        @Override public void fail(final String why) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() { toast("插件失败：" + why); }
                            });
                        }
                    });
                }
            });
            drawerBody.addView(row);
        }

        // 原生 UI 插件：每个插件一行，点开是插件自己 new 出来的原生界面
        for (final UiPlugins.Loaded up : uiPlugins) {
            View row = drawerRow(up.title, up.subtitle, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    closeDrawer();
                    UiPlugins.show(MainActivity.this, up);
                }
            });
            drawerBody.addView(row);
        }

        // 定时任务从设置里挪到抽屉：它是"日常要用的东西"，不是配置项
        View sched = drawerActionRow("定时任务");
        // 和插件贡献的行同一套字号：drawerActionRow 默认是小字灰字，看着"淡"
        ExtRenderer.skinRow(sched);
        sched.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                closeDrawer();
                try {
                    startActivity(new android.content.Intent(MainActivity.this, ScheduleActivity.class));
                } catch (Throwable ignored) {}
            }
        });
        drawerBody.addView(sched);

        drawerBody.addView(sectionLabel("02", "历史会话", "长按置顶 / 删除"));
        List<Session> all = Session.list(this, Workspaces.currentId(this));
        if (all.isEmpty()) {
            drawerBody.addView(drawerRow("（还没有会话）", null, null));
        } else {
            int limit = sessionsExpanded ? Math.min(all.size(), 100) : Math.min(all.size(), 6);
            int shown = 0;
            for (final Session s : all) {
                if (shown++ >= limit) break;
                boolean cur = session != null && session.id.equals(s.id);
                // 置顶不用 emoji（📌 跟深色主题不搭）：改成句尾一个小标签
                String title = s.title == null || s.title.isEmpty() ? "新会话" : s.title;
                String no = String.format(java.util.Locale.US, "%02d", shown);
                String name = no + "   " + title + (s.pinned ? "  ·置顶" : "");
                View row = drawerRow(name, relTime(s.updated),
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { closeDrawer(); loadSession(s.id); }
                        }, cur);
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        sessionMenu(s);
                        return true;
                    }
                });
                drawerBody.addView(row);
            }

            int rest = all.size() - limit;
            if (!sessionsExpanded && rest > 0) {
                View more = drawerActionRow("展开其余 " + rest + " 个会话");
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        sessionsExpanded = true;
                        refreshDrawer();
                    }
                });
                drawerBody.addView(more);
            } else if (sessionsExpanded && all.size() > 6) {
                View less = drawerActionRow("收起");
                less.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        sessionsExpanded = false;
                        refreshDrawer();
                    }
                });
                drawerBody.addView(less);
            }
        }

    }

    private void confirmDeleteSession(Session s) {
        String title = s.title == null || s.title.isEmpty() ? "新会话" : s.title;
        TextView msg = new TextView(this);
        msg.setText("这条会话的记录会一并删除，不能恢复。");
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        msg.setTextColor(getColor(R.color.label_secondary));
        msg.setLineSpacing(dp(3), 1f);

        DossierDialog.build(this, "删除「" + title + "」", "DELETE SESSION", msg,
                        "取消", "删除")
                .onNegative(null)
                .onPositive(new Runnable() {
                    @Override public void run() {
                        Session.delete(MainActivity.this, s.id);
                        if (session != null && session.id.equals(s.id)) {
                            onFresh();          // 删的是当前会话，开一段新的
                        } else {
                            refreshDrawer();
                        }
                        toast("已删除");
                    }
                })
                .show();
    }
    private void openDrawer() {
        refreshDrawer();
        drawerScrim.setVisibility(View.VISIBLE);
        drawerScrim.setAlpha(0f);
        drawerScrim.animate().alpha(1f).setDuration(160).start();
        drawerPanel.animate().translationX(0f).setDuration(200).start();
    }

    private void closeDrawer() {
        drawerPanel.animate().translationX(-drawerWidth).setDuration(180).start();
        drawerScrim.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
            @Override public void run() { drawerScrim.setVisibility(View.GONE); }
        }).start();
    }

    @Override
    public void onBackPressed() {
        if (drawerScrim != null && drawerScrim.getVisibility() == View.VISIBLE) {
            closeDrawer();
            return;
        }
        super.onBackPressed();
    }
    private void openSettings() {
        try { startActivity(new android.content.Intent(this, SettingsActivity.class)); }
        catch (Exception e) { toast("打不开设置：" + e.getMessage()); }
    }

    private String apiKey() { return Secret.get(prefs); }

    /** 权限胶囊的口径和桌面版一致：完全权限 / 仅 app / 全部开放。 */
    /** 顶栏/输入框都太窄，模型名只留短名。 */
    private String modelShort() {
        return model == null ? "flash" : model.replace("deepseek-", "");
    }

    private String tierLabel() {
        boolean a = UiAgentService.isReady() || Compat.a11yInSettings(this);
        boolean r = root;
        if (r) return "全部开放";
        return a ? "完全权限" : "仅 app";
    }

    private String tiers(boolean a11y) {
        StringBuilder sb = new StringBuilder("app");
        if (a11y) sb.append("+a11y");
        if (root) sb.append("+root");
        return sb.toString();
    }

    // ---------------- 会话 / 模式 / 工作区 ----------------

    private void initSession() {
        mode = Mode.byId(prefs.getString("mode", "cordis"));
        String sid = prefs.getString("session_id", "");
        if (!sid.isEmpty()) {
            for (Session s : Session.list(this)) {
                if (s.id.equals(sid)) { session = s; break; }
            }
            if (session == null) session = new Session(sid);
        }
        // 上次的会话可能属于别的工作区：恢复它会让标题和底栏的工作区对不上。
        // 这种情况改成"打开当前工作区最近的一段会话"，没有就新建。
        if (session != null && !Workspaces.currentId(this).equals(session.ws)) {
            List<Session> mine = Session.list(this, Workspaces.currentId(this));
            session = mine.isEmpty() ? null : mine.get(0);
        }
        if (session == null) {
            session = Session.create(this);
            session.ws = Workspaces.currentId(this);
            Session.touch(this, session);
            prefs.edit().putString("session_id", session.id).apply();
        }
        if (Session.body(this, session.id).isFile()) {
            // 有历史就别先闪一下空状态：把"ArsNova Agens + 建议"先撤掉，
            // 换成一行极轻的"正在载入"，等 renderHistory 顶上来。
            if (transcript != null && transcript.findViewWithTag("empty") != null) {
                transcript.removeAllViews();
        resetTranscriptRefs();
                TextView loading = new TextView(this);
                loading.setText("载入中…");
                loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                loading.setTextColor(getColor(R.color.label_caption));
                loading.setPadding(dp(2), dp(20), dp(2), dp(20));
                transcript.addView(loading);
            }
            new Thread(new Runnable() {
                @Override public void run() {
                    ensureAgent();
                    ui.post(new Runnable() {
                        @Override public void run() {
                        renderHistory();
                        scrollDown(true);   // 切会话后回到最新一条
                        refreshMeta();
                        autoResumeIfNeeded();
                    }
                    });
                }
            }).start();
        }
        refreshMeta();
    }

    /**
     * 工作区选择面板。
     *
     * 用自绘的纵向列表而不是 AlertDialog.setItems：这样名字和路径能分两行排版，
     * 当前工作区有个圆点标记，长按非「完全权限」的项可以重命名 / 删除。
     */
    private void showWorkspaceSheet() {
        final List<Workspaces.W> all = Workspaces.all(this);
        final String cur = Workspaces.currentId(this);
        final DossierDialog[] dref = new DossierDialog[1];

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(null);   // 外层 DossierDialog 已经是纸面，别再叠一层白
        panel.setPadding(0, dp(4), 0, dp(4));


        for (final Workspaces.W w : all) {
            boolean active = w.id.equals(cur);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(12), dp(2), dp(12));
            if (active) row.setBackground(null);
            row.setBackgroundColor(active ? 0x14E46F24 : 0x00000000);

            TextView dot = new TextView(this);
            dot.setText(active ? "●" : "○");
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            dot.setTextColor(getColor(active ? R.color.brand_fg : R.color.label_caption));
            dot.setPadding(0, 0, dp(10), 0);
            row.addView(dot);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(w.name);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            name.setTextColor(getColor(R.color.label_primary));
            TextView path = new TextView(this);
            path.setText(w.path);
            path.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            path.setTextColor(getColor(R.color.label_caption));
            path.setSingleLine(true);
            col.addView(name);
            col.addView(path);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (dref[0] != null) dref[0].dismiss();
                    switchWorkspace(w.id);
                }
            });
            if (!Workspaces.FULL_ID.equals(w.id)) {
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        if (dref[0] != null) dref[0].dismiss();
                        workspaceMenu(w);
                        return true;
                    }
                });
            }
            panel.addView(row);
        }

        View div = new View(this);
        div.setBackgroundColor(getColor(R.color.border_l1));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dlp.topMargin = dp(8);
        dlp.bottomMargin = dp(4);
        panel.addView(div, dlp);

        TextView add = new TextView(this);
        add.setText("＋  新建工作区");
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        add.setTextColor(getColor(R.color.accent));
        add.setPadding(dp(14), dp(14), dp(14), dp(14));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (dref[0] != null) dref[0].dismiss();
                promptNewWorkspace();
            }
        });
        panel.addView(add);

        // 自己画「关闭」，不用系统的按钮条——那条是白底，跟深色面板打架

        // 面板自带「关闭」，这里不再重复一个底部按钮
        dref[0] = DossierDialog.build(this, "工作区", "WORKSPACE", panel, "关闭", null);
        dref[0].onNegative(null);
        dref[0].show();
    }

    /** 长按工作区：重命名 / 删除。 */
    private void workspaceMenu(final Workspaces.W w) {
        String[] items = {"重命名", "删除（会话保留在列表里）"};
        android.content.DialogInterface.OnClickListener wl =
                new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) promptRenameWorkspace(w);
                        else confirmDeleteWorkspace(w);
                    }
                };
        final DossierDialog[] wref = new DossierDialog[1];
        wref[0] = DossierDialog.build(this, w.name, "WORKSPACE",
                dossierMenu(items, wl, wref), "取消", null);
        wref[0].onNegative(null);
        wref[0].show();
    }

    private void promptRenameWorkspace(final Workspaces.W w) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_sheet);
        panel.setPadding(dp(20), dp(16), dp(20), dp(10));

        TextView title = new TextView(this);
        title.setText("重命名工作区");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTextColor(getColor(R.color.label_primary));
        panel.addView(title);

        final android.widget.EditText input = new android.widget.EditText(this);
        input.setText(w.name);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTextColor(getColor(R.color.label_primary));
        input.setBackgroundResource(R.drawable.bg_field);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(12);
        panel.addView(input, ilp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(android.view.Gravity.END);
        buttons.setPadding(0, dp(14), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setTextColor(getColor(R.color.label_caption));
        cancel.setPadding(dp(16), dp(10), dp(16), dp(10));
        buttons.addView(cancel);

        TextView ok = new TextView(this);
        ok.setText("保存");
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ok.setTextColor(getColor(R.color.accent));
        ok.setPadding(dp(16), dp(10), dp(4), dp(10));
        buttons.addView(ok);
        panel.addView(buttons);

        showPanelDialog(panel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (currentOverlay != null) currentOverlay.dismiss();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { toast("名字不能为空"); return; }
                if (currentOverlay != null) currentOverlay.dismiss();
                Workspaces.rename(MainActivity.this, w.id, name);
                if (chipWs != null) {
                    chipWs.setText(Workspaces.current(MainActivity.this).name + " ▾");
                }
                refreshDrawer();
                showWorkspaceSheet();
            }
        });
    }

    private void confirmDeleteWorkspace(final Workspaces.W w) {
        showPanelDialog(buildConfirmPanel(
                "删除工作区",
                "「" + w.name + "」\n\n只移除这个入口，目录和里面的文件都保留：\n" + w.path,
                "删除", R.color.danger,
                new Runnable() {
                    @Override public void run() {
                        Workspaces.remove(MainActivity.this, w.id);
                        if (chipWs != null) {
                            chipWs.setText(Workspaces.current(MainActivity.this).name + " ▾");
                        }
                        switchWorkspace(Workspaces.currentId(MainActivity.this));
                        refreshDrawer();
                        toast("已删除工作区");
                    }
                }));
    }

    /**
     * 统一的深色面板对话框。
     *
     * 系统的 AlertDialog 在深色主题下会给一条白底按钮栏，跟面板打架；
     * 所以一律自绘：面板自己带标题、内容、按钮。
     */
    private void showPanelDialog(View panel) {
        // 面板自己带标题/内容/按钮，这里只借覆盖层的外壳
        currentOverlay = DossierDialog.build(this, "", "", panel, null, null);
        currentOverlay.show();
    }

    /** 标题 + 说明 + [取消][确认] 的面板。 */
    private View buildConfirmPanel(String title, String message, String okLabel,
                                   int okColorRes, final Runnable onOk) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_sheet);
        panel.setPadding(dp(20), dp(16), dp(20), dp(10));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setTextColor(getColor(R.color.label_primary));
        panel.addView(t);

        TextView m = new TextView(this);
        m.setText(message);
        m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        m.setTextColor(getColor(R.color.label_secondary));
        m.setLineSpacing(dp(4), 1f);
        m.setPadding(0, dp(10), 0, dp(6));
        panel.addView(m);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(android.view.Gravity.END);
        buttons.setPadding(0, dp(14), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setTextColor(getColor(R.color.label_caption));
        cancel.setPadding(dp(16), dp(10), dp(16), dp(10));
        buttons.addView(cancel);

        TextView ok = new TextView(this);
        ok.setText(okLabel);
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ok.setTextColor(getColor(okColorRes));
        ok.setPadding(dp(16), dp(10), dp(4), dp(10));
        buttons.addView(ok);
        panel.addView(buttons);

        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (currentOverlay != null) currentOverlay.dismiss();
            }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (currentOverlay != null) currentOverlay.dismiss();
                onOk.run();
            }
        });
        return panel;
    }

    /** 新建工作区：自绘深色面板，名字 + 目录（可挑手机里的文件夹）。 */
    private void promptNewWorkspace() {
        final String[] chosen = {null};   // null = 用默认目录

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_sheet);
        panel.setPadding(dp(20), dp(16), dp(20), dp(12));

        TextView title = new TextView(this);
        title.setText("新建工作区");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTextColor(getColor(R.color.label_primary));
        panel.addView(title);

        TextView hint = new TextView(this);
        hint.setText("每个工作区有自己的对话历史和目录");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(getColor(R.color.label_caption));
        hint.setPadding(0, dp(4), 0, dp(14));
        panel.addView(hint);

        final android.widget.EditText input = new android.widget.EditText(this);
        input.setHint("名字，例如 论文 / 网站 / 实验");
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTextColor(getColor(R.color.label_primary));
        input.setHintTextColor(getColor(R.color.label_caption));
        input.setBackgroundResource(R.drawable.bg_field);
        input.setSingleLine(true);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        panel.addView(input);

        final TextView pathView = new TextView(this);
        pathView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pathView.setTextColor(getColor(R.color.label_caption));
        pathView.setPadding(dp(2), dp(10), dp(2), 0);
        pathView.setText("目录：自动（/sdcard/ArsNovaAgens/ws_<名字>）");
        panel.addView(pathView);

        TextView pick = new TextView(this);
        pick.setText("📁  选择手机里的文件夹…");
        pick.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pick.setTextColor(getColor(R.color.accent));
        pick.setPadding(dp(2), dp(12), dp(2), dp(8));
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pickFolder(new View.OnClickListener() {
                    @Override public void onClick(View ignore) {}
                }, new FolderPick() {
                    @Override public void onPick(String path) {
                        chosen[0] = path;
                        pathView.setText("目录：" + path);
                    }
                });
            }
        });
        panel.addView(pick);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(android.view.Gravity.END);
        buttons.setPadding(0, dp(16), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setTextColor(getColor(R.color.label_caption));
        cancel.setPadding(dp(16), dp(10), dp(16), dp(10));
        buttons.addView(cancel);

        TextView ok = new TextView(this);
        ok.setText("创建");
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ok.setTextColor(getColor(R.color.accent));
        ok.setPadding(dp(16), dp(10), dp(4), dp(10));
        buttons.addView(ok);
        panel.addView(buttons);

        final DossierDialog dlg = DossierDialog.build(this, "", "", panel, null, null);
        dlg.show();
        currentOverlay = dlg;
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { toast("先起个名字"); return; }
                String path = chosen[0];
                if (path == null) {
                    File base = Ws.preferred(MainActivity.this);
                    path = new File(base, "ws_" + name.replaceAll("[^\\w\\u4e00-\\u9fa5]", "_"))
                            .getAbsolutePath();
                }
                dlg.dismiss();
                Workspaces.W w = Workspaces.create(MainActivity.this, name, path);
                switchWorkspace(w.id);
                showWorkspaceSheet();
            }
        });
    }

    /** 目录选择回调。 */
    private interface FolderPick { void onPick(String path); }

    /**
     * 手机内的文件夹选择器。
     *
     * 不用 SAF 的 ACTION_OPEN_DOCUMENT_TREE：它给的是 content:// URI，
     * 转成真实路径在各种 ROM 上都不稳；这里直接读 /sdcard 的目录树
     * （有「所有文件访问」权限就够）。
     */
    private void pickFolder(View.OnClickListener unused, final FolderPick cb) {
        final File root = android.os.Environment.getExternalStorageDirectory();
        final File[] cur = {root};

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.bg_sheet);
        panel.setPadding(dp(16), dp(14), dp(16), dp(10));

        final TextView head = new TextView(this);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        head.setTextColor(getColor(R.color.label_primary));
        head.setPadding(dp(4), 0, dp(4), dp(8));
        panel.addView(head);

        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        panel.addView(sc, slp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(android.view.Gravity.END);
        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cancel.setTextColor(getColor(R.color.label_caption));
        cancel.setPadding(dp(16), dp(12), dp(16), dp(10));
        buttons.addView(cancel);
        TextView ok = new TextView(this);
        ok.setText("选择这个文件夹");
        ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ok.setTextColor(getColor(R.color.accent));
        ok.setPadding(dp(16), dp(12), dp(4), dp(10));
        buttons.addView(ok);
        panel.addView(buttons);

        final DossierDialog[] holder = new DossierDialog[1];

        final Runnable render = new Runnable() {
            @Override public void run() {
                head.setText("📁 " + cur[0].getAbsolutePath());
                list.removeAllViews();
                if (!cur[0].equals(root)) {
                    addFolderRow(list, "↩ 上一级", new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            File up = cur[0].getParentFile();
                            if (up != null) { cur[0] = up; run(); }
                        }
                    });
                }
                File[] kids = cur[0].listFiles();
                if (kids == null) return;
                java.util.Arrays.sort(kids, new java.util.Comparator<File>() {
                    @Override public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (final File f : kids) {
                    if (!f.isDirectory() || f.getName().startsWith(".")) continue;
                    addFolderRow(list, "📂 " + f.getName(), new View.OnClickListener() {
                        @Override public void onClick(View v) { cur[0] = f; run(); }
                    });
                }
            }
        };
        render.run();

        holder[0] = DossierDialog.build(this, "", "", panel, null, null);
        holder[0].show();
        currentOverlay = holder[0];
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { holder[0].dismiss(); }
        });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                holder[0].dismiss();
                cb.onPick(cur[0].getAbsolutePath());
            }
        });
    }

    private void addFolderRow(LinearLayout parent, String label, View.OnClickListener click) {
        TextView row = new TextView(this);
        row.setText(label);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.setTextColor(getColor(R.color.label_primary));
        row.setPadding(dp(8), dp(11), dp(8), dp(11));
        row.setOnClickListener(click);
        parent.addView(row);
    }

    private void switchWorkspace(String id) {
        if (id.equals(Workspaces.currentId(this))) return;
        Workspaces.setCurrent(this, id);
        if (chipWs != null) chipWs.setText(Workspaces.current(this).name + " ▾");
        // 切到该工作区最近的一段会话；没有就开一段新的
        List<Session> mine = Session.list(this, id);
        if (mine.isEmpty()) {
            onFresh();
        } else {
            loadSession(mine.get(0).id);
        }
        refreshDrawer();
        toast("已切到工作区：" + Workspaces.current(this).name);
    }


    /**
     * 档案揭幕：切换会话时铺一层纸色，等宽读数 + 橙色扫描线，
     * 260ms 铺满、160ms 淡出——和启动动画揭幕的手感一致。
     */
    private void dossierWipe(String label) {
        if (rootFrame == null) return;
        try {
            final LinearLayout veil = new LinearLayout(this);
            veil.setOrientation(LinearLayout.VERTICAL);
            veil.setGravity(Gravity.CENTER);
            veil.setBackgroundColor(getColor(R.color.bg_base));
            // 纯装饰层：绝不接收触摸，否则一旦没被移除就会吃掉全屏点击
            veil.setClickable(false);
            veil.setFocusable(false);
            veil.setEnabled(false);

            TextView t = new TextView(this);
            t.setText("[ SESSION ]  " + (label == null ? "" : label.toUpperCase(java.util.Locale.US)));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            t.setTypeface(android.graphics.Typeface.MONOSPACE);
            t.setLetterSpacing(0.26f);
            t.setTextColor(getColor(R.color.label_tertiary));
            veil.addView(t);

            final View line = new View(this);
            line.setBackgroundColor(getColor(R.color.accent));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(2));
            lp.topMargin = dp(8);
            veil.addView(line, lp);

            rootFrame.addView(veil, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            line.animate().translationX(0f).setDuration(10).start();
            final int full = dp(120);
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofInt(0, full);
            va.setDuration(260);
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    ViewGroup.LayoutParams p = line.getLayoutParams();
                    p.width = (int) (Integer) a.getAnimatedValue();
                    line.setLayoutParams(p);
                }
            });
            va.start();

            veil.animate().alpha(0f).setStartDelay(300).setDuration(160).start();
            // 不依赖动画回调：到点无条件移除，避免残留的透明层
            rootFrame.postDelayed(new Runnable() {
                @Override public void run() {
                    try { rootFrame.removeView(veil); } catch (Throwable ignored) {}
                }
            }, 520);
        } catch (Throwable ignored) {}
    }

    private void loadSession(String id) {
        dossierWipe("SWITCH");
        // 切会话后重新从底部开始看；正在跑的那个会话留在后台继续
        agent = null;
        assistantView = null;
        assistantBuf.setLength(0);
        thinkingBlock = null;
        destroyWebviews();
        transcript.removeAllViews();
        resetTranscriptRefs();
        session = null;
        for (Session s : Session.list(this)) {
            if (s.id.equals(id)) { session = s; break; }
        }
        if (session == null) session = new Session(id);
        prefs.edit().putString("session_id", id).apply();
        running = runningSessions.contains(id);
        setSendState(running);
        // 待办清单也是按会话存的：切过来要先读回，否则底部还挂着上一个会话的进度
        todoSummary = Todo.summary(this, id);
        refreshTodoLine();
        new Thread(new Runnable() {
            @Override public void run() {
                ensureAgent();
                ui.post(new Runnable() {
                    @Override public void run() { renderHistory(); refreshMeta(); autoResumeIfNeeded(); }
                });
            }
        }).start();
        refreshMeta();
    }

    /** 把历史消息重绘到对话流里（跳过第 0 条 system）。 */
    private void renderHistory() {
        if (agent == null) return;
        JSONArray h = agent.history();
        // 历史里的文件卡片靠索引复原：它记的是"第几条消息之后挂了哪些文件"
        java.util.Map<Integer, java.util.List<String>> marks = loadFileMarks();
        for (int i = 1; i < h.length(); i++) {
            JSONObject m;
            try { m = h.getJSONObject(i); } catch (Exception e) { continue; }
            String role = m.optString("role", "");
            if ("user".equals(role)) {
                addUserMessage(m);
            } else if ("assistant".equals(role)) {
                JSONArray calls = m.optJSONArray("tool_calls");
                if (calls != null) {
                    for (int k = 0; k < calls.length(); k++) {
                        try {
                            JSONObject fn = calls.getJSONObject(k).getJSONObject("function");
                            String tn = fn.optString("name");
                            addToolChip(tn, detailFromArgs(tn, fn.optString("arguments", "")), true);
                        } catch (Exception ignored) {}
                    }
                }
                String c = m.optString("content", "");
                if (!c.isEmpty()) {
                    TextView tv = new TextView(this);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    tv.setTextColor(getColor(R.color.label_primary));
                    tv.setLineSpacing(dp(5), 1f);
                    tv.setTextIsSelectable(true);
                    tv.setText(Markdown.render(this, c));
                    tv.setTag("atext");

                    // 和实时输出同款：橙线 + 落款，历史回放也要有
                    LinearLayout wrap = new LinearLayout(this);
                    wrap.setOrientation(LinearLayout.VERTICAL);

                    LinearLayout cap = new LinearLayout(this);
                    cap.setOrientation(LinearLayout.HORIZONTAL);
                    cap.setGravity(Gravity.CENTER_VERTICAL);
                    cap.setPadding(0, 0, 0, dp(6));
                    View capRule = new View(this);
                    capRule.setBackgroundColor(Skin.ACCENT);
                    cap.addView(capRule, new LinearLayout.LayoutParams(Math.max(2, dp(2)), dp(12)));
                    TextView capText = Skin.mono(this, "AGENS · OUTPUT");
                    capText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 7.5f);
                    capText.setPadding(dp(8), 0, 0, 0);
                    cap.addView(capText);
                    wrap.addView(cap);

                    wrap.addView(tv);
                    addView(wrap);
                }
            }

            if ("assistant".equals(role)) {
                String body = m.optString("content", "");
                if (!body.isEmpty()) lastSegment = body;
            }

            // 这一条之后挂过的文件：索引对上就补回卡片
            java.util.List<String> after = marks.get(i + 1);
            if (after != null) {
                for (String path : after) {
                    File f = new File(path);
                    // 旧索引里存的是"本轮碰过的所有文件"，这里再按交付型筛一遍，
                    // 免得历史会话里冒出当年的草稿和截图。
                    // 用这一轮的回答正文来判断，而不是传 null。
                    // 传 null 时 Attach 会放行所有"交付型扩展名"，于是历史里冒出
                    // 当年顺手写过、但回答根本没提的文件——屏幕上那两张莫名附件就是这么来的。
                    String turnAnswer = lastSegment == null ? "" : lastSegment;
                    if (f.isFile() && Attach.shouldCard(f, turnAnswer)) addView(buildFileCard(f));
                }
            }
        }
        foldHistoryTurns();
        flushHistoryFooters();
        scrollDown();
    }

    private void showAudit() {
        int n = Policy.Audit.count(getFilesDir());
        TextView abody = new TextView(this);
        abody.setText(n + " 条记录（append-only + hash 链）\n文件：files/audit.log");
        abody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        abody.setTextColor(getColor(R.color.label_secondary));
        abody.setLineSpacing(dp(3), 1f);
        DossierDialog.build(this, "审计", "AUDIT", abody, "好", null)
                .onNegative(null)
                .show();
    }


    /** 档案板编号菜单：点行先关弹窗再回调。 */
    private LinearLayout dossierMenu(String[] items,
                                     final android.content.DialogInterface.OnClickListener l,
                                     final DossierDialog[] ref) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(13), 0, dp(13));

            TextView no = new TextView(this);
            no.setText(String.format(java.util.Locale.US, "%02d", i + 1));
            no.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            no.setTypeface(android.graphics.Typeface.MONOSPACE);
            no.setTextColor(getColor(R.color.label_caption));
            no.setPadding(0, 0, dp(12), 0);
            row.addView(no);

            TextView label = new TextView(this);
            label.setText(items[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            label.setTextColor(getColor(R.color.label_primary));
            row.addView(label);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (ref[0] != null) ref[0].dismiss();
                    l.onClick(null, idx);
                }
            });
            list.addView(row);
            if (i < items.length - 1) {
                View hair = new View(this);
                hair.setBackgroundColor(0x14000000);
                list.addView(hair, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f))));
            }
        }
        return list;
    }

    /** 服务商标签的短名：一行放得下，长名（"通义千问（兼容模式）"）会把行撑爆。 */
    private static final java.util.Map<String, String> SHORT_PROVIDER =
            new java.util.HashMap<String, String>() {{
                put("deepseek", "DeepSeek");
                put("openai", "OpenAI");
                put("kimi", "Kimi");
                put("qwen", "通义");
                put("glm", "GLM");
                put("minimax", "MiniMax");
                put("silicon", "硅基");
                put("custom", "自定义");
            }};

    private void askKey() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(0));

        // 只让人填两样：key + 选厂家。地址由厂家决定 —— 除非选"自定义"。
        // 不做任何"猜完偷偷试"的动作：网络请求只会在用户真正发消息时发生。
        final String[] picked = { LlmCfg.providerId(this) };

        // 两行放完：8 个厂家横排会被切掉一半（截图里"通"只剩半个字）
        final LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.VERTICAL);
        box.addView(chips);

        final EditText etKey = new EditText(this);
        etKey.setHint("sk-…");
        etKey.setSingleLine(true);
        etKey.setText(apiKey());
        // 默认打码，避免截图/录屏时把 key 带出去
        etKey.setTransformationMethod(
                android.text.method.PasswordTransformationMethod.getInstance());
        box.addView(etKey);

        // 对没用过 AI 接口的人来说，"sk-…" 等于没有说明，这里给一个入口
        TextView howTo = new TextView(this);
        howTo.setText("还没有 key？点这里看怎么获取 →");
        howTo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        howTo.setTextColor(getColor(R.color.accent));
        howTo.setPadding(0, dp(8), 0, dp(4));
        howTo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { KeyHelp.show(MainActivity.this); }
        });
        box.addView(howTo);

        // 只有"自定义"才需要地址
        final LinearLayout customBox = new LinearLayout(this);
        customBox.setOrientation(LinearLayout.VERTICAL);
        TextView baseLabel = new TextView(this);
        baseLabel.setText("接口地址（OpenAI 兼容）");
        baseLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        baseLabel.setTextColor(getColor(R.color.label_tertiary));
        baseLabel.setPadding(0, dp(10), 0, 0);
        final EditText etBase = new EditText(this);
        etBase.setHint(DEFAULT_BASE);
        etBase.setSingleLine(true);
        etBase.setText(prefs.getString("base_url", ""));
        customBox.addView(baseLabel);
        customBox.addView(etBase);
        box.addView(customBox);

        final java.util.List<TextView> chipViews = new java.util.ArrayList<>();
        final java.util.List<String> chipIds = new java.util.ArrayList<>();
        final Runnable[] paint = new Runnable[1];
        paint[0] = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < chipViews.size(); i++) {
                    boolean on = chipIds.get(i).equals(picked[0]);
                    TextView t = chipViews.get(i);
                    t.setTextColor(on ? getColor(R.color.brand_fg) : getColor(R.color.label_secondary));
                    t.setBackgroundResource(on ? R.drawable.bg_send : R.drawable.bg_chip);
                }
                customBox.setVisibility("custom".equals(picked[0]) ? View.VISIBLE : View.GONE);
            }
        };
        for (final String pid : new String[]{"deepseek", "openai", "kimi", "qwen", "glm",
                "minimax", "silicon", "custom"}) {
            LlmCfg.Provider p = LlmCfg.byId(pid);
            TextView chip = new TextView(this);
            chip.setText(SHORT_PROVIDER.get(pid) == null ? p.label : SHORT_PROVIDER.get(pid));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    picked[0] = pid;
                    paint[0].run();
                }
            });
            chipViews.add(chip);
            chipIds.add(pid);
            LinearLayout row;
            if (chipViews.size() % 3 == 1) {          // 1,4,7… 开新行：每行 3 个（弹窗只有 ~200dp 宽）
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                chips.addView(row);
            } else {
                row = (LinearLayout) chips.getChildAt(chips.getChildCount() - 1);
            }
            row.addView(chip);
        }
        paint[0].run();

        // 形状能认出来的（GLM 的 id.secret、MiniMax 的 JWT），粘进来就自动选中对应厂家。
        // 纯本地字符串判断，不联网、不发 key。
        etKey.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                LlmCfg.Provider guess = LlmCfg.detectByFormat(e == null ? "" : e.toString());
                if (guess != null && !guess.id.equals(picked[0])) {
                    picked[0] = guess.id;
                    paint[0].run();
                }
            }
        });

        // 档案板覆盖层：细线输入 + 描边按钮，和其他弹窗同一套
        final DossierDialog kdlg = DossierDialog.build(this, "API Key", "API KEY", box, "取消", "保存");
        kdlg.onNegative(null);
        kdlg.onPositive(new Runnable() {
            @Override public void run() {
                String k = etKey.getText().toString().trim();
                Secret.put(prefs, k);
                String oldProvider = LlmCfg.providerId(MainActivity.this);
                String keepModel = prefs.getString("model", "");
                LlmCfg.Provider p = LlmCfg.byId(picked[0]);
                LlmCfg.use(MainActivity.this, p);          // 厂家/地址/模型一起定
                if (p.id.equals(oldProvider) && !keepModel.isEmpty()) {
                    // 同一家重新保存：保留用户自己选过的模型，别被默认值覆盖
                    prefs.edit().putString("model", keepModel).apply();
                }
                if ("custom".equals(p.id)) {
                    prefs.edit().putString("base_url", etBase.getText().toString().trim()).apply();
                }
                refreshMeta();
                toast("已保存：" + p.label + " · " + LlmCfg.model(MainActivity.this));
            }
        });
        kdlg.show();
    }

    // ---------------- Agent.Listener ----------------

    /**
     * 待办的详情面板。
     *
     * 第一版是 AlertDialog 里塞纯文本（"1. [ ] xxx"），简陋得不像这个 App 的一部分。
     * 这版按界面语言重画：进度条 + 每项一个状态圆点 + 完成项划掉、进行项用强调色。
     */
    private void showTodoSheet() {
        // TodoSheet 现在自己 show（覆盖层），这里只负责调用
        TodoSheet.build(this, session == null ? "" : session.id);
    }

    /** 把「生成进度」和「待办进度」合成一行，空着就整行隐藏。 */
    private void refreshTodoLine() {
        if (genStatus == null) return;
        StringBuilder sb = new StringBuilder();
        if (!todoSummary.isEmpty()) sb.append(todoSummary);
        if (running && genStart > 0) {
            if (sb.length() > 0) sb.append("   ·   ");
            sb.append("正在写 · ").append(assistantBuf.length()).append(" 字 · ")
              .append((System.currentTimeMillis() - genStart) / 1000).append('s');
        }
        if (sb.length() == 0) {
            genStatus.setVisibility(View.GONE);
        } else {
            genStatus.setText(sb.toString());
            genStatus.setVisibility(View.VISIBLE);
        }
    }

    /** 生成过程中刷新进度提示（当前假设：只在写正文时显示）。 */
    private void bumpGenStatus(boolean writing) {
        if (genStatus == null) return;
        if (genStart == 0) genStart = System.currentTimeMillis();
        long sec = (System.currentTimeMillis() - genStart) / 1000;
        int chars = assistantBuf.length();
        if (chars <= 0 && !writing) { genStatus.setVisibility(View.GONE); return; }
        genStatus.setVisibility(View.VISIBLE);
        genStatus.setText("正在写 · " + chars + " 字 · " + sec + "s");
    }

    @Override public void onAssistant(final String delta) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (assistantClosed) {
                    appendFileChips(assistantBuf.toString());
                    // 保持"文字 → 工具 → 文字"的真实顺序：不新开一段的话，
                    // 后一段文字会被追加到最上面那个气泡里，交错就压平了。
                    assistantView = null;
                    assistantBuf.setLength(0);
                    assistantClosed = false;
        fileCardsShown.clear();
        cardShownNames.clear();
        pendingTools.clear();
                }
                ensureAssistantView();
                assistantBuf.append(delta);
                lastSegment = assistantBuf.toString();   // 复制以最后一段为准
                scheduleAssistantRender();
                bumpGenStatus(true);
            }
        });
    }

    @Override public void onReasoning(final String delta) {
        ui.post(new Runnable() {
            @Override public void run() {
                // 以前这里有一句 if (assistantView != null) finishThinking();
                // 正文一开始流式，后面每个思考增量都会"关一块开一块"，产生一堆 1~2 字的残块。
                // 思考块只在工具调用或本轮结束时收口。
                ensureThinkingBlock();
                thinkingChars += delta.length();
                thinkingBuf.append(delta);
                if (thinkingBuf.length() > 40000) {
                    thinkingBuf.delete(0, thinkingBuf.length() - 20000);
                }

                scrollDown();
            }
        });
    }

    @Override public void onTool(final String name, final String detail) {
        ui.post(new Runnable() {
            @Override public void run() {
                finishThinking();      // 开始动手了，思考块在这里收口
                addToolChip(name, detail);
                assistantClosed = true;   // 后面的文字要另起一段
                toolStart = System.currentTimeMillis();
                ui.removeCallbacks(toolTick);
                ui.postDelayed(toolTick, 500);
            }
        });
    }

    /** 本轮工具改动过的文件（来自 Agent 的 collectTouched + 工作区快照）。 */
    private final java.util.LinkedHashSet<String> turnFiles = new java.util.LinkedHashSet<>();
    /** 插件用 DSH_UI 显式要求的卡片：不看回答里有没有点名，一律挂。 */
    private final java.util.LinkedHashSet<String> forcedCards = new java.util.LinkedHashSet<>();

    @Override public void onFilesTouched(final java.util.List<String> paths) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (paths == null) return;
                for (String p : paths) {
                    if (p == null || p.isEmpty()) continue;
                    if (p.startsWith("ui|")) {
                        String real = p.substring(3);
                        if (new File(real).isFile()) forcedCards.add(real);
                    } else if (new File(p).isFile()) {
                        turnFiles.add(p);
                    }
                }
            }
        });
    }

    /** 把这一轮真正挂出来的卡片记进索引（一行一条：序号<TAB>路径），历史重绘时照它复原。 */
    private void saveFileMark(java.util.List<String> paths) {
        try {
            if (agent == null || session == null || paths == null || paths.isEmpty()) return;
            int at = agent.history().length();
            StringBuilder sb = new StringBuilder();
            for (String p : paths) sb.append(at).append('\t').append(p).append('\n');
            File f = new File(Session.dir(this), "files_" + session.id + ".txt");
            java.io.FileOutputStream os = new java.io.FileOutputStream(f, true);
            os.write(sb.toString().getBytes("UTF-8"));
            os.close();
        } catch (Throwable ignored) {}
    }

    /** 读回索引：消息序号 → 文件列表。 */
    private java.util.Map<Integer, java.util.List<String>> loadFileMarks() {
        java.util.Map<Integer, java.util.List<String>> out = new java.util.HashMap<>();
        try {
            if (session == null) return out;
            File f = new File(Session.dir(this), "files_" + session.id + ".txt");
            if (!f.isFile()) return out;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                int idx = Integer.parseInt(line.substring(0, tab));
                String p = line.substring(tab + 1).trim();
                if (p.isEmpty()) continue;
                java.util.List<String> list = out.get(idx);
                if (list == null) { list = new java.util.ArrayList<>(); out.put(idx, list); }
                list.add(p);
            }
            r.close();
        } catch (Throwable ignored) {}
        return out;
    }
    /** 把本轮改动的文件做成卡片；只留成品，和正文里已经挂过的去重。 */
    private void flushTurnFiles() {
        if (turnFiles.isEmpty() && forcedCards.isEmpty()) return;
        String answer = lastAssistantText();
        java.util.List<String> cards = new java.util.ArrayList<>();
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(forcedCards);
        all.addAll(turnFiles);
        for (String p : all) {
            if (cards.size() >= 3) break;                 // 最多 3 张
            if (fileCardsShown.contains(p)) continue;
            File f = new File(p);
            boolean forced = forcedCards.contains(p);
            if (!forced && !Attach.shouldCard(f, answer)) continue;  // 显式要求的不看点名
            if (!cardShownNames.add(f.getName())) continue;   // 同名文件只挂一次
            fileCardsShown.add(p);
            cards.add(p);
            addView(buildFileCard(f));
        }
        saveFileMark(cards);                              // 存下来，历史里才能复原
        turnFiles.clear();
        forcedCards.clear();
        scrollDown();
    }

    /** 本回合最后一条助手正文，用来判断哪个文件被"点名"了。 */
    private String lastAssistantText() {
        if (assistantView != null && assistantView.getText() != null
                && assistantView.getText().length() > 0) {
            CharSequence cs = assistantView.getText();
            return cs.toString();
        }
        return assistantBuf.toString();
    }
    @Override public void onToolDone(final String name, final long ms) {
        ui.post(new Runnable() {
            @Override public void run() {
                ui.removeCallbacks(toolTick);
                String dur = ms < 1000 ? ms + "ms" : String.format("%.1fs", ms / 1000.0);
                // 按名字找最早那个还没完成的芯片——并行调用时不能只认最后一个
                PendingTool hit = null;
                for (PendingTool p : pendingTools) {
                    if (p.name.equals(name)) { hit = p; break; }
                }
                if (hit == null && !pendingTools.isEmpty()) hit = pendingTools.get(0);
                if (hit != null) {
                    hit.view.setText("› " + hit.doneLabel);
                    hit.view.setTextColor(getColor(R.color.label_secondary));
                    hit.meta.setText(hit.base + "   " + dur);
                    pendingTools.remove(hit);
                    if (execGroupHeader != null && ("sh".equals(name) || "python".equals(name))) {
                        execGroupVerb = "执行了命令";
                        // 执行完自动收起，和桌面一致；用户想看细节再点开
                        execGroupCollapsed = true;
                        execGroupHeader.setText("▸ " + execGroupVerb);
                        if (execGroupBody != null) execGroupBody.setVisibility(View.GONE);
                        execGroupHeader.setTextColor(getColor(R.color.label_secondary));
                        if (execGroupMeta != null) execGroupMeta.setText(dur);
                    }
                refreshAgentCounts();
                } else if (lastToolName != null && lastToolLabel != null) {
                    lastToolName.setText("› " + lastToolLabel);
                    if (lastToolMeta != null) {
                        lastToolMeta.setText((lastToolBase == null ? "" : lastToolBase) + "   " + dur);
                    }
                }
            }
        });
    }

    @Override public void onTodo(final String summary) {
        ui.post(new Runnable() {
            @Override public void run() {
                todoSummary = summary == null ? "" : summary;
                refreshTodoLine();
            }
        });
    }

    @Override public void onStatus(final String status) {
        // 状态行不再占用界面（原来挂在顶部的余额胶囊上）。
        // 有需要时它仍然会被写进日志，便于排查。
        android.util.Log.i("ARN", "status: " + status);
    }

    /** 每次请求后的用量：更新底栏的缓存命中率。 */
    @Override public void onUsage(final int hit, final int miss, final int out, final double costUsd) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (chipHit == null) return;
                int total = hit + miss;
                if (total <= 0) { chipHit.setText("缓存命中 —"); return; }
                int pct = (int) Math.round(hit * 100.0 / total);
                rememberStats(hit, miss, -1, -1);
                chipHit.setText("缓存命中 " + pct + "%");
                chipHit.setTextColor(getColor(pct >= 80 ? R.color.label_secondary
                        : pct >= 40 ? R.color.label_tertiary : R.color.danger));
            }
        });
    }

    @Override public void onError(final String message) {
        ui.post(new Runnable() {
            @Override public void run() {
                finishThinking();
                addError(message);
            }
        });
    }

    @Override public void onBusy(final boolean busy) {
        ui.post(new Runnable() {
            @Override public void run() {
                    flushTurnFiles();                          // 本轮改过的文件做成卡片
                    appendFileChips(assistantBuf.toString());   // 收尾时把文件挂成卡片
                if (!busy) {
                    genStart = 0;
                    // 回合结束了，但待办进度要留着——不能连整行一起关掉
                    refreshTodoLine();
                    finishThinking();
                    refreshBalance();
        if (migratedNote != null) note(migratedNote);
        autoResumeIfNeeded();
                    sendBtn.postDelayed(new Runnable() {
                        @Override public void run() { setSendState(false); }
                    }, 120);
                }
            }
        });
    }

    /**
     * 让用户从选项里选（单选/多选）。
     *
     * 第一版直接用了 AlertDialog.setItems，是系统默认列表样式，和这个 App 的界面语言脱节。
     * 这版自定义：每个选项一行，左侧状态圆环，选中用强调色；多选时是方框。
     */
    @Override public String askChoice(final String title, final String[] options, final boolean multi) {
        if (options == null || options.length == 0) return null;
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] picked = new String[1];

        runOnUiThread(new Runnable() {
            @Override public void run() {
                final boolean[] sel = new boolean[options.length];

                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(18), dp(20), dp(6));

                TextView t = new TextView(MainActivity.this);
                t.setText(title);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                t.setTextColor(getColor(R.color.label_primary));
                t.setTypeface(t.getTypeface(), Typeface.BOLD);
                box.addView(t);

                TextView hint = new TextView(MainActivity.this);
                hint.setText(multi ? "可多选" : "选一个");
                hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                hint.setTextColor(getColor(R.color.label_caption));
                LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                hintLp.topMargin = dp(3);
                hintLp.bottomMargin = dp(12);
                box.addView(hint, hintLp);

                final TextView[] marks = new TextView[options.length];
                for (int i = 0; i < options.length; i++) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(12), dp(13), dp(12), dp(13));
                    row.setBackgroundResource(R.drawable.bg_chip);

                    TextView mark = new TextView(MainActivity.this);
                    mark.setText(multi ? "☐" : "○");
                    mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    mark.setTextColor(getColor(R.color.label_tertiary));
                    LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    mLp.rightMargin = dp(10);
                    row.addView(mark, mLp);
                    marks[i] = mark;

                    TextView tx = new TextView(MainActivity.this);
                    tx.setText(options[i]);
                    tx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    tx.setTextColor(getColor(R.color.label_primary));
                    row.addView(tx, new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (!multi) {
                                picked[0] = options[idx];
                                if (currentOverlay != null) currentOverlay.dismiss();
                                latch.countDown();
                                return;
                            }
                            sel[idx] = !sel[idx];
                            marks[idx].setText(sel[idx] ? "☑" : "☐");
                            marks[idx].setTextColor(getColor(sel[idx]
                                    ? R.color.accent : R.color.label_tertiary));
                        }
                    });

                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    rowLp.bottomMargin = dp(8);
                    box.addView(row, rowLp);
                }

                if (multi) {
                    TextView ok = new TextView(MainActivity.this);
                    ok.setText("确定");
                    ok.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    ok.setTextColor(getColor(R.color.accent));
                    ok.setGravity(Gravity.END);
                    ok.setPadding(dp(12), dp(12), dp(12), dp(12));
                    ok.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            StringBuilder sb = new StringBuilder();
                            for (int i = 0; i < options.length; i++) {
                                if (!sel[i]) continue;
                                if (sb.length() > 0) sb.append(" / ");
                                sb.append(options[i]);
                            }
                            picked[0] = sb.toString();
                            if (currentOverlay != null) currentOverlay.dismiss();
                            latch.countDown();
                        }
                    });
                    box.addView(ok);
                }

                DossierDialog sd = DossierDialog.build(MainActivity.this,
                        multi ? "请选择" : "请确认", multi ? "SELECT" : "CONFIRM",
                        box, multi ? "取消" : "关闭", null);
                sd.onNegative(null);
                sd.onDismiss(new Runnable() {
                    @Override public void run() { latch.countDown(); }
                });
                sd.show();
                currentOverlay = sd;
            }
        });

        try { latch.await(120, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException ignored) {}
        return picked[0];
    }

    /**
     * 带范围的确认：三选一。
     * 说清楚"这是什么能力 + 对谁"，并允许把授权限定到这个范围、8 小时。
     */
    @Override public int confirmScoped(final String cap, final String title, final String target) {
        final int[] out = { 2 };
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        runOnUiThread(new Runnable() {
            @Override public void run() {
                final DossierDialog[] holder = new DossierDialog[1];
                android.widget.LinearLayout box = new android.widget.LinearLayout(MainActivity.this);
                box.setOrientation(android.widget.LinearLayout.VERTICAL);
                android.widget.TextView t1 = new android.widget.TextView(MainActivity.this);
                t1.setText(title);
                t1.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
                box.addView(t1);
                android.widget.TextView t2 = new android.widget.TextView(MainActivity.this);
                String scope = Policy.scopeOf(cap, target);
                t2.setText("对象：" + target + (scope.isEmpty() ? "" : "\n范围：" + scope)
                        + "\n授权选项：只这一次 / 本任务内（8 小时）都允许 / 拒绝");
                t2.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
                t2.setPadding(0, 12, 0, 0);
                box.addView(t2);
                DossierDialog d = DossierDialog.build(MainActivity.this, "需要你确认", cap, box,
                        "拒绝", "允许一次");
                d.withNeutral("本任务内都允许", new Runnable() {
                    @Override public void run() { out[0] = 1; holder[0].dismiss(); latch.countDown(); }
                });
                d.onPositive(new Runnable() {
                    @Override public void run() { out[0] = 0; holder[0].dismiss(); latch.countDown(); }
                });
                d.onNegative(new Runnable() {
                    @Override public void run() { out[0] = 2; holder[0].dismiss(); latch.countDown(); }
                });
                holder[0] = d;
                d.show();
            }
        });
        try { latch.await(5, java.util.concurrent.TimeUnit.MINUTES); } catch (Throwable ignored) {}
        return out[0];
    }

    @Override public boolean confirm(String title, String body) {
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = new boolean[1];
        runOnUiThread(new Runnable() {
            @Override public void run() {
                // 计划要看得清结构：等宽字 + 可滚动 + 左侧强调色竖线，而不是一段灰字
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(18), dp(20), dp(6));

                TextView t = new TextView(MainActivity.this);
                t.setText(title);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
                t.setTextColor(getColor(R.color.label_primary));
                t.setTypeface(t.getTypeface(), Typeface.BOLD);
                box.addView(t);

                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(320));
                cardLp.topMargin = dp(12);
                box.addView(card, cardLp);

                View bar = new View(MainActivity.this);
                bar.setBackgroundColor(getColor(R.color.accent));
                LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(3),
                        LinearLayout.LayoutParams.MATCH_PARENT);
                barLp.rightMargin = dp(12);
                card.addView(bar, barLp);

                ScrollView sc = new ScrollView(MainActivity.this);
                TextView msg = new TextView(MainActivity.this);
                msg.setText(body);
                msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                msg.setTypeface(Typeface.MONOSPACE);
                msg.setLineSpacing(dp(3), 1f);
                msg.setTextColor(getColor(R.color.label_secondary));
                msg.setTextIsSelectable(true);
                sc.addView(msg);
                card.addView(sc, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.MATCH_PARENT, 1f));

                DossierDialog cd = DossierDialog.build(MainActivity.this, title, "PLAN",
                        box, "再想想", "按计划执行");
                cd.onPositive(new Runnable() {
                    @Override public void run() {
                        ok[0] = true;
                    }
                });
                // 关掉（无论哪个按钮、还是点遮罩）就放行，和原来的 onDismiss 等价
                cd.onDismiss(new Runnable() {
                    @Override public void run() { latch.countDown(); }
                });
                cd.show();
                currentOverlay = cd;
            }
        });
        try { latch.await(180, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String p = acceptExternalPrompt(intent);
        if (p != null && !p.trim().isEmpty()) {
            input.setText(p.trim());
            // 忙的时候也要交给 onSend：它自己判断是"插话"还是"发送"
            onSend();
        }
    }

    /**
     * 退到后台且没有任务在跑时，把重的东西放掉。
     *
     * 起因：exit-info 显示华为的 iAwareF 以 AK-SwapFull（内存压力）回收我们，
     * 而 cached 进程的 RSS 有 224MB。WebView 渲染进程是最大的一块，
     * 空闲时释放它能显著降低被杀概率。
     */
    @Override
    protected void onStop() {
        super.onStop();
        try {
            if (!running && session != null) {
                Browser.release();
                android.util.Log.i("ARNMEM", "后台空闲，已释放 WebView");
            }
        } catch (Throwable ignored) {}
    }

    /** 自检日志落到 /sdcard/Download/pdftest.log（logcat 会被冲掉）。 */
    private void writeTestLog(String line) {
        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(
                "/sdcard/Download/pdftest.log", true)) {
            fo.write((line + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    protected void onResume() {
        // 页面可能被系统回收后重建：静态宿主回调要重新挂上，
        // 内置的抽屉行也要确认还在（销毁时 releaseScope 会清掉它们）。
        ExtRenderer.setHost(hostActions);
        ExtRenderer.setHostOwner("main");
        Builtins.registerOnce();
        LokEngine.HOST = this;
        retryImport();
        super.onResume();
        refreshMeta();
    }

    @Override
    protected void onDestroy() {
        ExtRenderer.releaseHost();   // 摘掉宿主回调并释放本页贡献
        // 多会话：池子里可能还有在跑的实例，一并取消，避免退出后留下孤儿线程
        synchronized (agentPool) {
            for (Agent a : agentPool.values()) if (a != null) a.cancel();
        }
        if (agent != null) agent.cancel();
        super.onDestroy();
    }
}

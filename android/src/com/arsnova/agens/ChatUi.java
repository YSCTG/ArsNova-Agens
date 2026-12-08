package com.arsnova.agens;

import android.content.Context;
import android.view.View;

/**
 * 聊天外壳契约。
 *
 * 目前只有"用户气泡"一个方法：它是纯粹的外观，和业务无关，最适合先搬。
 * 助手气泡、输入条还留在宿主——它们和流式回调、发送按钮状态绑在一起，
 * 要搬得先定义回调契约，那是下一步。
 */
public interface ChatUi {

    /** 一条用户消息的完整块（气泡 + 时间/复制那一行）。 */
    View userBubble(Context c, String text, String timeLabel);

    /**
     * 一段助手输出：返回"容器 + 可增量写入的文本控件"。
     * 宿主拿着 text 句柄边流边改，容器负责把落款、正文摆好。
     */
    AssistantBlock assistantBlock(Context c);

    /** 输入区（控件坞）：宿主只提供动作，形状与排布由包决定。 */
    ComposerBlock composer(Context c, Callbacks cb);

    /** 输入区的回调：宿主实现的动作。 */
    interface Callbacks {
        void onSend();
        void onStop();
        void onAttach();
        void onTier();
        void onSettings();
        boolean running();
        String tierLabel();
        String modelLabel();
    }

    /** 输入区句柄：宿主还要拿它设文本、刷图标、改状态。 */
    final class ComposerBlock {
        public final View view;
        public final android.widget.EditText input;
        public final android.widget.TextView send;
        public final android.widget.TextView tier;
        public final android.widget.TextView meta;
        public ComposerBlock(View v, android.widget.EditText i, android.widget.TextView s,
                             android.widget.TextView t, android.widget.TextView m) {
            this.view = v; this.input = i; this.send = s; this.tier = t; this.meta = m;
        }
    }

    /**
     * 文件卡片的宿主能力。
     *
     * 卡片本身（300 行）搬进 chat 包，但"打开文件 / 读字节 / 提示"是宿主的活，
     * 所以用这么一个小接口传过去，而不是让包去摸 Activity。
     */
    interface FileCtx {
        int dp(int v);
        void open(java.io.File f);
        byte[] read(java.io.File f);
        void toast(String s);
    }

    /** 顶栏要的三件事：量尺寸、开抽屉、新会话 / 换 key。 */
    interface TopBarCtx {
        int dp(int v);
        void openDrawer();
        void newSession();
        void changeKey();
    }

    /** 顶栏句柄：标题和 REV 读数行要能被宿主改。 */
    final class TopBar {
        public View root;
        public android.widget.TextView title;
        public android.widget.TextView rev;
    }

    TopBar topBar(Context c, TopBarCtx ctx);

    /** 思考块：可展开/收起，宿主只决定什么时候建、什么时候收口。 */
    interface ThinkingCtx {
        int dp(int v);
        void onToggle(boolean open);
    }

    final class ThinkingBlock {
        public View view;
        public android.widget.TextView head;
        public android.widget.TextView body;
    }

    ThinkingBlock thinkingBlock(Context c, ThinkingCtx ctx);

    /** 状态条要的能力：量尺寸、造小字、读电量。 */
    interface StatusBarCtx {
        int dp(int v);
        android.widget.TextView flat(String label);
        String batteryLabel();
    }

    /** 状态条句柄：宿主后续要往上写字。 */
    final class StatusBar {
        public View root;
        public View ticks;
        public android.widget.TextView ctx;
        public android.widget.TextView hit;
        public android.widget.TextView speed;
        public android.widget.TextView agents;
        public android.widget.TextView battery;
    }

    StatusBar statusBar(Context c, StatusBarCtx ctx);

    /** 对话流里的一条错误。 */
    View errorRow(Context c, String msg, RowCtx ctx);

    /** 对话流里的一条提示（居中、浅色、小字）。 */
    View noticeRow(Context c, String text, RowCtx ctx);

    /** 这两条 row 只需要量尺寸。 */
    interface RowCtx { int dp(int v); }

    /** 工具调用的人话措辞（"正在运行命令" / "运行了命令"）。文案属于界面层。 */
    String verbOf(String tool, boolean done);

    /** 空状态的宿主能力：只有量尺寸和"把建议填进输入框"两件事。 */
    interface EmptyCtx {
        int dp(int v);
        void fillInput(String text);
    }

    /** 首屏空状态（标题 / 刻度 / 三条建议）。 */
    View emptyState(Context c, EmptyCtx ctx);

    /** 一张文件卡片。 */
    View fileCard(Context c, java.io.File f, FileCtx ctx);

    /** 助手输出块的句柄。 */
    final class AssistantBlock {
        public final View view;
        public final android.widget.TextView text;
        public AssistantBlock(View v, android.widget.TextView t) { this.view = v; this.text = t; }
    }
}

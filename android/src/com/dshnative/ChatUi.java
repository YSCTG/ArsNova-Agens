package com.dshnative;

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

    /** 助手输出块的句柄。 */
    final class AssistantBlock {
        public final View view;
        public final android.widget.TextView text;
        public AssistantBlock(View v, android.widget.TextView t) { this.view = v; this.text = t; }
    }
}

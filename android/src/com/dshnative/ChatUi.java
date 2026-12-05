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
}

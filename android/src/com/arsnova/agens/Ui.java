package com.arsnova.agens;

/**
 * 界面服务。
 *
 * UI 包化的第一块：**外观**（标题、纸色、墨色、强调色）从服务取，
 * 不再散落在各个 Activity 的常量里。
 *
 * 这是"UI 也能是包"的最小证明：关掉这个包，界面回到代码里的默认外观，
 * 功能一点不少。做到这一步之后，换主题 = 换一个实现 + 换个包，
 * 而不是去改 20 个文件的颜色常量。
 */
public interface Ui {

    /** 应用显示名（标题栏、关于页都用它）。 */
    String title();

    /** 主题色：纸（背景）/ 墨（文字）/ 强调（橙）/ 线（分隔）。 */
    int paper();
    int ink();
    int accent();
    int line();

    /** 次级文字（说明、时间戳）。 */
    int muted();

    /** 卡片底色（比纸略亮或略暗）。 */
    int card();

    /** 圆角（dp）。 */
    int radiusDp();

    /** 栅格间距（dp），设计系统是 4dp 的倍数。 */
    int gapDp();

    /** 文字层级：主 / 次 / 三级 / 说明。值与 colors.xml 的 label_* 完全一致。 */
    int labelPrimary();
    int labelSecondary();
    int labelTertiary();
    int labelCaption();

    /**
     * 可点行尾部那个提示符号。
     *
     * 为什么放在这里而不是宿主里写死：这是"样子"，不是"行为"。
     * 想用 ›、想用 →、想干脆不要（空串），都由 appearance 包决定；
     * 宿主只负责照着画。
     */
    String rowAffordance();

    /** 气泡圆角（dp）——聊天区的形状参数也归服务，换主题时一并换。 */
    int bubbleRadiusDp();
    /** 气泡内边距（dp），横向与纵向分开。 */
    int bubblePadXDp();
    int bubblePadYDp();

    /** 正文字号（sp）。 */
    int textSp();
}

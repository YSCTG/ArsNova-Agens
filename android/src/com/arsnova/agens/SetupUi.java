package com.arsnova.agens;

/**
 * 首启配 key 那一屏的接口。
 *
 * 屏幕本身（231 行：品牌行、厂家选择、key 输入、保存与校验）在 llm 包里，
 * 把它交给包的理由和别的界面一样：样子属于包，宿主只负责开窗。
 */
public interface SetupUi {

    interface Ctx {
        int dp(int v);
        boolean animationDone();
        void onOpen();
        void onClose();
        void onDone();
        void onResumeSplash();
    }

    void showKeyScreen(android.app.Activity a, Ctx ctx);
}

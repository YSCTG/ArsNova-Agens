package com.arsnova.agens;

/**
 * 界面外观的宿主默认实现。
 *
 * 为什么放在宿主：外观被宿主 UI 到处调用（20+ 处），包没装载或关掉时
 * 必须还有一个能用的实现，否则界面直接崩。可配置的部分（标题、强调色）
 * 由 appearance 包覆写。
 */
public class UiDefault implements Ui {

    public String title() { return "ArsNova Agens"; }
    public int paper() { return 0xFFF4F3F1; }
    public int ink() { return 0xFF1B1B1C; }
    public int accent() { return 0xFFE46F24; }
    public int line() { return 0xFFE2E0DC; }
    public int muted() { return 0xFF8A8886; }
    public int card() { return 0xFFF4F3F1; }
    public int radiusDp() { return 6; }
    public int gapDp() { return 8; }
    public int textSp() { return 15; }
    public int bubbleRadiusDp() { return 2; }
    public int bubblePadXDp() { return 14; }
    public int bubblePadYDp() { return 10; }
    public int labelPrimary() { return 0xFF1B1B1C; }
    public int labelSecondary() { return 0xFF5C5C60; }
    public int labelTertiary() { return 0xFF8A8A8E; }
    public int labelCaption() { return 0xFFA9A9AD; }
    public String rowAffordance() { return "\u203A"; }
}

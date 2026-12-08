package com.arsnova.agens;

/** SetupUi 的持有者（同 LlmBridge / OfficeBridge 一个套路）。 */
public final class SetupBridge {
    private static volatile SetupUi impl;
    private SetupBridge() {}
    public static void set(SetupUi i) { impl = i; }
    public static SetupUi get() { return impl; }
    public static boolean ready() { return impl != null; }
}

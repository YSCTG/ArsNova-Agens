package com.arsnova.agens;

/**
 * 模型客户端的宿主侧把手。
 *
 * DeepSeekClient 是宿主 new 出来的实例（带 apiKey / baseUrl），
 * 而 llm 包在独立 dex 里，反射 install() 拿不到它——只能通过这个静态桥传递。
 */
public final class LlmBridge {

    private static volatile Llm CLIENT;

    private LlmBridge() {}

    public static void set(Llm impl) { CLIENT = impl; }
    public static Llm get() { return CLIENT; }
}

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

    public static void set(Llm impl) {
        CLIENT = impl;
        // 包可能已经注册过了（它在启动时就注册，客户端要等 Agent 建好才有），
        // 那时把服务补挂上去，避免"包在、服务没有"。
        try {
            Kernel.Pkg p = Kernel.pkg("llm");
            if (p != null && impl != null) {
                boolean has = false;
                for (Kernel.Service sv : p.services) if ("llm".equals(sv.name)) { has = true; break; }
                if (!has) p.services.add(new Kernel.Service("llm", impl));
            }
        } catch (Throwable ignored) {}
    }
    public static Llm get() { return CLIENT; }
}

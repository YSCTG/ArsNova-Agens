package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：agent 循环策略。
 *
 * 循环本体留在 Agent，但"跑几轮、断流重试几次"这些决定交给这个包。
 * 关掉它，Agent 用代码里的保守默认值——不是不能用，是回到默认行为。
 */
final class PkgLoop {

    private PkgLoop() {}

    static void install(Context c) {
        Kernel.Pkg p = new Kernel.Pkg("loop", "循环策略");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.config.add(new Kernel.Conf("max_turns", "string", "一轮最多几次工具调用（默认 60）", "60"));
        p.config.add(new Kernel.Conf("stream_retries", "string", "断流续写次数（默认 2）", "2"));
        p.services.add(new Kernel.Service("loop", new Impl(c)));
        Kernel.register(p);
    }

    static final class Impl implements Loop {
        private final Context app;
        Impl(Context c) { this.app = c.getApplicationContext(); }

        public int maxTurns() {
            int def = Math.max(20, Prefs.get(app).getInt("max_turns", 60));
            try { return Integer.parseInt(Kernel.conf(app, "loop", "max_turns")); }
            catch (Exception e) { return def; }
        }

        public int streamRetries() {
            try { return Math.max(0, Integer.parseInt(Kernel.conf(app, "loop", "stream_retries"))); }
            catch (Exception e) { return 2; }
        }
    }
}

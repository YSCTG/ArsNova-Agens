package com.arsnova.agens;

import android.content.Context;

/**
 * 服务包：agent 循环策略。
 *
 * 循环本体留在 Agent，但"跑几轮、断流重试几次"这些决定交给这个包。
 * 关掉它，Agent 用代码里的保守默认值——不是不能用，是回到默认行为。
 */
public final class PkgLoop {

    private PkgLoop() {}

    /** 独立 dex 包的入口：内核反射调用，必须 public + 无参。 */
    public static void install() {
        final Context c = Kernel.app();
        Kernel.Pkg p = new Kernel.Pkg("loop", "循环策略");
        p.version = "1.0";
        p.kind = Kernel.Pkg.KIND_SERVICE;
        p.config.add(new Kernel.Conf("max_turns", "string", "一轮最多几次工具调用（默认 60）", "60"));
        p.config.add(new Kernel.Conf("stream_retries", "string", "断流续写次数（默认 2）", "2"));
        p.config.add(new Kernel.Conf("verify_before_done", "string",
                "改过文件后是否要求先验证再收尾（1/0）", "1"));
        p.config.add(new Kernel.Conf("compact_budget", "string",
                "有效上下文预算（tokens，按它的 65% 触发压缩）", "200000"));
        p.services.add(new Kernel.Service("loop", new Impl(c)));
        Kernel.register(p);
    }

    /** 验证闸的两段文案也归这个包：改话术不用动宿主。 */
    private static final String NUDGE =
            "（自查：这一轮改过文件，但之后没有任何能判定对错的检查。先做一次验证再收尾 —— "
            + "回读改动、跑该目录的测试或 lint、或把产物渲染出来看一眼。"
            + "这台机器上确实做不到的话，就在结论里明确写「未验证」和原因。）";

    private static final String UNVERIFIED =
            "⚠ 本轮改过文件，但没有跑任何验证（工具层面没有检查输出）。"
            + "上面的「完成」请按未验证对待。";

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

        public boolean verifyBeforeDone() {
            try { return !"0".equals(Kernel.conf(app, "loop", "verify_before_done").trim()); }
            catch (Throwable e) { return true; }
        }

        public String verifyNudge() { return NUDGE; }

        public String unverifiedNote() { return UNVERIFIED; }

        public int compactBudgetTokens() {
            try {
                int v = Integer.parseInt(Kernel.conf(app, "loop", "compact_budget").trim());
                return v > 0 ? v : 200000;
            } catch (Throwable e) { return 200000; }
        }
    }
}

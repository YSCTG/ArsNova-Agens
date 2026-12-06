package com.arsnova.agens;

/**
 * agent 循环的策略。
 *
 * 循环本体还在 Agent（它和会话、工具、流式回调纠缠在一起，硬拆只会把 1600 行分到两个文件）。
 * 但**策略**是可以换的：跑几轮、断流重试几次——这些是"循环包"的职责。
 *
 * 拆到这里的好处是具体的：想收紧轮数或加大重试，改的是包的配置，
 * 而不是去 Agent 里找那个魔法数字。
 */
public interface Loop {

    /** 一轮对话里最多执行几次工具调用。 */
    int maxTurns();

    /** 连接中断时最多续写几次。 */
    int streamRetries();

    /**
     * 完成前是否要求"有一次能判定对错的检查"。
     *
     * 这不是提示词，是策略：本轮改过文件、而改完之后没有任何检查时，
     * 宿主先补一轮（把 {@link #verifyNudge()} 注入对话），而不是直接收尾。
     * 包配置里 verify_before_done=0 就回到旧行为。
     */
    boolean verifyBeforeDone();

    /** 触发验证闸时注入给模型的那句话（文案归包，宿主只负责注入）。 */
    String verifyNudge();

    /** 模型仍然没验证就收尾时，追加到结论里的提示。 */
    String unverifiedNote();

    /**
     * 有效上下文预算（tokens）。压缩按这个数的 65% 触发，而不是按模型上限。
     * 1M 窗口的模型也经不起把窗口塞满：一轮几十万 token 又慢又贵。
     */
    int compactBudgetTokens();
}
